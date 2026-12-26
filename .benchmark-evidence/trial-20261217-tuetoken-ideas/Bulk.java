import org.dynamisengine.burr.*;import java.nio.*;import java.nio.file.*;import java.util.*;import java.util.concurrent.*;import java.util.concurrent.atomic.*;import static java.nio.charset.StandardCharsets.UTF_8;
/** Bulk.java DIR ID DOCS THREADS private|shared [bits] : four passes over a big document set, keeping all IDs. */
public class Bulk{
 public static void main(String[] a)throws Exception{
  PackedTrial.dir=Path.of(a[0]);int threads=Integer.parseInt(a[3]);boolean shared=a[4].equals("shared");int bits=a.length>5?Integer.parseInt(a[5]):20;
  byte[] d=Files.readAllBytes(Path.of(a[2]));var l=new ArrayList<String>();long size=0;for(int at=0;at<d.length;){int n=ByteBuffer.wrap(d,at,4).getInt();l.add(new String(d,at+4,n,UTF_8));size+=n;at+=4+n;}d=null;
  String[] docs=l.toArray(new String[0]);l=null;var o=new EncodeOptions(false,false);
  var root=new PackedEncoder(ScalarParity.readDefinition(PackedTrial.dir.resolve("e2")),a[1]);
  // Compile everything on other text and other tables first.
  {var w=new PackedEncoder.Words(16,12);var e=new PackedEncoder(root,shared?w:null);long end=System.nanoTime()+4_000_000_000L;var warm=PackedTrial.docs("4096-warm");while(System.nanoTime()<end){if(Math.random()<.2)e=new PackedEncoder(root,shared?new PackedEncoder.Words(16,12):null);for(String s:warm)e.encode(s,o);}}
  PackedEncoder.Words words=shared?new PackedEncoder.Words(bits,bits-3):null;var es=new PackedEncoder[threads];for(int i=0;i<threads;i++)es[i]=new PackedEncoder(root,words);
  int[][] out=null;var rate=new StringBuilder();var pool=Executors.newFixedThreadPool(threads);
  for(int pass=0;pass<8;pass++){if(pass==4){rate.append(" | fresh tables:");words=shared?new PackedEncoder.Words(bits,bits-3):null;for(int i=0;i<threads;i++)es[i]=new PackedEncoder(root,words);}int[][] r=new int[docs.length][];out=null;System.gc();var next=new AtomicInteger();var fs=new ArrayList<Future<?>>();long t=System.nanoTime();
   for(int i=0;i<threads;i++){var e=es[i];fs.add(pool.submit(()->{for(int k;(k=next.getAndIncrement())<docs.length;)r[k]=e.encode(docs[k],o);}));}
   for(var f:fs)f.get();rate.append(String.format(" %.2f",size/(double)(System.nanoTime()-t)));out=r;}
  pool.shutdown();long merged=0;for(var e:es)merged+=e.mergedPieces();
  var sha=java.security.MessageDigest.getInstance("SHA-256");long ids=0;for(int[] x:out){var bb=ByteBuffer.allocate(4*x.length).order(ByteOrder.LITTLE_ENDIAN);bb.asIntBuffer().put(x);sha.update(bb.array());ids+=x.length;}
  System.out.printf("%-7s %2d threads GB/s:%s  ids %d %s  merges %.1fM  %s%n",a[4],threads,rate,ids,HexFormat.of().formatHex(sha.digest()).substring(0,16),merged/1e6,words==null?"":words.filled());
 }
}
