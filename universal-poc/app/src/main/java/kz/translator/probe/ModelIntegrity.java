package kz.translator.probe;

import java.io.*;
import java.security.*;

/** Streaming verification before a downloaded model is made available to inference. */
final class ModelIntegrity {
    private ModelIntegrity() {}
    static boolean verify(InputStream input, long expectedBytes, String sha256) throws IOException {
        if (expectedBytes <= 0 || sha256 == null || !sha256.matches("[0-9a-fA-F]{64}"))
            throw new IllegalArgumentException("Pinned size and SHA-256 required");
        final MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
        byte[] buffer = new byte[65536];
        long total = 0;
        int n;
        while ((n = input.read(buffer)) != -1) {
            if (n == 0) throw new IOException("Stream made no progress");
            if (n > expectedBytes - total) return false;
            total += n;
            digest.update(buffer, 0, n);
        }
        byte[] expected = new byte[32];
        for (int i = 0; i < expected.length; i++)
            expected[i] = (byte) Integer.parseInt(sha256.substring(i * 2, i * 2 + 2), 16);
        return total == expectedBytes && MessageDigest.isEqual(expected, digest.digest());
    }
}
