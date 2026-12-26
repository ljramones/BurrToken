import java.nio.file.*;import java.util.*;import java.util.regex.*;
/** Check every ID on this machine, then time the library. Usage: java Run.java [ROUNDS] */
public class Run{
 static final Path HERE=Path.of("").toAbsolutePath(),DATA=HERE.resolve("data");static final StringBuilder report=new StringBuilder();
 static final String JAVA=Path.of(System.getProperty("java.home"),"bin","java").toString(),S=java.io.File.pathSeparator;
 static void say(String x){System.out.println(x);report.append(x).append('\n');}
 static String value(String name)throws Exception{var m=Pattern.compile("\""+name+"\": \"([^\"]+)\"").matcher(Files.readString(DATA.resolve("ledger-check.json")));m.find();return m.group(1);}
 static String run(String... c)throws Exception{var p=new ProcessBuilder(c).redirectErrorStream(true).start();String s=new String(p.getInputStream().readAllBytes());if(p.waitFor()!=0){System.out.println(s);throw new IllegalStateException("FAILED: "+String.join(" ",c));}return s;}
 static String info(String... c){try{return run(c).strip();}catch(Exception e){return "unknown";}}
 static String[] command(String mode,String... more)throws Exception{
  var c=new ArrayList<>(List.of(JAVA,"-Xms512m","-Xmx2g","-XX:+UseG1GC"));if(!mode.equals("DEFAULTSCALAR"))c.addAll(List.of("--add-modules","jdk.incubator.vector"));
  boolean old=mode.equals("REFERENCE");
  c.addAll(List.of("-cp",old?"lib/burr-0.1.0.jar"+S+"lib/burr-0.1.0-conformance.jar"+S+"lib/old":"lib/burr.jar"+S+"lib/burr-0.1.0-conformance.jar"+S+"lib/classes",old?"Measure":"MeasureLibrary",DATA.toString(),value("profile"),value("spans"),mode));
  c.addAll(List.of(more));return c.toArray(String[]::new);}
 public static void main(String[] a)throws Exception{
  if(Runtime.version().feature()!=25){System.out.println("This needs JDK 25, and this is "+Runtime.version());System.exit(1);}
  int rounds=a.length>0?Integer.parseInt(a[0]):5;
  var names=new LinkedHashMap<String,String>();names.put("DEFAULT","Burr, vector");names.put("DEFAULTSCALAR","Burr, scalar");names.put("KEEP","Burr, remembering words");names.put("REFERENCE","Burr 0.1.0");
  say(info("sysctl","-n","machdep.cpu.brand_string")+", "+info("sysctl","-n","hw.physicalcpu")+" cores, "+System.getProperty("os.name")+" "+System.getProperty("os.version")+" "+System.getProperty("os.arch")+", JDK "+Runtime.version());
  say("\nEvery ID against llama.cpp, before and after use");
  for(String m:names.keySet()){
   for(String s:List.of("before","after"))Files.deleteIfExists(DATA.resolve(m+"."+s+".tsv"));
   run(command(m,"verify"));
   for(String s:List.of("before","after"))run(JAVA,"-cp","lib/old","Score","exact","data/plan.tsv","data/native.tsv","data/"+m+"."+s+".tsv");
   for(String s:List.of("before","after"))Files.delete(DATA.resolve(m+"."+s+".tsv"));
   say("  all match  "+names.get(m));}
  var work=new LinkedHashMap<String,String[]>();work.put("4096-unseen",new String[]{"4K new text","512","16","128","768"});work.put("32768-unseen",new String[]{"32K new text","64","2","16","96"});
  work.put("4096-repeat",new String[]{"4K same prompt","512","128","512","1024"});work.put("32768-repeat",new String[]{"32K same prompt","128","16","128","128"});
  say("\nMicroseconds per text, median of "+rounds+" fresh processes (smallest to largest)");
  var row=Pattern.compile("\"kind\":\"measure\",\"n\":(\\d+),\"ns\":(\\d+)");
  for(var w:work.entrySet()){
   var times=new LinkedHashMap<String,List<Double>>();for(String m:names.keySet())times.put(m,new ArrayList<>());
   for(int r=0;r<rounds;r++){var order=new ArrayList<>(names.keySet());Collections.rotate(order,r);
    for(String m:order){var f=w.getValue();var x=row.matcher(run(command(m,"sample",w.getKey(),f[1],f[2],f[3],f[4])));double n=0,ns=0;while(x.find()){n+=Double.parseDouble(x.group(1));ns+=Double.parseDouble(x.group(2));}times.get(m).add(ns/n/1000);}}
   say("  "+w.getValue()[0]);
   for(var t:times.entrySet()){var l=t.getValue();Collections.sort(l);say(String.format("    %-24s %9.1f   (%.1f to %.1f)",names.get(t.getKey()),l.get(l.size()/2),l.getFirst(),l.getLast()));}}
  Files.writeString(HERE.resolve("result.txt"),report);System.out.println("\nSaved in result.txt");}}
