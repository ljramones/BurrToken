import org.dynamisengine.burr.*;
import org.dynamisengine.burr.conformance.ConformanceSuite;
import java.lang.management.ManagementFactory;
import java.nio.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.stream.*;
import static java.nio.charset.StandardCharsets.UTF_8;
/**
 * X13 companion kit. Times the X13 prototype library through its public API only, keeping nothing between calls.
 * DEFAULT encodes a ready-made String, as in the main kit. The other three start from the document's UTF-8 bytes:
 * LENIENT converts them with new String(bytes, UTF_8), STRICT with a UTF-8 decoder that reports malformed input,
 * and DIRECT passes them to encodeUtf8. Strings and byte arrays are prepared outside the timer.
 */
public class MeasureLibrary {
    static Tokenizer tokenizer;
    static final int STRING=0,LENIENT=1,STRICT=2,DIRECT=3;
    static int route;
    static int[] call(String text,EncodeOptions options){return route==STRING?tokenizer.encode(text,options):bytes(text.getBytes(UTF_8),options);}
    static int[] bytes(byte[] b,EncodeOptions options){
        return switch(route){
            case LENIENT->tokenizer.encode(new String(b,UTF_8),options);
            case STRICT->tokenizer.encode(strict(b),options);
            case DIRECT->tokenizer.encodeUtf8(b,0,b.length,options);
            default->throw new AssertionError("route "+route);
        };
    }
    /** What a caller must do to reject malformed UTF-8 before calling encode(String). */
    static String strict(byte[] b){
        var decoder=UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
        CharBuffer chars=CharBuffer.allocate(b.length);
        if(decoder.decode(ByteBuffer.wrap(b),chars,true).isError()||decoder.flush(chars).isError())throw new IllegalArgumentException("Text is not valid UTF-8");
        return chars.flip().toString();
    }
    /** The condition in Tokenizer.encodeUtf8 under which it decodes to a String instead, read once before any timing. */
    static boolean directRoute(Tokenizer t,EncodeOptions o)throws Exception{
        var general=Tokenizer.class.getDeclaredField("general");general.setAccessible(true);
        var controls=Tokenizer.class.getDeclaredField("controlsByPrefix");controls.setAccessible(true);
        var packed=Tokenizer.class.getDeclaredMethod("x13Packed");packed.setAccessible(true);
        return general.get(t)==null&&packed.invoke(t)!=null&&!(o.parseSpecial()&&controls.get(t)==null);
    }
    static int[] document(Texts t,int i){return route==STRING?tokenizer.encode(t.text()[i],opts):bytes(t.raw()[i],opts);}
    record Subject() implements ConformanceSuite.Subject{
        public int[] encode(String s,boolean bos,boolean special){return call(s,new EncodeOptions(bos,special));}
        public String decode(int[] ids,boolean special){return tokenizer.decode(ids,special);}
        public byte[] tokenBytes(int id,boolean special){return tokenizer.tokenBytes(id,special);}
        public int vocabularySize(){return tokenizer.vocabularySize();}
        public boolean isEndOfGeneration(int id){return tokenizer.isEndOfGeneration(id);}
    }
    static Path dir;
    static String profile,span,shortText,extra;
    static int depth;
    static int[] expected;
    static final EncodeOptions opts=new EncodeOptions(true,false);
    static final HexFormat hex=HexFormat.of();
    static int[] encode(){
        if(depth==4096)return call(shortText,opts);
        int[] a=call(extra,opts);
        int[] b=call(shortText,opts);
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
        int[] ids=call(s,new EncodeOptions(policy.contains("bos"),policy.equals("control")));
        if(policy.contains("eos")){
            ids=Arrays.copyOf(ids,ids.length+1);
            ids[ids.length-1]=128009;
        }
        for(int i=0;i<2;i++){
            byte[] actual=tokenizer.decode(ids,i==1).getBytes(UTF_8);
            if(!Arrays.equals(actual,hex.parseHex(f[3+i])))throw new AssertionError("invalid decode "+f[0]);
        }
        String ordered=ids.length==0?"-":Arrays.stream(ids).mapToObj(Integer::toString).collect(Collectors.joining(" "));
        return f[0]+"\t"+digest(f[0],profile,policy,span,s)+"\t"+ordered;
    }
    static void verify(String stage)throws Exception{
        System.out.println(stage+" "+tokenizer.encoderPath()+" "+ConformanceSuite.verify(new Subject()));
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
        int documents=0;for(String name:List.of("4096-warm","4096-scored","32768-warm","32768-scored")){var t=texts(name);documents+=t.text().length;for(int i=0;i<t.text().length;i++)if(!Arrays.equals(document(t,i),t.ids()[i]))throw new AssertionError(name+" "+i);}
        System.out.println(stage+" unseen="+documents+" cases="+rows.size()+" interleaved=8 depths=4096,32768");
    }
    static void load(int n)throws Exception{
        depth=n;
        var file=dir.resolve("prompts/tokens-"+(n==4096?"4":"32")+"k.csv");
        try(var rows=Files.lines(file)){
            expected=rows.skip(1).limit(n).mapToInt(s->Integer.parseInt(s.split(",")[1])).toArray();
        }
        if(expected.length!=n)throw new AssertionError();
    }
    record Texts(String[] text,byte[][] raw,int[][] ids){}
    static Texts warmed,scored;
    static boolean unseen;
    static int ring,next;
    static Texts texts(String name)throws Exception{
        var text=new ArrayList<String>();var raw=new ArrayList<byte[]>();var ids=new ArrayList<int[]>();
        try(var in=new java.io.DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(dir.resolve("unseen/"+name+".docs")),1<<20))){
            while(in.available()>0){byte[] b=in.readNBytes(in.readInt());raw.add(b);text.add(new String(b,UTF_8));}
        }
        try(var in=new java.io.DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(dir.resolve("unseen/"+name+".ids")),1<<20))){
            while(in.available()>0){int[] x=new int[in.readInt()];for(int i=0;i<x.length;i++)x[i]=in.readInt();ids.add(x);}
        }
        if(text.size()!=ids.size())throw new AssertionError(name);
        return new Texts(text.toArray(String[]::new),raw.toArray(byte[][]::new),ids.toArray(int[][]::new));
    }
    static int path(Tokenizer.EncoderPath p){return tokenizer.encoderPath()==p?1:0;}
    static long gc(){return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(x->x.getCollectionCount()).sum();}
    static com.sun.management.ThreadMXBean bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    static void interval(int n,String kind){
        int[][] results=new int[n][];
        boolean empty=kind.equals("empty");
        String[] in=new String[n];byte[][] inb=new byte[n][];int[][] want=new int[n][];
        Arrays.fill(want,expected);
        boolean fresh=unseen&&!empty;
        if(fresh)for(int i=0;i<n;i++){
            Texts t=kind.equals("warm")?warmed:scored;
            int k=kind.equals("warm")?ring++%t.text().length:next++;
            in[i]=t.text()[k];inb[i]=t.raw()[k];want[i]=t.ids()[k];
        }
        long g=gc(), alloc=bean.getCurrentThreadAllocatedBytes();
        long start=System.nanoTime();
        for(int i=0;i<n;i++)results[i]=empty?expected:fresh?(route==STRING?tokenizer.encode(in[i],opts):bytes(inb[i],opts)):encode();
        long ns=System.nanoTime()-start;
        long bytes=bean.getCurrentThreadAllocatedBytes()-alloc, collections=gc()-g;
        var unique=Collections.newSetFromMap(new IdentityHashMap<int[],Boolean>());
        for(int i=0;i<n;i++){
            int[] r=results[i];
            if(!Arrays.equals(r,want[i]))throw new AssertionError("ordered IDs, request "+i);
            if(!empty&&!unique.add(r))throw new AssertionError("aliased IDs");
        }
        System.out.printf(Locale.ROOT,"{\"kind\":\"%s\",\"n\":%d,\"ns\":%d,\"bytes\":%d,\"gc\":%d,\"vector\":%d,\"scalar\":%d,\"reference\":%d,\"lanes\":%d,\"scratch\":%d}%n",kind,n,ns,bytes,collections,path(Tokenizer.EncoderPath.VECTOR),path(Tokenizer.EncoderPath.SCALAR),path(Tokenizer.EncoderPath.REFERENCE),0,0);
    }
    public static void main(String[] args)throws Exception{
        dir=Path.of(args[0]);profile=args[1];span=args[2];
        tokenizer=Tokenizer.prepare(ScalarParity.readDefinition(dir.resolve("e2")),profile);
        // The library picks its own path. Without the Vector API module it must be the scalar one.
        if(tokenizer.encoderPath()!=(args[3].endsWith("SCALAR")?Tokenizer.EncoderPath.SCALAR:Tokenizer.EncoderPath.VECTOR))throw new AssertionError("path "+tokenizer.encoderPath());
        route=switch(args[3]){case "DEFAULT"->STRING;case "LENIENT"->LENIENT;case "STRICT"->STRICT;case "DIRECT"->DIRECT;default->throw new AssertionError(args[3]);};
        // DIRECT must take the byte route, not a fallback through a String.
        if(route==DIRECT&&!directRoute(tokenizer,opts))throw new AssertionError("no direct UTF-8 route");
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
        String workload=args[5];load(Integer.parseInt(workload.split("-")[0]));unseen=workload.endsWith("-unseen");
        int warm=Integer.parseInt(args[6]),n=Integer.parseInt(args[7]),probe=Integer.parseInt(args[8]),tails=Integer.parseInt(args[9]);
        if(unseen){warmed=texts(depth+"-warm");scored=texts(depth+"-scored");}
        check(encode());
        for(int i=0;i<16;i++)interval(warm,"warm");
        if(action.equals("diagnostic")){
            interval(n,"empty");interval(probe/2,"half");
            for(int i=0;i<5;i++)interval(probe,"probe");
        }else if(action.equals("tail")){
            for(int i=0;i<tails;i++)interval(1,"latency");
        }else if(action.equals("sample")){
            // Enough batches for every mode to pay for garbage collection at its steady rate.
            for(int i=0;i<48;i++)interval(n,"measure");
        }
        else throw new AssertionError();
    }
}
