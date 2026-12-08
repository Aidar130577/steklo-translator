package kz.translator.core;
import java.io.*;
public final class ModelIntegrityTest {
    private static final String HASH = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static void check(boolean ok, String name) { if (!ok) throw new AssertionError(name); }
    private static InputStream stream(String s) { return new ByteArrayInputStream(s.getBytes(java.nio.charset.StandardCharsets.US_ASCII)); }
    public static void main(String[] args) throws IOException {
        check(ModelIntegrity.verify(stream("abc"), 3, HASH), "valid");
        check(!ModelIntegrity.verify(stream("abd"), 3, HASH), "corrupt");
        check(!ModelIntegrity.verify(stream("ab"), 3, HASH), "truncated");
        check(!ModelIntegrity.verify(stream("abcd"), 3, HASH), "trailing");
        InputStream zero = new FilterInputStream(stream("abc")) {
            @Override public int read(byte[] b, int off, int len) { return 0; }
        };
        check(ModelIntegrity.verify(zero, 3, HASH), "zero bulk reads");
        try { ModelIntegrity.verify(stream("abc"), 3, "bad"); throw new AssertionError("manifest"); }
        catch (IllegalArgumentException expected) {}
        System.out.println("ModelIntegrityTest: 6 PASS");
    }
}
