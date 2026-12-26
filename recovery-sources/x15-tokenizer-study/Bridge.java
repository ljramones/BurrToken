import org.dynamisengine.burrtoken.*;
import java.nio.file.*;
import java.io.*;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public final class Bridge {
    static Tokenizer tok;
    static byte[][] raw;
    static final String ID="burr.llama31-bpe.v1:18dce9a168352b6fb4fbcd86a0a0355b68b3488f16db6a889e3c70370594d3e3";
    static void check(boolean b) { if(!b)throw new AssertionError(); }
    static String string(DataInputStream d)throws Exception{
        int n=d.readInt();byte[] b=d.readNBytes(n);check(b.length==n);
        return new String(b,UTF_8);
    }
    public static void init(String def,String origin)throws Exception{
        try(var d=new DataInputStream(new BufferedInputStream(Files.newInputStream(Path.of(def))))){
            int bos=d.readInt(),eos=d.readInt(),n=d.readInt();
            String[] v=new String[n];int[] t=new int[n];
            for(int i=0;i<n;i++){v[i]=string(d);t[i]=d.readInt();}
            String[] m=new String[d.readInt()];
            for(int i=0;i<m.length;i++)m[i]=string(d);
            check(d.read()==-1);
            tok=Tokenizer.prepare(new TokenizerDefinition("gpt2","llama-bpe",Map.of(),v,t,m,bos,eos),ID);
            check(tok.encoderPath()==Tokenizer.EncoderPath.SCALAR);
            raw=new byte[n][];
            for(int i=0;i<n;i++)raw[i]=tok.tokenBytes(i,false);
        }
        for(String name:List.of("Bridge","Tokenizer","PackedEncoder","TokenizerDefinition","EncodeOptions","TokenEncoder")){
            Class<?> c=Class.forName(name.equals("Bridge")?name:"org.dynamisengine.burrtoken."+name);
            Path from=Path.of(c.getProtectionDomain().getCodeSource().getLocation().toURI());
            check(Files.isSameFile(from,Path.of(origin)));
            System.out.println("origin "+from.getFileName()+" "+c.getName());
        }
        System.out.println(tok.definitionId()+" "+tok.encoderPath());
    }
    public static String decoded;
    public static int[] reference(String s,boolean specials){
        int[] ids=tok.encode(s,specials?new EncodeOptions(true,true):EncodeOptions.RAW);
        check(ids[0]==tok.bosTokenId());
        decoded=tok.decode(Arrays.copyOfRange(ids,1,ids.length),specials);
        return ids;
    }
}
