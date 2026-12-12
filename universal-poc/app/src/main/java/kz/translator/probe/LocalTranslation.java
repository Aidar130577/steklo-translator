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
    static final String MODEL_PAGE = "https://github.com/Aidar130577/steklo-translator/blob/feature/universal-translator-v01/universal-poc/README.md";

    enum ModelFile {
        RU_EN_ENC("ru-en-encoder_model_quantized.onnx", 51628446,
                "c10df0466540534bb70c4402d539c349b8bfa9968184cad89f51408cf13e7eb7",
                "https://huggingface.co/Xenova/opus-mt-ru-en/resolve/afe8c6c738ec81b6d033fd8f44f9678a639a7c67/onnx/encoder_model_quantized.onnx"),
        RU_EN_DEC("ru-en-decoder_model_merged_quantized.onnx", 58931576,
                "25e7ff97b201bce64ab9c39749761d657b70b8602bcbc1ce01c67f713e90ffdf",
                "https://huggingface.co/Xenova/opus-mt-ru-en/resolve/afe8c6c738ec81b6d033fd8f44f9678a639a7c67/onnx/decoder_model_merged_quantized.onnx"),
        EN_RU_ENC("en-ru-encoder_model_quantized.onnx", 51628446,
                "97f28d8295d231b7da721ded06fa8c034787df2122cd8f85b904abdc4d15bd53",
                "https://huggingface.co/Xenova/opus-mt-en-ru/resolve/e050376e960175e8ddc5cff85025dc8436cddd68/onnx/encoder_model_quantized.onnx"),
        EN_RU_DEC("en-ru-decoder_model_merged_quantized.onnx", 58931576,
                "7efefcd793a5663bc204224a92a123524f3dfe2ffad59e5f73d6734d1b11ad04",
                "https://huggingface.co/Xenova/opus-mt-en-ru/resolve/e050376e960175e8ddc5cff85025dc8436cddd68/onnx/decoder_model_merged_quantized.onnx"),
        EN_ZH_ENC("en-zh-encoder_model_quantized.onnx", 52899742,
                "d3b7912bf6a9bd27e4c074c2df91d4ff3d5b4bc5f7f6c8d7cc9c805c98fbafee",
                "https://huggingface.co/Xenova/opus-mt-en-zh/resolve/046f55aec303cdee3e0318604406d4df20f1e8ea/onnx/encoder_model_quantized.onnx"),
        EN_ZH_DEC("en-zh-decoder_model_merged_quantized.onnx", 60212804,
                "023be4f841f4c47cd65fffcbaa81c0d99d7f7e0138f7ba0e03fa220a4e688aff",
                "https://huggingface.co/Xenova/opus-mt-en-zh/resolve/046f55aec303cdee3e0318604406d4df20f1e8ea/onnx/decoder_model_merged_quantized.onnx"),
        ZH_EN_ENC("zh-en-encoder_model_quantized.onnx", 52899742,
                "84d5e171b626bc8b6b220d022ac58696e9528c25deeacca62b5cbf4364547a99",
                "https://huggingface.co/Xenova/opus-mt-zh-en/resolve/39d480d52a9ea3065a1f117adfe4dbc55de10e6f/onnx/encoder_model_quantized.onnx"),
        ZH_EN_DEC("zh-en-decoder_model_merged_quantized.onnx", 60212804,
                "c6b7f04ff1ba0fbd1bf6852599b4c0cad6fe512d57cd887f44ef36cf705424cb",
                "https://huggingface.co/Xenova/opus-mt-zh-en/resolve/39d480d52a9ea3065a1f117adfe4dbc55de10e6f/onnx/decoder_model_merged_quantized.onnx"),
        RU_KK_GGUF("kazRush-ru-kk.Q4_K_S.gguf", 112830112,
                "59a1d5fb185ad45109cbc6f5fa80947feb95c5f1bc4707129107cd21e487dd56",
                "https://huggingface.co/mradermacher/kazRush-ru-kk-GGUF/resolve/2511b48e054fbe7941c9aef80a9b97e638e3ce34/kazRush-ru-kk.Q4_K_S.gguf"),
        KK_RU_GGUF("kazRush-kk-ru.Q4_K_S.gguf", 112830112,
                "dea234914f86699f0670332f9461f701a1b055cf957ef800dd077bbd8886c9ac",
                "https://huggingface.co/mradermacher/kazRush-kk-ru-GGUF/resolve/f64c82487e543e72c26aae4817ada4c833223196/kazRush-kk-ru.Q4_K_S.gguf");

        final String filename;
        final long bytes;
        final byte[] checksum;
        final String location;

        ModelFile(String filename, long bytes, String checksum, String location) {
            this.filename = filename;
            this.bytes = bytes;
            this.location = location;
            this.checksum = new byte[checksum.length() / 2];
            for (int i = 0; i < this.checksum.length; i++) {
                this.checksum[i] = (byte) Integer.parseInt(checksum.substring(i * 2, i * 2 + 2), 16);
            }
        }

        String url() {
            return location + "?download=true";
        }
    }

    private final Context context;
    private final PersonalDictionary dictionary;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicLong generation = new AtomicLong();
    private static final Object ENGINE_LOCK = new Object();
    private static CommercialTranslator sharedEngine;
    private static int engineClients;
    private boolean usesEngine;

    LocalTranslation(Context context) {
        this.context = context.getApplicationContext();
        dictionary = new PersonalDictionary(this.context);
    }

    private File file(ModelFile model) {
        return new File(context.getFilesDir(), model.filename);
    }

    private static boolean verifiedModel(File candidate, ModelFile model) {
        if (!candidate.isFile() || candidate.length() != model.bytes) return false;
        try (InputStream input = Files.newInputStream(candidate.toPath())) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
            return MessageDigest.isEqual(digest.digest(), model.checksum);
        } catch (IOException | NoSuchAlgorithmException e) {
            return false;
        }
    }

    boolean installed(ModelFile model) {
        return file(model).isFile() && file(model).length() == model.bytes;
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
                if (copied > 113_000_000L) throw new IOException("Model file too large");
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
                sharedEngine = new CommercialTranslator(context.getAssets(), model -> {
                    File candidate = file(model);
                    if (!verifiedModel(candidate, model)) {
                        throw new IllegalStateException("Model integrity check failed: " + model.name());
                    }
                    return candidate;
                });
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
