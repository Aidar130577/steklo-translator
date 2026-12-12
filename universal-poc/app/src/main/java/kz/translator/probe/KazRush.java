package kz.translator.probe;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

final class KazRush implements AutoCloseable {
    static {
        System.loadLibrary("kazrush");
    }

    private long model;

    KazRush(File file) throws IOException {
        model = open(file.getAbsolutePath());
        if (model == 0) throw new IOException("KazRush model unavailable");
    }

    String translate(String input) {
        byte[] translated = generate(model, input.getBytes(StandardCharsets.UTF_8));
        return translated == null ? null : new String(translated, StandardCharsets.UTF_8).trim();
    }

    @Override
    public void close() {
        if (model != 0) dispose(model);
        model = 0;
    }

    private static native long open(String path);
    private static native byte[] generate(long model, byte[] input);
    private static native void dispose(long model);
}
