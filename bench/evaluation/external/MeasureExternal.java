import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.*;
import org.dynamisengine.nn.inference.llama31metal.LlamaTokenizer;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Resident worker for the external JVM tokenizers. Mirrors Measure.java and never loads Burr. */
public class MeasureExternal {
    interface Arm { int[] encode(String text,boolean bos,boolean special); byte[] decode(int[] ids); }
    static final int BOS=128000;
    static final HexFormat hex=HexFormat.of();
    static Arm arm;
    static Path dir;
    static String mode,profile,span,shortText,extra;
    static int depth;
    static int[] expected;

    /** The tokenizer ExpressoInference 0.3.0 shipped before it delegated to Burr. */
    static Arm historical(Path gguf)throws Exception{
        var t=LlamaTokenizer.load(gguf);
        return new Arm(){
            public int[] encode(String s,boolean bos,boolean special){return t.encode(s,bos,special);}
            public byte[] decode(int[] ids){
                var out=new java.io.ByteArrayOutputStream();
                for(int id:ids)out.writeBytes(t.tokenBytes(id,true));
                return out.toByteArray();
            }
        };
    }

    /** JTokkit's public API cannot emit control IDs from text, so only the control fixtures split on them here. */
    static Arm jtokkit(Path definition)throws Exception{
        var ranks=new HashMap<byte[],Integer>();
        for(String l:Files.readAllLines(definition.resolve("ranks.tsv"))){String[] f=l.split("\t");ranks.put(hex.parseHex(f[0]),Integer.valueOf(f[1]));}
        var specials=new HashMap<String,Integer>();
        for(String l:Files.readAllLines(definition.resolve("specials.tsv"))){String[] f=l.split("\t");specials.put(new String(hex.parseHex(f[0]),UTF_8),Integer.valueOf(f[1]));}
        String json=Files.readString(definition.resolve("pattern.txt"));
        var registry=Encodings.newLazyEncodingRegistry();
        registry.registerGptBytePairEncoding(new GptBytePairEncodingParams("llama31",Pattern.compile(json,Pattern.UNICODE_CHARACTER_CLASS),ranks,specials));
        Encoding e=registry.getEncoding("llama31").orElseThrow();
        var controls=Pattern.compile(specials.keySet().stream().sorted(Comparator.comparingInt(String::length).reversed()).map(Pattern::quote).collect(Collectors.joining("|")));
        return new Arm(){
            public int[] encode(String s,boolean bos,boolean special){
                if(!special)return owned(e.encodeOrdinary(s),bos);
                var out=IntStream.builder();if(bos)out.add(BOS);
                var m=controls.matcher(s);int at=0;
                while(m.find()){
                    for(int id:e.encodeOrdinary(s.substring(at,m.start())).toArray())out.add(id);
                    out.add(specials.get(m.group()));at=m.end();
                }
                for(int id:e.encodeOrdinary(s.substring(at)).toArray())out.add(id);
                return out.build().toArray();
            }
            int[] owned(IntArrayList ids,boolean bos){
                if(!bos)return ids.toArray();
                int n=ids.size();int[] out=new int[n+1];out[0]=BOS;
                for(int i=0;i<n;i++)out[i+1]=ids.get(i);
                return out;
            }
            public byte[] decode(int[] ids){
                var list=new IntArrayList(ids.length);for(int id:ids)list.add(id);
                return e.decodeBytes(list);
            }
        };
    }
    static int[] encode(){
        if(depth==4096)return arm.encode(shortText,true,false);
        int[] a=arm.encode(extra,true,false),b=arm.encode(shortText,false,false);
        int[] c=Arrays.copyOf(a,a.length+b.length);
        System.arraycopy(b,0,c,a.length,b.length);
        return c;
    }
    static void check(int[] ids){
        int i=Arrays.mismatch(expected,ids);
        if(i>=0)throw new AssertionError("ordered ID "+i);
    }
    static void load(int n)throws Exception{
        depth=n;
        try(var rows=Files.lines(dir.resolve("prompts/tokens-"+(n==4096?"4":"32")+"k.csv"))){
            expected=rows.skip(1).limit(n).mapToInt(s->Integer.parseInt(s.split(",")[1])).toArray();
        }
        if(expected.length!=n)throw new AssertionError();
    }
    static String digest(String... fields)throws Exception{
        var h=MessageDigest.getInstance("SHA-256");
        for(String x:fields){byte[] b=x.getBytes(UTF_8);h.update(ByteBuffer.allocate(8).putLong(b.length).array());h.update(b);}
        return hex.formatHex(h.digest());
    }
    static String row(String[] f)throws Exception{
        String s=new String(hex.parseHex(f[2]),UTF_8),policy=f[1];
        int[] ids=arm.encode(s,policy.contains("bos"),policy.equals("control"));
        if(policy.contains("eos")){ids=Arrays.copyOf(ids,ids.length+1);ids[ids.length-1]=128009;}
        return f[0]+"\t"+digest(f[0],profile,policy,span,s)+"\t"+(ids.length==0?"-":Arrays.stream(ids).mapToObj(Integer::toString).collect(Collectors.joining(" ")));
    }
    static void verify(String stage,List<String> failures)throws Exception{
        int pinned=0;
        for(String line:Files.readAllLines(dir.resolve("pinned.tsv")).stream().skip(1).toList()){
            String[] f=line.split("\t",-1);
            String s=new String(hex.parseHex(f[3]),UTF_8);
            int[] want=f[4].isEmpty()?new int[0]:Arrays.stream(f[4].split(",")).mapToInt(Integer::parseInt).toArray();
            boolean bos=f[1].equals("1"),special=f[2].equals("1");pinned++;
            int[] ids=arm.encode(s,bos,special);
            int at=Arrays.mismatch(want,ids);
            if(at>=0)failures.add(stage+"\tpinned\t"+f[0]+"\tbos="+f[1]+"\tspecial="+f[2]+"\tat="+at+"\tgot="+(at<ids.length?ids[at]:"end")+"\twant="+(at<want.length?want[at]:"end"));
            else{
                int[] body=bos?Arrays.copyOfRange(ids,1,ids.length):ids;
                if((mode.equals("HISTORICAL")||!special)&&!Arrays.equals(arm.decode(body),s.getBytes(UTF_8)))failures.add(stage+"\tdecode\t"+f[0]);
            }
        }
        var rows=new LinkedHashMap<String,String>();var source=new HashMap<String,String[]>();
        for(String l:Files.readAllLines(dir.resolve("replay.tsv"))){String[] f=l.split("\t",-1);source.put(f[0],f);rows.put(f[0],row(f));}
        for(int i=1;i<=4;i++)for(String a:List.of("a","b")){
            String k="interleave-"+a+".0"+i;
            if(!row(source.get(k)).equals(rows.get(k)))failures.add(stage+"\tinterleave\t"+k);
        }
        for(String l:Files.readAllLines(dir.resolve("native.tsv")).stream().skip(1).toList()){
            String k=l.split("\t",2)[0];
            if(!l.equals(rows.get(k)))failures.add(stage+"\tplanned\t"+k);
        }
        for(int d:new int[]{4096,32768}){load(d);try{check(encode());}catch(AssertionError e){failures.add(stage+"\tprompt\t"+d+"\t"+e.getMessage());}}
        for(String name:List.of("4096-warm","4096-scored","32768-warm","32768-scored")){var t=texts(name);for(int i=0;i<t.text().length;i++)if(!Arrays.equals(arm.encode(t.text()[i],true,false),t.ids()[i]))failures.add(stage+"\tunseen\t"+name+"\t"+i);}
        Files.writeString(dir.resolve(mode+"."+stage+".tsv"),"case\tinput_sha256\tids\n"+String.join("\n",rows.values())+"\n");
        System.out.println(stage+" pinned "+pinned+" planned "+rows.size()+" failures so far "+failures.size());
    }
    record Texts(String[] text,int[][] ids){}
    static Texts warmed,scored;
    static boolean unseen;
    static int ring,next;
    static Texts texts(String name)throws Exception{
        var text=new ArrayList<String>();var ids=new ArrayList<int[]>();
        try(var in=new java.io.DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(dir.resolve("unseen/"+name+".docs")),1<<20))){
            while(in.available()>0)text.add(new String(in.readNBytes(in.readInt()),UTF_8));
        }
        try(var in=new java.io.DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(dir.resolve("unseen/"+name+".ids")),1<<20))){
            while(in.available()>0){int[] x=new int[in.readInt()];for(int i=0;i<x.length;i++)x[i]=in.readInt();ids.add(x);}
        }
        if(text.size()!=ids.size())throw new AssertionError(name);
        return new Texts(text.toArray(String[]::new),ids.toArray(int[][]::new));
    }
    static long gc(){return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(x->x.getCollectionCount()).sum();}
    static final com.sun.management.ThreadMXBean bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    static void interval(int n,String kind){
        int[][] results=new int[n][];
        boolean empty=kind.equals("empty");
        String[] in=new String[n];int[][] want=new int[n][];
        Arrays.fill(want,expected);
        boolean fresh=unseen&&!empty;
        if(fresh)for(int i=0;i<n;i++){
            Texts t=kind.equals("warm")?warmed:scored;
            int k=kind.equals("warm")?ring++%t.text().length:next++;
            in[i]=t.text()[k];want[i]=t.ids()[k];
        }
        long g=gc(),alloc=bean.getCurrentThreadAllocatedBytes();
        long start=System.nanoTime();
        for(int i=0;i<n;i++)results[i]=empty?expected:fresh?arm.encode(in[i],true,false):encode();
        long ns=System.nanoTime()-start;
        long bytes=bean.getCurrentThreadAllocatedBytes()-alloc,collections=gc()-g;
        var unique=Collections.newSetFromMap(new IdentityHashMap<int[],Boolean>());
        for(int i=0;i<n;i++){int[] r=results[i];if(!Arrays.equals(r,want[i]))throw new AssertionError("ordered IDs, request "+i);if(!empty&&!unique.add(r))throw new AssertionError("aliased IDs");}
        System.out.printf(Locale.ROOT,"{\"kind\":\"%s\",\"n\":%d,\"ns\":%d,\"bytes\":%d,\"gc\":%d}%n",kind,n,ns,bytes,collections);
    }
    public static void main(String[] args)throws Exception{
        dir=Path.of(args[0]);Path definition=Path.of(args[1]);profile=args[2];span=args[3];mode=args[4];
        arm=mode.equals("HISTORICAL")?historical(Path.of(args[5])):jtokkit(definition);
        shortText=Files.readString(dir.resolve("prompts/short-prefix.txt"));
        extra=Files.readString(dir.resolve("prompts/extra-prefix.txt"));
        String action=args[6];
        if(action.equals("verify")){
            var failures=new ArrayList<String>();
            verify("before",failures);
            for(int d:new int[]{4096,32768}){load(d);try{for(int j=0;j<(d==4096?512:64);j++)check(encode());}catch(AssertionError e){failures.add("warm\tprompt\t"+d);}}
            verify("after",failures);
            Files.write(dir.resolve(mode+".failures.tsv"),failures);
            System.exit(failures.isEmpty()?0:1);
        }
        String workload=args[7];load(Integer.parseInt(workload.split("-")[0]));unseen=workload.endsWith("-unseen");
        int warm=Integer.parseInt(args[8]),n=Integer.parseInt(args[9]),probe=Integer.parseInt(args[10]),tails=Integer.parseInt(args[11]);
        if(unseen){warmed=texts(depth+"-warm");scored=texts(depth+"-scored");}
        check(encode());
        for(int i=0;i<16;i++)interval(warm,"warm");
        switch(action){
            case "diagnostic"->{interval(n,"empty");interval(probe/2,"half");for(int i=0;i<5;i++)interval(probe,"probe");}
            case "tail"->{for(int i=0;i<tails;i++)interval(1,"latency");}
            case "sample"->{for(int i=0;i<48;i++)interval(n,"measure");}
            default->throw new AssertionError(action);
        }
    }
}
