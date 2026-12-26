import org.dynamisengine.burr.*;import java.nio.file.*;
/** Where a cold start goes: Java itself, reading the definition, preparing it, then the first calls. */
public class Start{public static void main(String[] a)throws Exception{
 double up=System.currentTimeMillis()-ProcessHandle.current().info().startInstant().get().toEpochMilli();long t0=System.nanoTime();
 var d=ScalarParity.readDefinition(Path.of(a[0],"e2"));long t1=System.nanoTime();var t=Tokenizer.prepare(d,a[1]);long t2=System.nanoTime();
 String s=Files.readString(Path.of(a[0],"prompts/short-prefix.txt"));long t3=System.nanoTime();int n=t.encode(s,EncodeOptions.RAW).length;long t4=System.nanoTime();t.encode(s,EncodeOptions.RAW);long t5=System.nanoTime();
 d=null;System.gc();long used=Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory();
 System.out.printf("java %.0f ms | read %.0f | prepare %.0f | first 4K call %.1f | second %.1f | heap kept %.0f MB | %s%n",up,(t1-t0)/1e6,(t2-t1)/1e6,(t4-t3)/1e6,(t5-t4)/1e6,used/1e6,t.encoderPath());}}
