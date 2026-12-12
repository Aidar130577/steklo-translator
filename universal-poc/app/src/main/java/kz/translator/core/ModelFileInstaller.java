package kz.translator.core;
import java.io.*;
import java.nio.file.*;
/** Installs a single model file into app-private storage; caller owns input. */
public final class ModelFileInstaller {
 private ModelFileInstaller() {}
 public static void install(InputStream input, Path target, long size, String sha) throws IOException {
  install(input,target,size,sha,()->false);
 }
 /** Cooperative cancellation; caller must close a blocked network stream separately. */
 public static void install(InputStream input, Path target, long size, String sha, java.util.function.BooleanSupplier cancelled) throws IOException {
  java.util.Objects.requireNonNull(cancelled);
  checkCancelled(cancelled);
  if(size<0 || sha==null || !sha.matches("[0-9a-fA-F]{64}")) throw new IllegalArgumentException("Invalid manifest");
  Path absolute=target.toAbsolutePath();
  Path tmp=Files.createTempFile(absolute.getParent(),"model-", ".part");
  try {
   try(FileOutputStream out=new FileOutputStream(tmp.toFile())) {
    byte[] b=new byte[65536]; long left=size;
    while(left>0){checkCancelled(cancelled); int n=input.read(b,0,(int)Math.min(left,b.length)); if(n<0)throw new IOException("Incomplete model"); if(n==0){int single=input.read(); if(single<0)throw new IOException("Incomplete model"); out.write(single); left--; continue;} out.write(b,0,n); left-=n;}
    checkCancelled(cancelled);
    if(input.read()!=-1)throw new IOException("Oversized model");
    out.getFD().sync();
   }
   try(InputStream check=new FilterInputStream(Files.newInputStream(tmp)) {
    @Override public int read() throws IOException {checkCancelled(cancelled); return super.read();}
    @Override public int read(byte[] b,int off,int len) throws IOException {checkCancelled(cancelled); return super.read(b,off,len);}
   }){if(!ModelIntegrity.verify(check,size,sha))throw new IOException("Model digest mismatch");}
   checkCancelled(cancelled);
   Files.move(tmp,absolute,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
  } finally {Files.deleteIfExists(tmp);}
 }
 private static void checkCancelled(java.util.function.BooleanSupplier cancelled) throws InterruptedIOException {
  if(cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Model installation cancelled");
 }
}
