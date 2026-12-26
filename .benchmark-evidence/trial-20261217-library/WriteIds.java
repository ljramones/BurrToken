package org.dynamisengine.burr;
import java.io.*;import java.nio.file.*;
/** Expected IDs of the development documents, from the reference encoder that matches llama.cpp. */
public class WriteIds{public static void main(String[] a)throws Exception{var t=Tokenizer.prepare(Qualify.definition(Path.of(a[0])),a[1]);
 for(String n:new String[]{"4096-warm","4096-scored","32768-warm","32768-scored"})try(var o=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(Path.of(a[0]).resolve("unseen/"+n+".ids"))))){for(String s:LibScreen.documents(Path.of(a[0]),n)){int[] x=t.encodeReference(s,EncodeOptions.RAW);o.writeInt(x.length);for(int i:x)o.writeInt(i);}}}}
