import org.dynamisengine.burrtoken.*;
import java.nio.file.*;
import java.net.*;
import java.util.*;
import java.io.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public class Collect {
    static java.lang.reflect.Method ref;
    static void require(boolean b) {if(!b)throw new AssertionError();}
    static void checkWindow(){
        String marker=System.getenv("X15_MARKER");
        if(marker!=null&&!Files.notExists(Path.of(marker)))throw new IllegalStateException("HOLD");
    }
    static void one(String name,boolean special,TokenEncoder reused)throws Exception{
        checkWindow();
        byte[] source=Files.readAllBytes(Path.of("private/in",name));
        String s=new String(source,UTF_8);
        require(Arrays.equals(source,s.getBytes(UTF_8)));
        int[] baseline=(int[])ref.invoke(null,s,special);
        Trace.clear();
        int[] ids=Bridge.reference(s,special);
        require(Arrays.equals(ids,baseline));
        require(Bridge.decoded.equals(ref.getDeclaringClass().getField("decoded").get(null)));
        if(!s.equals(Bridge.decoded)) System.out.println("cleanup "+name);
        int off=0,pos=0,control=0;
        var tmp=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(tmp)){
            out.writeInt(Trace.spans.size());
            for(byte[] span:Trace.spans){
                if(span==null){
                    int id=Trace.controls.get(control++);
                    require(id==ids[pos++]&&Bridge.raw[id].length==0);
                    if(pos>1){
                        require(special);
                        byte[] b=Bridge.tok.tokenBytes(id,true);
                        require(Arrays.equals(b,0,b.length,source,off,off+b.length));off+=b.length;
                    }
                    out.writeInt(-1);out.writeInt(id);continue;
                }
                int stop=off+span.length,start=pos;
                require(Arrays.equals(span,0,span.length,source,off,stop));
                while(off<stop){
                    byte[] part=Bridge.raw[ids[pos++]];
                    require(part.length>0 && off+part.length<=stop &&
                        Arrays.equals(part,0,part.length,source,off,off+part.length));
                    off+=part.length;
                }
                require(pos>start);
                out.writeInt(pos-start);
                for(int i=start;i<pos;i++)out.writeInt(ids[i]);
            }
            require(pos==ids.length && off==source.length && control==Trace.controls.size());
            if(!special)require(control==1);
        }
        Trace.clear();
        require(Arrays.equals(reused.encode(s,new EncodeOptions(true,special)),baseline));
        Trace.clear();
        Files.write(Path.of("private/trace",name),tmp.toByteArray());
    }
    public static void main(String[] args)throws Exception{
        checkWindow();
        try(var cl=new URLClassLoader(new URL[]{Path.of("build/pristine").toUri().toURL()},ClassLoader.getPlatformClassLoader())){
            Class<?> clean=Class.forName("Bridge",true,cl);
            require(clean!=Bridge.class);
            clean.getMethod("init",String.class,String.class).invoke(null,args[0],"build/pristine");
            ref=clean.getMethod("reference",String.class,boolean.class);
            Bridge.init(args[0],"build/research");
            try(var v=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(Path.of("private/vocab"))))){
                for(byte[] b:Bridge.raw){v.writeInt(b.length);v.write(b);}
            }
            TokenEncoder reused=Bridge.tok.newEncoder();
            int count=0;
            for(String line:Files.readAllLines(Path.of(args[1]))){
                String[] parts=line.split(" ");
                one(parts[0],parts.length>1,reused);count++;
            }
            System.out.println("PASS "+count+" pristine traced reused spans public_decode controls");
        }
    }
}
