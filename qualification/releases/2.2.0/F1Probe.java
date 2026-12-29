import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.Random;
import java.util.Spliterator;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.stream.Stream;
import org.dynamisengine.burrtoken.ModelInput;
import org.dynamisengine.burrtoken.ModelInputBatch;
import org.dynamisengine.burrtoken.ModelInputOptions;
import org.dynamisengine.burrtoken.ModelInputs;
import org.dynamisengine.burrtoken.Tokenizer;
import org.dynamisengine.burrtoken.TokenizerFailure;

/**
 * F1 reproducer: batch preparation memory and refusal order, through the public API only. Run one scenario per JVM
 * with a bounded heap. It prints one result line; the run script adds the JVM options and the JAR digest.
 *
 * Scenarios: lazy-singles SIZE WIDTH | lazy-pairs SIZE WIDTH | lazy-mismatch SIZE1 SIZE2 WIDTH |
 * repeat-singles ROWS WIDTH PIECES | repeat-pairs ROWS WIDTH PIECES | late-failure ROWS WIDTH PIECES |
 * late-refuse ROWS WIDTH | equal SEED | reuse
 */
public final class F1Probe {
    static final String FIXTURE = """
            {"version":"1.0","truncation":null,"padding":null,"added_tokens":[%s,%s,%s,%s,%s],
             "normalizer":{"type":"BertNormalizer","clean_text":true,"handle_chinese_chars":true,"strip_accents":null,
              "lowercase":true},
             "pre_tokenizer":{"type":"BertPreTokenizer"},
             "post_processor":{"type":"TemplateProcessing",
              "single":[{"SpecialToken":{"id":"[CLS]","type_id":0}},{"Sequence":{"id":"A","type_id":0}},{"SpecialToken":{"id":"[SEP]","type_id":0}}],
              "pair":[{"SpecialToken":{"id":"[CLS]","type_id":0}},{"Sequence":{"id":"A","type_id":0}},{"SpecialToken":{"id":"[SEP]","type_id":0}},{"Sequence":{"id":"B","type_id":1}},{"SpecialToken":{"id":"[SEP]","type_id":1}}],
              "special_tokens":{"[CLS]":{"id":"[CLS]","ids":[2],"tokens":["[CLS]"]},"[SEP]":{"id":"[SEP]","ids":[3],"tokens":["[SEP]"]}}},
             "decoder":{"type":"WordPiece","prefix":"##","cleanup":true},
             "model":{"type":"WordPiece","unk_token":"[UNK]","continuing_subword_prefix":"##",
              "max_input_chars_per_word":100,"vocab":{"[PAD]":0,"[UNK]":1,"[CLS]":2,"[SEP]":3,"[MASK]":4,
              "a":5,"b":6,"##b":7,"x":8,"y":9,"hello":10,"world":11,"##s":12,",":13,"[":14,"]":15,"pad":16,
              "sep":17,"cls":18,"mask":19,"unk":20,"!":21,"'":22,"t":23,"don":24,"\\u4e2d":25,"##a":26}}}
            """.formatted(special(0, "[PAD]"), special(1, "[UNK]"), special(2, "[CLS]"), special(3, "[SEP]"),
            special(4, "[MASK]"));

    static String special(int id, String content) {
        return ("{\"id\":%d,\"content\":\"%s\",\"single_word\":false,\"lstrip\":false,\"rstrip\":false,"
                + "\"normalized\":false,\"special\":true}").formatted(id, content);
    }

    /** A list that reports a size but fails if anything reads, iterates or copies its elements. */
    static final class LazyList extends AbstractList<String> {
        final int size;
        final String name;
        LazyList(int size, String name) { this.size = size; this.name = name; }
        RuntimeException touched(String how) { return new IllegalStateException("MATERIALIZED " + name + " via " + how); }
        @Override public int size() { return size; }
        @Override public String get(int index) { throw touched("get"); }
        @Override public Iterator<String> iterator() { throw touched("iterator"); }
        @Override public ListIterator<String> listIterator() { throw touched("listIterator"); }
        @Override public ListIterator<String> listIterator(int index) { throw touched("listIterator"); }
        @Override public Object[] toArray() { throw touched("toArray"); }
        @Override public <T> T[] toArray(T[] a) { throw touched("toArray"); }
        @Override public <T> T[] toArray(IntFunction<T[]> generator) { throw touched("toArray"); }
        @Override public Spliterator<String> spliterator() { throw touched("spliterator"); }
        @Override public Stream<String> stream() { throw touched("stream"); }
        @Override public void forEach(Consumer<? super String> action) { throw touched("forEach"); }
    }

    static String words(int n, String word) { return String.join(" ", Collections.nCopies(n, word)); }

    static String describe(Throwable t) {
        if (t instanceof OutOfMemoryError) return "OOM";
        if (t instanceof ModelInputBatch.Failure f)
            return "FAILURE row=" + f.row() + " code=" + f.code() + " unit=" + f.unit() + " position=" + f.position()
                    + " msg=" + f.getMessage();
        if (t instanceof TokenizerFailure f)
            return "REFUSED " + t.getClass().getSimpleName() + " code=" + f.code() + " msg=" + t.getMessage();
        if (t.getMessage() != null && t.getMessage().startsWith("MATERIALIZED")) return t.getMessage();
        return "THREW " + t.getClass().getName() + " msg=" + t.getMessage();
    }

    static String digest(ModelInputBatch b) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        feed(md, b.rows(), b.width());
        feed(md, b.inputIds());
        feed(md, b.attentionMask());
        feed(md, b.tokenTypeIds());
        feed(md, b.lengths());
        for (int r = 0; r < b.rows(); r++) md.update((byte) (b.truncated(r) ? 1 : 0));
        return HexFormat.of().formatHex(md.digest()).substring(0, 16);
    }

    static void feed(MessageDigest md, int... values) {
        for (int v : values) md.update(new byte[]{(byte) (v >>> 24), (byte) (v >>> 16), (byte) (v >>> 8), (byte) v});
    }

    static long tenuredPeak() {
        long peak = 0;
        for (MemoryPoolMXBean p : ManagementFactory.getMemoryPoolMXBeans())
            if (p.getType() == MemoryType.HEAP && p.getName().toLowerCase().contains("tenured"))
                peak = Math.max(peak, p.getPeakUsage().getUsed());
        return peak;
    }

    public static void main(String[] args) throws Exception {
        Thread watchdog = new Thread(() -> {
            try { Thread.sleep(150_000); } catch (InterruptedException e) { return; }
            System.out.println("RESULT " + String.join(" ", args) + " | TIMEOUT");
            Runtime.getRuntime().halt(3);
        });
        watchdog.setDaemon(true);
        watchdog.start();
        Path dir = Files.createTempDirectory("f1probe");
        Path file = Files.writeString(dir.resolve("tokenizer.json"), FIXTURE, StandardCharsets.UTF_8);
        ModelInputs inputs = Tokenizer.loadExperimental(file).modelInputs();
        Files.delete(file);
        Files.delete(dir);
        String outcome;
        try {
            outcome = run(inputs, args);
        } catch (Throwable t) {
            outcome = describe(t);
        }
        System.out.println("RESULT " + String.join(" ", args) + " | " + outcome + " | tenuredPeakMiB="
                + (tenuredPeak() >> 20) + " maxHeapMiB=" + (Runtime.getRuntime().maxMemory() >> 20));
    }

    static String run(ModelInputs inputs, String[] a) throws Exception {
        String s = a[0];
        switch (s) {
            case "lazy-singles": {
                return ok(inputs.singles(new LazyList(Integer.parseInt(a[1]), "texts"),
                        ModelInputOptions.truncating(Integer.parseInt(a[2]))));
            }
            case "lazy-pairs": {
                var l = new LazyList(Integer.parseInt(a[1]), "first");
                return ok(inputs.pairs(l, new LazyList(Integer.parseInt(a[1]), "second"),
                        ModelInputOptions.truncating(Integer.parseInt(a[2]))));
            }
            case "lazy-mismatch": {
                return ok(inputs.pairs(new LazyList(Integer.parseInt(a[1]), "first"),
                        new LazyList(Integer.parseInt(a[2]), "second"),
                        ModelInputOptions.truncating(Integer.parseInt(a[3]))));
            }
            case "repeat-singles": {
                int rows = Integer.parseInt(a[1]), width = Integer.parseInt(a[2]), pieces = Integer.parseInt(a[3]);
                return ok(inputs.singles(Collections.nCopies(rows, words(pieces, "x")), ModelInputOptions.truncating(width)));
            }
            case "repeat-pairs": {
                int rows = Integer.parseInt(a[1]), width = Integer.parseInt(a[2]), pieces = Integer.parseInt(a[3]);
                return ok(inputs.pairs(Collections.nCopies(rows, words(pieces, "x")),
                        Collections.nCopies(rows, words(pieces, "y")), ModelInputOptions.truncating(width)));
            }
            case "late-failure": {
                int rows = Integer.parseInt(a[1]), width = Integer.parseInt(a[2]), pieces = Integer.parseInt(a[3]);
                List<String> texts = new ArrayList<>(Collections.nCopies(rows - 1, words(pieces, "x")));
                texts.add("a\ud800");
                return ok(inputs.singles(texts, ModelInputOptions.truncating(width)));
            }
            case "late-refuse": {
                int rows = Integer.parseInt(a[1]), width = Integer.parseInt(a[2]);
                List<String> texts = new ArrayList<>(Collections.nCopies(rows - 1, "a b"));
                texts.add(words(width, "x"));
                return ok(inputs.singles(texts, ModelInputOptions.refusing(width)));
            }
            case "at-limit-singles": {
                int width = Integer.parseInt(a[1]), rows = ModelInputs.MAX_BATCH_POSITIONS / width + Integer.parseInt(a[2]);
                return ok(inputs.singles(Collections.nCopies(rows, "a b"), ModelInputOptions.truncating(width)));
            }
            case "at-limit-pairs": {
                int width = Integer.parseInt(a[1]), rows = ModelInputs.MAX_BATCH_POSITIONS / width + Integer.parseInt(a[2]);
                return ok(inputs.pairs(Collections.nCopies(rows, "a"), Collections.nCopies(rows, "b"),
                        ModelInputOptions.truncating(width)));
            }
            case "one-huge-row": {
                int pieces = Integer.parseInt(a[1]), width = Integer.parseInt(a[2]);
                return ok(inputs.singles(List.of(words(pieces, "x")), ModelInputOptions.truncating(width)));
            }
            case "equal":
                return equal(inputs, Long.parseLong(a[1]));
            case "reuse": {
                List<String> bad = List.of("a", "b", "a\udc00");
                String first;
                try { inputs.singles(bad, ModelInputOptions.truncating(8)); first = "no failure"; }
                catch (Throwable t) { first = describe(t); }
                ModelInputBatch after = inputs.singles(List.of("a", "b"), ModelInputOptions.truncating(8));
                boolean same = after.row(1).equals(inputs.single("b", ModelInputOptions.truncating(8)));
                return "first=" + first + " ; after: " + ok(after) + " rowEqualsSingle=" + same;
            }
            default:
                throw new IllegalArgumentException("unknown scenario " + s);
        }
    }

    static String ok(ModelInputBatch b) throws Exception {
        int truncated = 0;
        for (int r = 0; r < b.rows(); r++) if (b.truncated(r)) truncated++;
        return "OK rows=" + b.rows() + " width=" + b.width() + " truncatedRows=" + truncated + " digest=" + digest(b);
    }

    /** A seeded mixed corpus through every batch shape and option; returns a digest of every outcome. */
    static String equal(ModelInputs inputs, long seed) throws Exception {
        Random rnd = new Random(seed);
        String[] vocab = {"a", "b", "x", "y", "hello", "world", "don't", "[PAD]", "[SEP]", "[CLS]", "[MASK]", "[UNK]",
                "\u4e2d", "abab", "zzz", ",", "!", "hellos", "  ", "\t", "ÁB", "x\u0301", "\u00a0", ""};
        List<String> texts = new ArrayList<>();
        for (int i = 0; i < 160; i++) {
            int n = rnd.nextInt(10) == 0 ? 40 + rnd.nextInt(80) : rnd.nextInt(12);
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < n; k++) sb.append(vocab[rnd.nextInt(vocab.length)]).append(rnd.nextInt(5) == 0 ? "" : " ");
            texts.add(sb.toString());
        }
        texts.set(7, "");
        texts.set(11, "[PAD] [PAD]");
        List<String> seconds = new ArrayList<>(texts);
        Collections.shuffle(seconds, rnd);
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        int calls = 0, rowsChecked = 0, failures = 0;
        int[] widths = {1, 2, 3, 4, 5, 8, 9, 16, 33, 128};
        for (int width : widths) {
            for (var overflow : ModelInputOptions.Overflow.values()) {
                for (boolean parse : new boolean[]{false, true}) {
                    var options = new ModelInputOptions(width, overflow, parse);
                    for (int from = 0; from < texts.size(); from += 40) {
                        List<String> a = texts.subList(from, from + 40), b = seconds.subList(from, from + 40);
                        String one, two;
                        try {
                            ModelInputBatch batch = inputs.singles(a, options);
                            one = ok(batch);
                            for (int r = 0; r < batch.rows(); r++, rowsChecked++)
                                if (!batch.row(r).equals(inputs.single(a.get(r), options))) one += " ROWMISMATCH" + r;
                        } catch (Throwable t) { one = describe(t); failures++; }
                        try {
                            ModelInputBatch batch = inputs.pairs(a, b, options);
                            two = ok(batch);
                            for (int r = 0; r < batch.rows(); r++, rowsChecked++)
                                if (!batch.row(r).equals(inputs.pair(a.get(r), b.get(r), options))) two += " ROWMISMATCH" + r;
                        } catch (Throwable t) { two = describe(t); failures++; }
                        calls += 2;
                        String line = width + " " + overflow + " " + parse + " " + from + " | " + one + " | " + two + "\n";
                        md.update(line.getBytes(StandardCharsets.UTF_8));
                        if (System.getenv("F1_EQUAL_TRACE") != null) System.out.print(line);
                    }
                }
            }
        }
        return "EQUAL calls=" + calls + " rowsChecked=" + rowsChecked + " failures=" + failures + " digest="
                + HexFormat.of().formatHex(md.digest());
    }
}
