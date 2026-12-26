import org.dynamisengine.burr.*;import java.nio.file.*;import java.util.*;import java.util.concurrent.*;
/** Sixteen workers fill fresh, tiny and large shared tables at once. Every result must equal the reference. */
public class Race{public static void main(String[] a)throws Exception{PackedTrial.dir=Path.of(a[0]);var o=new EncodeOptions(true,false);
 for(boolean vec:new boolean[]{true,false}){var root=new PackedEncoder(ScalarParity.readDefinition(PackedTrial.dir.resolve("e2")),a[1],true,vec);var docs=PackedTrial.docs("4096-scored");int n=docs.size();int[][] want=new int[n][];for(int i=0;i<n;i++)want[i]=root.reference().encode(docs.get(i),o);
 long checks=0;var pool=Executors.newFixedThreadPool(16);for(int round=0;round<60;round++){var words=new PackedEncoder.Words(round%3==0?6:round%3==1?12:18,round%3==0?4:round%3==1?9:14);var go=new CountDownLatch(1);var fs=new ArrayList<Future<Integer>>();
  for(int w=0;w<16;w++){int seed=w;fs.add(pool.submit(()->{var e=new PackedEncoder(root,words);go.await();int c=0;for(int k=0;k<n;k++){int i=seed<8?k:(k*7+seed*31)%n;if(!Arrays.equals(want[i],e.encode(docs.get(i),o)))throw new AssertionError("document "+i);c++;}return c;}));}
  go.countDown();for(var f:fs)checks+=f.get();}
 pool.shutdown();System.out.println((vec?"vector":"scalar")+": "+checks+" documents checked under contention");}}}
