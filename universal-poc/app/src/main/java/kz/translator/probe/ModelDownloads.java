package kz.translator.probe;

import android.app.DownloadManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;

final class ModelDownloads {
    static final int MISSING = -1;
    record Status(long id, int stage, long bytes, Uri file) {}
    private final Context context;
    private final DownloadManager manager;
    private final SharedPreferences state;

    ModelDownloads(Context context) {
        this.context = context.getApplicationContext();
        manager = context.getSystemService(DownloadManager.class);
        state = context.getSharedPreferences("model_downloads", Context.MODE_PRIVATE);
    }

    synchronized void enqueue(LocalTranslation.ModelFile model) {
        enqueue(model.name(), model.url(), model.filename);
    }

    synchronized void enqueue(String key, String url, String filename) {
        if (url == null || !"https".equalsIgnoreCase(Uri.parse(url).getScheme())
                || Uri.parse(url).getHost() == null || Uri.parse(url).getUserInfo() != null) {
            throw new IllegalArgumentException("HTTPS required");
        }
        if (filename == null || filename.length() > 200 || !filename.matches("[A-Za-z0-9][A-Za-z0-9._-]*")) {
            throw new IllegalArgumentException("Invalid model filename");
        }
        if (key == null || key.trim().isEmpty()) {
            throw new IllegalArgumentException("Invalid model key");
        }
        if (manager == null) {
            throw new IllegalStateException("System download service unavailable");
        }
        Status previous = status(key);
        if (previous != null) {
            if (previous.stage() != MISSING && previous.stage() != DownloadManager.STATUS_FAILED
                    && !(previous.stage() == DownloadManager.STATUS_SUCCESSFUL && previous.file() == null)) return;
            remove(key, previous.id());
        }
        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url))
                .setTitle("Языковая модель")
                .setDescription(filename)
                .setAllowedNetworkTypes(DownloadManager.Request.NETWORK_WIFI)
                .setAllowedOverMetered(false)
                .setAllowedOverRoaming(false)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS,
                        filename);
        long id = manager.enqueue(request);
        if (!state.edit().putLong(key, id).commit()) {
            manager.remove(id);
            throw new IllegalStateException("Download state unavailable");
        }
    }

    Status status(LocalTranslation.ModelFile model) {
        return status(model.name());
    }

    Status status(String key) {
        long id = state.getLong(key, -1);
        if (id == -1) return null;
        if (manager == null) return new Status(id, MISSING, 0, null);
        try (Cursor cursor = manager.query(new DownloadManager.Query().setFilterById(id))) {
            if (cursor == null || !cursor.moveToFirst()) return new Status(id, MISSING, 0, null);
            int stage = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
            long bytes = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
            Uri file = stage == DownloadManager.STATUS_SUCCESSFUL ? manager.getUriForDownloadedFile(id) : null;
            return new Status(id, stage, bytes, file);
        }
    }

    /** Call on a worker thread; a successful DownloadManager status alone is not trust. */
    boolean verifyCompleted(String key, long expectedBytes, String sha256)
            throws java.io.IOException {
        Status current = status(key);
        if (current == null || current.stage() != DownloadManager.STATUS_SUCCESSFUL
                || current.file() == null) return false;
        try (java.io.InputStream input = context.getContentResolver().openInputStream(current.file())) {
            if (input == null || !ModelIntegrity.verify(new java.io.FilterInputStream(input) {
                private void checkCurrent() throws java.io.InterruptedIOException {
                    if (Thread.currentThread().isInterrupted()
                            || state.getLong(key, -1) != current.id()) {
                        throw new java.io.InterruptedIOException("Model verification cancelled");
                    }
                }

                @Override public int read(byte[] buffer, int offset, int length)
                        throws java.io.IOException {
                    checkCurrent();
                    return in.read(buffer, offset, length);
                }

                @Override public int read() throws java.io.IOException {
                    checkCurrent();
                    return in.read();
                }
            }, expectedBytes, sha256)) return false;
            synchronized (this) {
                Status latest = status(key);
                return latest != null && latest.id() == current.id()
                        && latest.stage() == DownloadManager.STATUS_SUCCESSFUL;
            }
        }
    }

    synchronized void remove(LocalTranslation.ModelFile model, long id) {
        remove(model.name(), id);
    }

    synchronized void remove(String key, long id) {
        if (id == state.getLong(key, -1)) {
            if (!state.edit().remove(key).commit()) {
                throw new IllegalStateException("Download state unavailable");
            }
            // Invalidate the verification token before removing the system download.
            if (manager != null) manager.remove(id);
        }
    }

    synchronized void cancelAll() {
        for (String key : state.getAll().keySet()) {
            long id = state.getLong(key, -1);
            if (id != -1) remove(key, id);
        }
    }
}
