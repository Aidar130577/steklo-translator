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
        Status previous = status(model);
        if (previous != null) {
            if (previous.stage() != MISSING && previous.stage() != DownloadManager.STATUS_FAILED) return;
            remove(model, previous.id());
        }
        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(model.url()))
                .setTitle("Модель перевода")
                .setDescription(model.filename)
                .setAllowedNetworkTypes(DownloadManager.Request.NETWORK_WIFI)
                .setAllowedOverMetered(false)
                .setAllowedOverRoaming(false)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS,
                        model.filename);
        long id = manager.enqueue(request);
        if (!state.edit().putLong(model.name(), id).commit()) {
            manager.remove(id);
            throw new IllegalStateException("Download state unavailable");
        }
    }

    Status status(LocalTranslation.ModelFile model) {
        long id = state.getLong(model.name(), -1);
        if (id == -1) return null;
        try (Cursor cursor = manager.query(new DownloadManager.Query().setFilterById(id))) {
            if (cursor == null || !cursor.moveToFirst()) return new Status(id, MISSING, 0, null);
            int stage = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
            long bytes = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
            Uri file = stage == DownloadManager.STATUS_SUCCESSFUL ? manager.getUriForDownloadedFile(id) : null;
            return new Status(id, stage, bytes, file);
        }
    }

    synchronized void remove(LocalTranslation.ModelFile model, long id) {
        if (id == state.getLong(model.name(), -1)) {
            manager.remove(id);
            state.edit().remove(model.name()).apply();
        }
    }

    synchronized void cancelAll() {
        for (LocalTranslation.ModelFile model : LocalTranslation.ModelFile.values()) {
            long id = state.getLong(model.name(), -1);
            if (id != -1) remove(model, id);
        }
    }
}
