import org.dynamisengine.burr.*;import java.nio.file.*;import java.util.*;
/** Cost of one call on short messages, cut from the development documents. */
public class Short{public static void main(String[] a)throws Exception{Path d=Path.of(a[0]);var t=Tokenizer.prepare(ScalarParity.readDefinition(d.resolve("e2")),a[1]);var o=new EncodeOptions(true,false);
 String all=Files.readString(d.resolve("prompts/extra-prefix.txt"));var b=new StringBuilder();
 for(int n:new int[]{20,100,400,1600}){var s=new String[512];var r=new Random(n);for(int i=0;i<s.length;i++){int p=r.nextInt(all.length()-n);s[i]=all.substring(p,p+n);}
  double best=1e9;long x=0;for(int k=0;k<60;k++){long q=System.nanoTime();for(String z:s)x+=t.encode(z,o).length;best=Math.min(best,(System.nanoTime()-q)/1e3/s.length);}b.append(String.format("%d chars %.2f us   ",n,best));}
 System.out.println(b);}}
