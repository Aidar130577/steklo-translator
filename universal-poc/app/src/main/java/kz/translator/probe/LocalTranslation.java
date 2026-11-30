package kz.translator.probe;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import ai.onnxruntime.OrtException;
import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

final class LocalTranslation implements AutoCloseable {
    private static final String MODEL_BASE = "https://huggingface.co/Xenova/nllb-200-distilled-600M/resolve/"
            + "261c31d1a5732c67cdd16d80e8d6088507c7ccea/onnx/";
    static final String MODEL_PAGE = "https://huggingface.co/facebook/nllb-200-distilled-600M";

    enum ModelFile {
        ENCODER("encoder_model_quantized.onnx", 419120483,
                "5cde664eacba07a62f198857ec6c06e09572b1ebb77c8137f1fa99ac604a3a28"),
        DECODER("decoder_model_merged_quantized.onnx", 475505771,
                "dd66608c2a4194e78f95548fa0e64f24302303698c5b09fa8e1f9e16ec00676b");

        final String filename;
        final long bytes;
        final byte[] checksum;

        ModelFile(String filename, long bytes, String checksum) {
            this.filename = filename;
            this.bytes = bytes;
            this.checksum = new byte[checksum.length() / 2];
            for (int i = 0; i < this.checksum.length; i++) {
                this.checksum[i] = (byte) Integer.parseInt(checksum.substring(i * 2, i * 2 + 2), 16);
            }
        }

        String url() {
            return MODEL_BASE + filename + "?download=true";
        }
    }

    private final Context context;
    private final PersonalDictionary dictionary;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicLong generation = new AtomicLong();
    private static final Object ENGINE_LOCK = new Object();
    private static NllbTranslator sharedEngine;
    private static int engineClients;
    private boolean usesEngine;

    LocalTranslation(Context context) {
        this.context = context.getApplicationContext();
        dictionary = new PersonalDictionary(this.context);
    }

    private File file(ModelFile model) {
        return new File(context.getFilesDir(), model.filename);
    }

    boolean installed(ModelFile model) {
        return file(model).length() == model.bytes;
    }

    int installedCount() {
        int count = 0;
        for (ModelFile model : ModelFile.values()) {
            if (installed(model)) count++;
        }
        return count;
    }

    boolean installed() {
        return installedCount() == ModelFile.values().length;
    }

    void install(Uri document, Consumer<Boolean> callback) {
        worker.execute(() -> {
            boolean success = false;
            File temporary = null;
            try {
                temporary = File.createTempFile("translation-import-", ".onnx", context.getFilesDir());
                copyAndCheck(document, temporary);
                success = true;
            } catch (IOException | NoSuchAlgorithmException | RuntimeException e) {
                // The UI can retry with the original file and sufficient storage.
            } finally {
                if (temporary != null) {
                    try {
                        Files.deleteIfExists(temporary.toPath());
                    } catch (IOException ignored) {
                        // The temporary file is private to the application.
                    }
                }
            }
            boolean imported = success;
            main.post(() -> callback.accept(imported));
        });
    }

    private void copyAndCheck(Uri document, File temporary) throws IOException, NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        long copied = 0;
        try (InputStream input = context.getContentResolver().openInputStream(document);
             OutputStream output = Files.newOutputStream(temporary.toPath())) {
            if (input == null) throw new IOException("Missing model file");
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) {
                copied += count;
                if (copied > ModelFile.DECODER.bytes) throw new IOException("Model file too large");
                digest.update(buffer, 0, count);
                output.write(buffer, 0, count);
            }
        }
        byte[] hash = digest.digest();
        for (ModelFile model : ModelFile.values()) {
            if (copied == model.bytes && Arrays.equals(hash, model.checksum)) {
                Files.move(temporary.toPath(), file(model).toPath(), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
                return;
            }
        }
        throw new IOException("Model file digest mismatch");
    }

    void translate(String source, String target, String text, Consumer<String> callback) {
        long ticket = generation.get();
        worker.execute(() -> {
            if (generation.get() != ticket) return;
            String translation = null;
            try {
                if (source != null && text.length() <= 600) {
                    String saved = dictionary.find(source, target, text);
                    if (saved != null) {
                        translation = saved;
                    } else if (source.equals(target)) {
                        translation = text;
                    } else {
                        translation = translateWithEngine(source, target, text, ticket);
                        if (text.equals(translation) && text.contains(" ")) translation = null;
                    }
                }
            } catch (IOException | JSONException | OrtException | RuntimeException | LinkageError e) {
                releaseEngine();
            }
            String result = translation;
            main.post(() -> {
                if (generation.get() == ticket) callback.accept(result);
            });
        });
    }

    void cancelPending() {
        generation.incrementAndGet();
    }

    private String translateWithEngine(String source, String target, String text, long ticket)
            throws IOException, JSONException, OrtException {
        synchronized (ENGINE_LOCK) {
            if (generation.get() != ticket) return null;
            if (sharedEngine == null) {
                sharedEngine = new NllbTranslator(context.getAssets(),
                        file(ModelFile.ENCODER), file(ModelFile.DECODER));
            }
            if (!usesEngine) {
                usesEngine = true;
                engineClients++;
            }
            return sharedEngine.translate(source, target, text, () -> generation.get() != ticket);
        }
    }

    void releaseMemory() {
        cancelPending();
        worker.execute(this::releaseEngine);
    }

    private void releaseEngine() {
        synchronized (ENGINE_LOCK) {
            if (!usesEngine) return;
            usesEngine = false;
            if (--engineClients != 0 || sharedEngine == null) return;
            try {
                sharedEngine.close();
            } catch (OrtException ignored) {
                // The next client can reopen its sessions.
            } finally {
                sharedEngine = null;
            }
        }
    }

    @Override
    public void close() {
        cancelPending();
        worker.execute(this::releaseEngine);
        worker.shutdown();
    }
}
