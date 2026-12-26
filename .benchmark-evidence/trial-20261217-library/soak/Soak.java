package org.dynamisengine.burr;
import java.nio.file.*;import java.util.*;import java.util.concurrent.*;import java.util.concurrent.atomic.*;import java.util.stream.*;
/** Compare every way to encode with the reference encoder, on real files and then on random text until the time is up. */
public class Soak{
 static Tokenizer t;static final AtomicLong texts=new AtomicLong(),chars=new AtomicLong(),ids=new AtomicLong(),bad=new AtomicLong(),errors=new AtomicLong();
 static int[] run(Callable<int[]> c,String[] why)throws Exception{try{return c.call();}catch(RuntimeException x){if(!(x instanceof TokenizerFailure e))throw x;why[0]=e.code()+" "+e.unit()+" "+e.position();return null;}}
 static void check(String s,EncodeOptions o,TokenEncoder keep,TokenEncoder shared,String from)throws Exception{
  String[] w=new String[1];int[] want=run(()->t.encodeReference(s,o),w);
  if(want==null)errors.incrementAndGet();else ids.addAndGet(want.length);
  for(int k=0;k<4;k++){final int q=k;String[] g=new String[1];int[] got=run(()->q==0?t.encode(s,o):q==1||q==3?keep.encode(s,o):shared.encode(s,o),g);
   if(!Arrays.equals(want,got)||!Objects.equals(w[0],g[0])){if(bad.incrementAndGet()<5)System.out.println("DIFFERENT way "+k+" "+from+" length "+s.length()+" "+w[0]+" / "+g[0]);}
   else if(got!=null&&got.length>0)got[0]=-7;}
  texts.incrementAndGet();chars.addAndGet(s.length());}
 static String random(Random r,List<String> words){
  var b=new StringBuilder();int n=1+(int)Math.pow(r.nextDouble()*14,3)/(r.nextInt(3)+1);int style=r.nextInt(6);
  for(int i=0;i<n;i++)switch(r.nextInt(style==0?3:style==1?14:9)){
   case 0,1,2->b.append(r.nextBoolean()?" ":"").append(words.get(r.nextInt(words.size())));
   case 3->b.append(" \n\r\t\u000b\f\u0085  　".charAt(r.nextInt(10)));
   case 4->b.append("!.,;:'\"#$%&()*+-/=<>?@[]^_`{|}~".charAt(r.nextInt(31)));
   case 5->b.append(r.nextInt(r.nextInt(5)==0?100000000:1000));
   case 6->b.append("'sS tTrReEvVmMlLdDſK".charAt(r.nextInt(20)));
   case 7->{char[] u=words.get(r.nextInt(words.size())).toCharArray();for(int j=0;j<u.length;j++)if(r.nextInt(3)==0)u[j]=(char)(33+r.nextInt(94));b.append(u);}
   case 8->b.append(String.valueOf((char)(33+r.nextInt(94))).repeat(r.nextInt(r.nextInt(20)==0?400:20)));
   case 9->b.appendCodePoint(r.nextInt(0x3000));
   case 10->{int c=r.nextInt(0x110000);if(c>=0xd800&&c<0xe000&&r.nextInt(50)!=0)c=0x4e00;b.appendCodePoint(c);}
   case 11->b.append(r.nextInt(3)==0?"<|eot_id|>":r.nextBoolean()?"<|begin_of_text|>":"<|start_header_id|>");
   case 12->b.append("<|eot_i").append(r.nextInt(3));
   default->b.appendCodePoint(0x1f300+r.nextInt(600));}
  return b.toString();}
 public static void main(String[] a)throws Exception{
  t=Tokenizer.prepare(Qualify.definition(Path.of(a[0])),a[1]);System.out.println("path "+t.encoderPath()+" from "+Path.of(Tokenizer.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getFileName());
  int workers=10;long limit=Long.parseLong(a[2])*1000000000L;List<Path> files;
  try(Stream<Path> s=Files.walk(Path.of(a[3]))){files=s.filter(p->{String n=p.toString();return Files.isRegularFile(p)&&!n.contains("/.git/")&&!n.contains("/.benchmark-evidence/")&&(n.endsWith(".java")||n.endsWith(".md")||n.endsWith(".py")||n.endsWith(".json")||n.endsWith(".cpp")||n.endsWith(".h")||n.endsWith(".xml")||n.endsWith(".txt")||n.endsWith(".glsl")||n.endsWith(".yml")||n.endsWith(".html")||n.endsWith(".js"));}).sorted().toList();}
  var words=new ConcurrentSkipListSet<String>();var at=new AtomicInteger();var table=t.newWordTable(64);long start=System.nanoTime();
  try(var pool=Executors.newFixedThreadPool(workers)){
   var f=new ArrayList<Future<?>>();for(int w=0;w<workers;w++)f.add(pool.submit(()->{var keep=t.newEncoder();var shared=t.newEncoder(table);
    for(int i;(i=at.getAndIncrement())<files.size()&&System.nanoTime()-start<limit;){byte[] b;try{if(Files.size(files.get(i))>2000000)continue;b=Files.readAllBytes(files.get(i));}catch(java.io.IOException e){continue;}
     String s=new String(b,"UTF-8");check(s,i%2==0?EncodeOptions.RAW:new EncodeOptions(true,true),keep,shared,files.get(i).getFileName().toString());if(words.size()<60000)for(String x:s.split("\\s+",2000))if(x.length()<80)words.add(x);}return null;}));
   for(var x:f)x.get();
   System.out.printf("files: %,d texts, %,d characters, %,d IDs each, %d differences, %.0f s%n",texts.get(),chars.get(),ids.get(),bad.get(),(System.nanoTime()-start)/1e9);
   var list=List.copyOf(words);long random=System.nanoTime();f.clear();texts.set(0);chars.set(0);ids.set(0);
   for(int w=0;w<workers;w++){long seed=Long.parseLong(a[4])+w;f.add(pool.submit(()->{var r=new Random(seed);var keep=t.newEncoder();var shared=t.newEncoder(table);
     for(int i=0;System.nanoTime()-random<limit;i++){String s=random(r,list);check(s,new EncodeOptions(r.nextBoolean(),r.nextBoolean()),keep,shared,"seed "+seed+" text "+i);if(r.nextInt(2000)==0)keep.clear();}return null;}));}
   for(var x:f)x.get();
   System.out.printf("random: %,d texts, %,d characters, %,d IDs each, %,d malformed and reported alike, %d differences%n",texts.get(),chars.get(),ids.get(),errors.get(),bad.get());}
  System.exit(bad.get()==0?0:1);}}
