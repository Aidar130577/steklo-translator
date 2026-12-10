package kz.translator.core;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.Arrays;
public final class ModelFileInstallerTest {
 public static void main(String[] args) throws Exception {
  Path dir=Files.createTempDirectory("model-install-test");
  Path target=dir.resolve("model.onnx");
  byte[] good={1,2,3}, old={9};
  StringBuilder hash=new StringBuilder();
  for(byte v:MessageDigest.getInstance("SHA-256").digest(good)) hash.append(String.format("%02x",v & 255));
  try {
   Files.write(target,old);
   for(byte[] bad:new byte[][]{{1,2},{1,2,3,4},{1,2,4}}){
    boolean rejected=false;
    try {ModelFileInstaller.install(new ByteArrayInputStream(bad),target,3,hash.toString());}
    catch(IOException expected){rejected=true;}
    if(!rejected || !Arrays.equals(old,Files.readAllBytes(target)))throw new AssertionError("rollback");
    try(java.util.stream.Stream<Path> paths=Files.list(dir)){if(paths.count()!=1)throw new AssertionError("temporary leak");}
   }
   for(int stopAt:new int[]{1,3,4}) {
    java.util.concurrent.atomic.AtomicInteger checks=new java.util.concurrent.atomic.AtomicInteger();
    boolean cancelled=false;
    try {ModelFileInstaller.install(new ByteArrayInputStream(good),target,3,hash.toString(),()->checks.incrementAndGet()>=stopAt);}
    catch(InterruptedIOException expected){cancelled=true;}
    if(!cancelled || !Arrays.equals(old,Files.readAllBytes(target)))throw new AssertionError("cancel rollback "+stopAt);
    try(java.util.stream.Stream<Path> paths=Files.list(dir)){if(paths.count()!=1)throw new AssertionError("cancel temporary leak");}
   }
   // Cancel after checksum verification has started, not during download.
   byte[] large=new byte[262144];
   Arrays.fill(large,(byte)7);
   StringBuilder largeHash=new StringBuilder();
   for(byte v:MessageDigest.getInstance("SHA-256").digest(large)) largeHash.append(String.format("%02x",v & 255));
   java.util.concurrent.atomic.AtomicInteger checksumChecks=new java.util.concurrent.atomic.AtomicInteger();
   boolean checksumCancelled=false;
   try {
    ModelFileInstaller.install(new ByteArrayInputStream(large),target,large.length,largeHash.toString(),
      ()->checksumChecks.incrementAndGet()>=8);
   } catch(InterruptedIOException expected){checksumCancelled=true;}
   if(!checksumCancelled || checksumChecks.get()!=8 || !Arrays.equals(old,Files.readAllBytes(target)))
    throw new AssertionError("checksum cancellation rollback");
   try(java.util.stream.Stream<Path> paths=Files.list(dir)){if(paths.count()!=1)throw new AssertionError("checksum temporary leak");}
   ModelFileInstaller.install(new ByteArrayInputStream(good),target,3,hash.toString());
   if(!Arrays.equals(good,Files.readAllBytes(target)))throw new AssertionError("activation");
   System.out.println("ModelFileInstallerTest PASS");
  } finally {Files.deleteIfExists(target);Files.deleteIfExists(dir);}
 }
}
