package kz.translator.core;

import java.io.*;
import java.security.*;

/** Verifies a model stream against a trusted manifest before activation. */
public final class ModelIntegrity {
    private ModelIntegrity() {}
    public static boolean verify(InputStream input, long expectedBytes, String sha256) throws IOException {
        if (expectedBytes < 0 || sha256 == null || !sha256.matches("[0-9a-fA-F]{64}"))
            throw new IllegalArgumentException("Invalid model manifest");
        byte[] expected = new byte[32];
        for (int i = 0; i < 32; i++) expected[i] = (byte) Integer.parseInt(sha256.substring(i*2,i*2+2),16);
        final MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        byte[] buffer = new byte[65536];
        long remaining = expectedBytes;
        while (remaining > 0) {
            int n = input.read(buffer, 0, (int)Math.min(buffer.length, remaining));
            if (n < 0) return false;
            if (n == 0) {
                int single = input.read();
                if (single < 0) return false;
                digest.update((byte) single);
                remaining--;
                continue;
            }
            digest.update(buffer, 0, n);
            remaining -= n;
        }
        return input.read() == -1 && MessageDigest.isEqual(expected, digest.digest());
    }
}
