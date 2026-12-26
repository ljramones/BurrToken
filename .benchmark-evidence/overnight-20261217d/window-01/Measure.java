import org.dynamisengine.burr.*;
import org.dynamisengine.burr.conformance.ConformanceSuite;
import java.lang.management.ManagementFactory;
import java.nio.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.stream.*;
import static java.nio.charset.StandardCharsets.UTF_8;
public class Measure {
    static E2Encoder encoder;
    static Path dir;
    static String profile,span,shortText,extra;
    static int depth;
    static int[] expected;
    static final EncodeOptions opts=new EncodeOptions(true,false);
    static final HexFormat hex=HexFormat.of();
    static int[] encode(){
        if(depth==4096)return encoder.encode(shortText,opts);
        int[] a=encoder.encode(extra,opts);
        int[] b=encoder.encode(shortText,opts);
        int[] c=Arrays.copyOf(a,a.length+b.length-1);
        System.arraycopy(b,1,c,a.length,b.length-1);
        return c;
    }
    static void check(int[] ids){
        int i=Arrays.mismatch(expected,ids);
        if(i>=0)throw new AssertionError("ordered ID "+i);
    }
    static String digest(String... fields)throws Exception{
        var h=MessageDigest.getInstance("SHA-256");
        for(String x:fields){
            byte[] b=x.getBytes(UTF_8);
            h.update(ByteBuffer.allocate(8).putLong(b.length).array());
            h.update(b);
        }
        return hex.formatHex(h.digest());
    }
    static String row(String line)throws Exception{
        String[] f=line.split("\t",-1);
        String s=new String(hex.parseHex(f[2]),UTF_8);
        String policy=f[1];
        if(policy.equals("control")&&!s.equals("<|eot_id|>"))throw new AssertionError();
        int[] ids=encoder.encode(s,new EncodeOptions(policy.contains("bos"),policy.equals("control")));
        if(policy.contains("eos")){
            ids=Arrays.copyOf(ids,ids.length+1);
            ids[ids.length-1]=128009;
        }
        for(int i=0;i<2;i++){
            byte[] actual=encoder.reference().decode(ids,i==1).getBytes(UTF_8);
            if(!Arrays.equals(actual,hex.parseHex(f[3+i])))throw new AssertionError("invalid decode "+f[0]);
        }
        String ordered=ids.length==0?"-":Arrays.stream(ids).mapToObj(Integer::toString).collect(Collectors.joining(" "));
        return f[0]+"\t"+digest(f[0],profile,policy,span,s)+"\t"+ordered;
    }
    static void verify(String stage)throws Exception{
        var subject=new E2ParityTest(encoder);
        System.out.println(stage+" "+ConformanceSuite.verify(subject));
        var lines=Files.readAllLines(dir.resolve("replay.tsv"));
        var rows=new LinkedHashMap<String,String>();
        for(String l:lines)rows.put(l.split("\t",2)[0],row(l));
        for(int i=1;i<=4;i++)for(String a:List.of("a","b")){
            String id="interleave-"+a+".0"+i;
            String l=lines.stream().filter(x->x.startsWith(id+"\t")).findFirst().orElseThrow();
            if(!row(l).equals(rows.get(id)))throw new AssertionError(id);
        }
        Files.writeString(dir.resolve(stage+".tsv"),"case\tinput_sha256\tids\n"+String.join("\n",rows.values())+"\n",StandardOpenOption.CREATE_NEW);
        for(int i:new int[]{4096,32768}){load(i);check(encode());}
        var m=E2ParityTest.class.getDeclaredMethod("checkBoundaries");
        m.setAccessible(true);m.invoke(subject);
        System.out.println(stage+" cases="+rows.size()+" interleaved=8 depths=4096,32768 "+encoder.coverage());
    }
    static void load(int n)throws Exception{
        depth=n;
        var file=dir.resolve("prompts/tokens-"+(n==4096?"4":"32")+"k.csv");
        try(var rows=Files.lines(file)){
            expected=rows.skip(1).limit(n).mapToInt(s->Integer.parseInt(s.split(",")[1])).toArray();
        }
        if(expected.length!=n)throw new AssertionError();
    }
    static long gc(){return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(x->x.getCollectionCount()).sum();}
    static com.sun.management.ThreadMXBean bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    static void interval(int n,String kind){
        int[][] results=new int[n][];
        boolean empty=kind.equals("empty");
        var before=encoder.coverage();
        long g=gc(), alloc=bean.getCurrentThreadAllocatedBytes();
        long start=System.nanoTime();
        for(int i=0;i<n;i++)results[i]=empty?expected:encode();
        long ns=System.nanoTime()-start;
        long bytes=bean.getCurrentThreadAllocatedBytes()-alloc, collections=gc()-g;
        var after=encoder.coverage();
        var unique=Collections.newSetFromMap(new IdentityHashMap<int[],Boolean>());
        for(int[] r:results){
            check(r);
            if(!empty&&!unique.add(r))throw new AssertionError("aliased IDs");
        }
        System.out.printf(Locale.ROOT,"{\"kind\":\"%s\",\"n\":%d,\"ns\":%d,\"bytes\":%d,\"gc\":%d,\"vector\":%d,\"scalar\":%d,\"reference\":%d,\"lanes\":%d,\"scratch\":%d}%n",kind,n,ns,bytes,collections,after.vectorPoints()-before.vectorPoints(),after.scalarPoints()-before.scalarPoints(),after.referenceCalls()-before.referenceCalls(),after.lanes(),after.retainedScratchBytes());
    }
    public static void main(String[] args)throws Exception{
        dir=Path.of(args[0]);profile=args[1];span=args[2];
        encoder=new E2Encoder(ScalarParity.readDefinition(dir.resolve("e2")),profile,E2Encoder.Mode.valueOf(args[3]));
        shortText=Files.readString(dir.resolve("prompts/short-prefix.txt"));
        extra=Files.readString(dir.resolve("prompts/extra-prefix.txt"));
        String action=args[4];
        if(action.equals("verify")){
            verify(args[3]+".before");
            for(int n:new int[]{4096,32768}){
                load(n);for(int j=0;j<(n==4096?512:64);j++)check(encode());
            }
            verify(args[3]+".after");return;
        }
        load(Integer.parseInt(args[5]));
        int n=Integer.parseInt(args[6]);
        check(encode());
        for(int i=0;i<16;i++)interval(n,"warm");
        if(action.equals("diagnostic")){
            interval(n,"empty");interval(n/2,"half");
            for(int i=0;i<5;i++)interval(n,"probe");
        }else if(action.equals("tail")){
            for(int i=0;i<16*n;i++)interval(1,"latency");
        }else if(action.equals("sample")){
            // Enough batches for every mode to pay for garbage collection at its steady rate.
            for(int i=0;i<48;i++)interval(n,"measure");
        }
        else throw new AssertionError();
    }
}
