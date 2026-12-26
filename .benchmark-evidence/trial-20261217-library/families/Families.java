// Survey prototype: one general byte-level BPE reference that copies llama.cpp b12977, checked against it per family.
// Usage: java Families.java profiles.tsv flags.txt vocab.gguf inputs.hex expected.ids [parseSpecial 0|1]
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Families {
    // ---------------- GGUF metadata ----------------
    static Map<String, Object> gguf(Path path) throws IOException {
        try (FileChannel ch = FileChannel.open(path)) {
            ByteBuffer b = ch.map(FileChannel.MapMode.READ_ONLY, 0, Math.min(ch.size(), Integer.MAX_VALUE)).order(ByteOrder.LITTLE_ENDIAN);
            if (b.getInt() != 0x46554747) throw new IOException("not GGUF");
            b.getInt(); b.getLong();
            long n = b.getLong();
            Map<String, Object> kv = new HashMap<>();
            for (long i = 0; i < n; i++) {
                String key = str(b);
                Object v = value(b, b.getInt());
                if (key.startsWith("tokenizer.")) kv.put(key.substring(10), v);
                else if (key.equals("general.name")) kv.put("general.name", v);
            }
            return kv;
        }
    }
    static String str(ByteBuffer b) { byte[] x = new byte[(int) b.getLong()]; b.get(x); return new String(x, StandardCharsets.UTF_8); }
    static Object value(ByteBuffer b, int t) {
        switch (t) {
            case 0: case 1: case 7: return (long) b.get();
            case 2: case 3: return (long) b.getShort();
            case 4: return b.getInt() & 0xffffffffL;
            case 5: return (long) b.getInt();
            case 6: return (double) b.getFloat();
            case 8: return str(b);
            case 10: case 11: return b.getLong();
            case 12: return b.getDouble();
            case 9: {
                int et = b.getInt(); int n = (int) b.getLong();
                if (et == 8) { String[] a = new String[n]; for (int i = 0; i < n; i++) a[i] = str(b); return a; }
                if (et == 6) { float[] a = new float[n]; for (int i = 0; i < n; i++) a[i] = b.getFloat(); return a; }
                long[] a = new long[n]; for (int i = 0; i < n; i++) a[i] = ((Number) value(b, et)).longValue(); return a;
            }
            default: throw new IllegalStateException("GGUF type " + t);
        }
    }

    // ---------------- llama.cpp character flags ----------------
    static int[] flagStart, flagValue;
    static final int NUMBER = 0x2, LETTER = 0x4, MARK = 0x10, PUNCT = 0x20, SYMBOL = 0x40, WHITESPACE = 0x100, LOWER = 0x200, UPPER = 0x400;
    static int flags(int cp) {
        int i = Arrays.binarySearch(flagStart, cp);
        return flagValue[i >= 0 ? i : -i - 2];
    }

    // ---------------- splitting, as llama.cpp's unicode_regex_split ----------------
    static final String[][] UCAT = {
        {"\\p{N}", "N"}, {"\\p{L}", "LU,LL,LX"}, {"\\p{P}", "P"}, {"\\p{M}", "M"}, {"\\p{S}", "S"},
        {"\\p{Lu}", "LU"}, {"\\p{Ll}", "LL"}, {"\\p{Lt}", "LX"}, {"\\p{Lm}", "LX"}, {"\\p{Lo}", "LX"}};
    static final Map<String, String> CPT = Map.of("N", "Ñ", "LX", "Ò", "P", "Ó", "M", "Ô", "S", "Õ", "LU", "Ö", "LL", "×");
    static final Map<String, String> RANGE = Map.of("N", "0-9", "LX", "", "LU", "A-Z", "LL", "a-z",
        "P", "!-#%-*,-/:-;?-@\\[-\\]_\\{\\}", "M", "", "S", "\\$\\+<->^`\\|\\~");

    record Rule(Pattern pattern, boolean collapsed) {}
    record Profile(String name, String type, boolean ignoreMerges, boolean byteEncode, List<Rule> rules) {}

    static Rule rule(String regex) {
        boolean collapse = false;
        for (String[] u : UCAT) if (regex.contains(u[0])) collapse = true;
        if (!collapse) return new Rule(Pattern.compile(javaSafe(regex)), false);
        StringBuilder out = new StringBuilder();
        boolean inside = false;
        for (int i = 0; i < regex.length(); i++) {
            char c = regex.charAt(i);
            if (c == '[' && (i == 0 || regex.charAt(i - 1) != '\\')) { out.append('['); inside = true; continue; }
            if (inside && c == ']' && regex.charAt(i - 1) != '\\') { out.append(']'); inside = false; continue; }
            if (c == '\\' && i + 3 < regex.length() && regex.charAt(i + 1) == 'p' && regex.charAt(i + 2) == '{') {
                int close = regex.indexOf('}', i + 3);
                if (close >= 0 && close <= i + 10) {
                    String pat = regex.substring(i, close + 1);
                    String kinds = null;
                    for (String[] u : UCAT) if (u[0].equals(pat)) kinds = u[1];
                    if (kinds != null) {
                        if (!inside) out.append('[');
                        for (String k : kinds.split(",")) out.append(CPT.get(k)).append(RANGE.get(k));
                        if (!inside) out.append(']');
                        i = close;
                        continue;
                    }
                }
            }
            out.append(c);
        }
        return new Rule(Pattern.compile(javaSafe(out.toString())), true);
    }

    /** ECMAScript treats '[' and '&&' inside a class as literals; Java does not. */
    static String javaSafe(String r) {
        StringBuilder o = new StringBuilder();
        boolean inside = false;
        for (int i = 0; i < r.length(); i++) {
            char c = r.charAt(i);
            if (c == '\\' && i + 1 < r.length()) { o.append(c).append(r.charAt(++i)); continue; }
            if (!inside && c == '[') { inside = true; o.append(c); if (i + 1 < r.length() && r.charAt(i + 1) == '^') o.append(r.charAt(++i)); if (i + 1 < r.length() && r.charAt(i + 1) == ']') { o.append("\\]"); i++; } continue; }
            if (inside && c == '[') { o.append("\\["); continue; }
            if (inside && c == '&') { o.append("\\&"); continue; }
            if (inside && c == ']') inside = false;
            o.append(c);
        }
        return o.toString();
    }

    static List<int[]> split(int[] cps, Profile p) {
        // collapsed text: one char per code point
        StringBuilder col = new StringBuilder(cps.length), wide = new StringBuilder(cps.length);
        int[] wideStart = new int[cps.length + 1];
        for (int i = 0; i < cps.length; i++) {
            int cp = cps[i];
            wideStart[i] = wide.length();
            if (cp < 128) { col.append((char) cp); wide.append((char) cp); continue; }
            int f = flags(cp);
            if ((f & WHITESPACE) != 0) { col.append('\u000B'); wide.append('\u000B'); continue; }
            wide.appendCodePoint(cp);
            int u = f & (0xFF | UPPER | LOWER);
            String k = u == NUMBER ? "N" : u == LETTER ? "LX" : u == PUNCT ? "P" : u == MARK ? "M" : u == SYMBOL ? "S"
                     : u == (LETTER | UPPER) ? "LU" : u == (LETTER | LOWER) ? "LL" : null;
            col.append(k == null ? "Ð" : CPT.get(k));
        }
        wideStart[cps.length] = wide.length();
        List<Integer> offsets = new ArrayList<>(List.of(cps.length));
        for (Rule r : p.rules()) {
            List<Integer> next = new ArrayList<>();
            CharSequence text = r.collapsed() ? col : wide;
            Matcher m = r.pattern().matcher(text);
            int start = 0;
            for (int off : offsets) {
                int from = r.collapsed() ? start : wideStart[start], to = r.collapsed() ? start + off : wideStart[start + off];
                m.region(from, to);
                int at = 0;
                while (m.find()) {
                    int ms = cpIndex(r.collapsed(), wideStart, m.start()) - start, me = cpIndex(r.collapsed(), wideStart, m.end()) - start;
                    if (ms > at) next.add(ms - at);
                    next.add(me - ms);
                    at = me;
                }
                if (at < off) next.add(off - at);
                start += off;
            }
            offsets = next;
        }
        List<int[]> words = new ArrayList<>();
        int s = 0;
        for (int off : offsets) { words.add(new int[] {s, off}); s += off; }
        return words;
    }
    static int cpIndex(boolean collapsed, int[] wideStart, int charIndex) {
        if (collapsed) return charIndex;
        int i = Arrays.binarySearch(wideStart, charIndex);
        return i >= 0 ? i : -i - 1;
    }

    // ---------------- BPE, as llm_tokenizer_bpe_session ----------------
    static final char[] BYTE = new char[256];
    static {
        boolean[] direct = new boolean[256];
        for (int b = 33; b < 127; b++) direct[b] = true;
        for (int b = 161; b < 173; b++) direct[b] = true;
        for (int b = 174; b < 256; b++) direct[b] = true;
        int n = 0;
        for (int b = 0; b < 256; b++) BYTE[b] = direct[b] ? (char) b : (char) (256 + n++);
    }

    static final Map<String, List<String>> RAW = new HashMap<>();
    static final Set<String> PROMOTED = new TreeSet<>();
    static String unescape(String s) { return s.replace("\\uFF5C", "\uFF5C").replace("\\u2581", "\u2581"); }
    final Profile profile;
    final boolean spm, addSpacePrefix;
    float[] scores;
    final Set<Integer> rstrip = new HashSet<>();
    final String[] tokens;
    final int[] types;
    final Map<String, Integer> ids = new HashMap<>();
    final Map<String, Integer> ranks = new HashMap<>();
    final List<Integer> specials = new ArrayList<>();

    Families(Map<String, Object> kv, Map<String, Profile> profiles) {
        tokens = (String[]) kv.get("ggml.tokens");
        long[] t = (long[]) kv.get("ggml.token_type");
        types = new int[tokens.length];
        for (int i = 0; i < tokens.length; i++) { types[i] = (int) t[i]; ids.putIfAbsent(tokens[i], i); }
        for (String name : List.of("<|channel|>", "<|message|>", "<|start|>", "<|constrain|>")) {
            Integer id = ids.get(name);
            if (id != null) types[id] = 4;
        }
        // llama.cpp promotes tokens with special-looking names to control tokens (llama-vocab.cpp, "auto-detect special tokens by text").
        String[][] groups = {
            {"eot_token_id", "<|eot_id|>", "<|im_end|>", "<|end|>", "<end_of_turn>", "<|endoftext|>", "<|end_of_text|>", "<EOT>", "_<EOT>", "[EOT]", "<\uFF5Cend\u2581of\u2581sentence\uFF5C>", "<end_of_utterance>"},
            {"eom_token_id", "<|eom_id|>"},
            {"fim_pre_token_id", "<|fim_prefix|>", "<fim-prefix>", "<fim_prefix>", "<\uFF5Cfim\u2581begin\uFF5C>", "<PRE>", "\u2581<PRE>", "<|code_prefix|>", "<|prefix|>", "<|plamo:fim_prefix|>"},
            {"fim_suf_token_id", "<|fim_suffix|>", "<fim-suffix>", "<fim_suffix>", "<\uFF5Cfim\u2581hole\uFF5C>", "<SUF>", "\u2581<SUF>", "<|code_suffix|>", "<|suffix|>", "<|plamo:fim_suffix|>"},
            {"fim_mid_token_id", "<|fim_middle|>", "<fim-middle>", "<fim_middle>", "<\uFF5Cfim\u2581end\uFF5C>", "<MID>", "\u2581<MID>", "<|code_middle|>", "<|middle|>", "<|plamo:fim_middle|>"},
            {"fim_pad_token_id", "<|fim_pad|>", "<fim-pad>", "<fim_pad>", "<PAD>", "[PAD]"},
            {"fim_rep_token_id", "<|fim_repo|>", "<|repo_name|>", "<fim-repo>", "<REPO>", "<reponame>"},
            {"fim_sep_token_id", "<|file_sep|>", "<|plamo:file_separator|>"},
            {null, "<|eot_id|>", "<|eot|>", "<|im_end|>", "<|end|>", "<|return|>", "<|call|>", "<|flush|>", "<|calls|>", "<end_of_turn>", "<|endoftext|>", "</s>", "<|eom_id|>", "<EOT>", "_<EOT>", "[EOT]", "[EOS]", "<|end_of_text|>", "<end_of_utterance>", "<eos>", "<turn|>", "<|tool_response>", "<\uFF5Cend\u2581of\u2581sentence\uFF5C>", "[e~[", "<|ifm|im_end|>"}};
        for (String[] g : groups) {
            if (g[0] != null && kv.containsKey("ggml." + g[0])) continue;
            for (int k = 1; k < g.length; k++) {
                Integer id = ids.get(unescape(g[k]));
                if (id != null) { if (types[id] != 3) PROMOTED.add(tokens[id]); types[id] = 3; }
            }
        }
        spm = "llama".equals(kv.get("ggml.model"));
        addSpacePrefix = spm ? !Long.valueOf(0).equals(kv.get("ggml.add_space_prefix")) : false;
        if (spm) scores = (float[]) kv.get("ggml.scores");
        // llama.cpp: "</s>" stays normal when the vocabulary also has <|tool_response>, <|plamo:eos|> or a beam marker.
        Integer slashS = ids.get("</s>");
        if (slashS != null && types[slashS] == 3 && (ids.containsKey("<rfl:parameter name=\"") || ids.containsKey("<|tool_response>") || ids.containsKey("<|plamo:eos|>"))) {
            types[slashS] = 1; PROMOTED.remove("</s>"); PROMOTED.add("(</s> kept normal)");
        }
        String[] merges = spm ? new String[0] : (String[]) kv.get("ggml.merges");
        for (int r = 0; r < merges.length; r++) {
            int sp = merges[r].indexOf(' ', 1);
            ranks.putIfAbsent(merges[r].substring(0, sp) + '\u0000' + merges[r].substring(sp + 1), r);
        }
        for (int i = 0; i < tokens.length; i++) if (types[i] == 2 || types[i] == 3 || types[i] == 4) specials.add(i);
        specials.sort((a, b) -> Integer.compare(tokens[b].getBytes(StandardCharsets.UTF_8).length, tokens[a].getBytes(StandardCharsets.UTF_8).length));
        String gname = String.valueOf(kv.get("general.name")).toLowerCase(Locale.ROOT);
        if (gname.contains("phi-3") || gname.contains("phi3")) {
            rstrip.addAll(specials);
            for (String x : List.of("</s>")) if (ids.containsKey(x)) rstrip.add(ids.get(x));
            for (String x : List.of("<unk>", "<s>", "<|endoftext|>")) if (ids.containsKey(x)) rstrip.remove(ids.get(x));
        }
        Object pre = kv.get("ggml.pre");
        if (spm) pre = "default";
        if ("gemma4".equals(kv.get("ggml.model"))) pre = "gemma4";
        profile = profiles.get(pre == null ? "" : (String) pre);
        if (profile == null) throw new IllegalStateException("unknown pre-tokenizer " + pre);
        for (String r : RAW.get(profile.name())) profile.rules().add(rule(r));
    }

    List<Integer> encode(String text, boolean parseSpecial) {
        // fragments: String = raw text, Integer = token
        List<Object> frags = new ArrayList<>(text.isEmpty() ? List.of() : List.of(text));
        for (int id : specials) {
            if (!parseSpecial && (types[id] == 2 || types[id] == 3)) continue;
            String sp = tokens[id];
            List<Object> next = new ArrayList<>();
            for (Object f : frags) {
                if (!(f instanceof String s)) { next.add(f); continue; }
                int from = 0, at;
                while ((at = s.indexOf(sp, from)) >= 0) {
                    if (at > from) next.add(s.substring(from, at));
                    next.add(id);
                    from = at + sp.length();
                    if (rstrip.contains(id)) while (from < s.length() && isSpace(s.charAt(from))) from++;
                }
                if (from < s.length()) next.add(s.substring(from));
            }
            frags = next;
        }
        if (spm) return encodeSpm(frags);
        List<Integer> out = new ArrayList<>();
        for (Object f : frags) {
            if (f instanceof Integer id) { out.add(id); continue; }
            String raw = (String) f;
            if (profile.type().equals("GEMMA4")) raw = raw.replace(" ", "\u2581");
            int[] cps = raw.codePoints().toArray();
            for (int[] w : split(cps, profile)) {
                String word = new String(cps, w[0], w[1]);
                if (profile.byteEncode()) {
                    StringBuilder e = new StringBuilder();
                    for (byte b : word.getBytes(StandardCharsets.UTF_8)) e.append(BYTE[b & 255]);
                    word = e.toString();
                }
                bpe(word, out);
            }
        }
        return out;
    }

    static boolean isSpace(char c) { return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000B' || c == '\f'; }

    // ---------------- SentencePiece, as llm_tokenizer_spm_session ----------------
    List<Integer> encodeSpm(List<Object> frags) {
        List<Integer> out = new ArrayList<>();
        boolean prepend = addSpacePrefix;
        for (Object f : frags) {
            if (f instanceof Integer id) { out.add(id); prepend = addSpacePrefix; continue; }
            String text = ((String) f).replace(" ", "\u2581");
            if (prepend) text = "\u2581" + text;
            spm(text, out);
            prepend = false;
        }
        return out;
    }

    void spm(String text, List<Integer> out) {
        int n = text.codePointCount(0, text.length());
        if (n == 0) return;
        int[] start = new int[n], len = new int[n], prev = new int[n], next = new int[n];
        for (int i = 0, at = 0; i < n; i++) {
            start[i] = at; len[i] = Character.charCount(text.codePointAt(at)); at += len[i];
            prev[i] = i - 1; next[i] = i + 1 == n ? -1 : i + 1;
        }
        // highest score first, then leftmost
        PriorityQueue<double[]> queue = new PriorityQueue<>((a, b) -> a[0] != b[0] ? Double.compare(b[0], a[0]) : Double.compare(a[1], b[1]));
        Map<String, int[]> revMerge = new HashMap<>();
        for (int i = 1; i < n; i++) spmBigram(text, start, len, i - 1, i, queue, revMerge);
        while (!queue.isEmpty()) {
            double[] g = queue.poll();
            int l = (int) g[1], r = (int) g[2];
            if (len[l] == 0 || len[r] == 0 || len[l] + len[r] != (int) g[3]) continue;
            len[l] += len[r]; len[r] = 0;
            next[l] = next[r];
            if (next[r] >= 0) prev[next[r]] = l;
            spmBigram(text, start, len, prev[l], l, queue, revMerge);
            spmBigram(text, start, len, l, next[l], queue, revMerge);
        }
        for (int i = 0; i != -1; i = next[i]) {
            Deque<Integer> todo = new ArrayDeque<>(List.of(i));
            while (!todo.isEmpty()) {
                int cur = todo.pop();
                String piece = text.substring(start[cur], start[cur] + len[cur]);
                Integer id = ids.get(piece);
                if (id != null) { out.add(id); continue; }
                int[] m = revMerge.get(piece);
                if (m == null) {
                    for (byte b : piece.getBytes(StandardCharsets.UTF_8)) {
                        Integer t = ids.get(String.format("<0x%02X>", b & 255));
                        if (t == null) t = b >= 0 ? ids.get(String.valueOf((char) b)) : null;
                        if (t == null) throw new IllegalStateException("no byte token");
                        out.add(t);
                    }
                    continue;
                }
                todo.push(m[1]);
                todo.push(m[0]);
            }
        }
    }

    void spmBigram(String text, int[] start, int[] len, int l, int r, PriorityQueue<double[]> q, Map<String, int[]> revMerge) {
        if (l == -1 || r == -1) return;
        String t = text.substring(start[l], start[l] + len[l] + len[r]);
        Integer id = ids.get(t);
        if (id == null) return;
        q.add(new double[] {scores[id], l, r, len[l] + len[r]});
        revMerge.put(t, new int[] {l, r});
    }

    void bpe(String word, List<Integer> out) {
        if (word.isEmpty()) return;
        if (profile.ignoreMerges() && ids.containsKey(word)) { out.add(ids.get(word)); return; }
        if (profile.type().equals("GEMMA4") && word.chars().allMatch(c -> c == '\n') && ids.containsKey(word)) { out.add(ids.get(word)); return; }
        int n = word.codePointCount(0, word.length());
        int[] start = new int[n], len = new int[n], prev = new int[n], next = new int[n];
        for (int i = 0, at = 0; i < n; i++) {
            start[i] = at; len[i] = Character.charCount(word.codePointAt(at)); at += len[i];
            prev[i] = i - 1; next[i] = i + 1 == n ? -1 : i + 1;
        }
        PriorityQueue<long[]> queue = new PriorityQueue<>((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
        for (int i = 1; i < n; i++) add(word, start, len, i - 1, i, queue);
        while (!queue.isEmpty()) {
            long[] g = queue.poll();
            int l = (int) g[1], r = (int) g[2];
            if (len[l] == 0 || len[r] == 0 || len[l] + len[r] != g[3]) continue;
            len[l] += len[r]; len[r] = 0;
            next[l] = next[r];
            if (next[r] >= 0) prev[next[r]] = l;
            add(word, start, len, prev[l], l, queue);
            add(word, start, len, l, next[l], queue);
        }
        for (int i = 0; i != -1; i = next[i]) {
            if (len[i] == 0) continue;
            String piece = word.substring(start[i], start[i] + len[i]);
            Integer id = ids.get(piece);
            if (id != null) { out.add(id); continue; }
            for (byte b : piece.getBytes(StandardCharsets.UTF_8)) {
                Integer one = profile.byteEncode() ? (b >= 0 ? ids.get(String.valueOf((char) b)) : null) : ids.get(String.format("<0x%02X>", b & 255));
                if (one != null) out.add(one);
            }
        }
    }

    void add(String word, int[] start, int[] len, int l, int r, PriorityQueue<long[]> q) {
        if (l == -1 || r == -1) return;
        Integer rank = ranks.get(word.substring(start[l], start[l] + len[l]) + '\u0000' + word.substring(start[r], start[r] + len[r]));
        if (rank == null) return;
        q.add(new long[] {rank, l, r, len[l] + len[r]});
    }

    // ---------------- driver ----------------
    public static void main(String[] a) throws Exception {
        Map<String, Profile> profiles = new HashMap<>();
        for (String line : Files.readAllLines(Path.of(a[0]))) {
            String[] f = line.split("\t", -1);
            List<String> raw = new ArrayList<>();
            for (int i = 4; i < f.length; i++) raw.add(new String(HexFormat.of().parseHex(f[i]), StandardCharsets.UTF_8));
            RAW.put(f[0], raw);
            profiles.put(f[0], new Profile(f[0], f[1], f[2].equals("1"), f[3].equals("1"), new ArrayList<>()));
        }
        List<String> fl = Files.readAllLines(Path.of(a[1]));
        flagStart = new int[fl.size()]; flagValue = new int[fl.size()];
        for (int i = 0; i < fl.size(); i++) { String[] x = fl.get(i).split(" "); flagStart[i] = Integer.parseInt(x[0], 16); flagValue[i] = Integer.parseInt(x[1], 16); }
        Map<String, Object> kv = gguf(Path.of(a[2]));
        String model = (String) kv.get("ggml.model");
        String name = Path.of(a[2]).getFileName().toString();
        if (!"gpt2".equals(model) && !"llama".equals(model) && !"gemma4".equals(model)) { System.out.println(name + ": model " + model + " is not supported here, skipped"); return; }
        Families f = new Families(kv, profiles);
        boolean parse = a.length > 5 && a[5].equals("1");
        List<String> in = Files.readAllLines(Path.of(a[3])), want = Files.readAllLines(Path.of(a[4]));
        int bad = 0, shown = 0; long idsOut = 0;
        long t0 = System.nanoTime();
        for (int i = 0; i < in.size(); i++) {
            String text = new String(HexFormat.of().parseHex(in.get(i)), StandardCharsets.UTF_8);
            List<Integer> got = f.encode(text, parse);
            idsOut += got.size();
            String g = got.stream().map(String::valueOf).reduce((x, y) -> x + " " + y).orElse("");
            if (!g.equals(want.get(i).trim())) {
                bad++;
                if (shown++ < 3) System.out.println("  differs #" + i + " " + escape(text) + "\n    llama.cpp " + clip(want.get(i).trim()) + "\n    prototype " + clip(g));
            }
        }
        if (!PROMOTED.isEmpty()) System.out.println("  promoted to control: " + PROMOTED);
        System.out.printf("%-34s pre=%-14s rules=%-14s texts=%6d ids=%9d differ=%d (%d ms)%n", name, kv.get("ggml.pre"), f.profile.type(), in.size(), idsOut, bad, (System.nanoTime() - t0) / 1_000_000);
    }
    static String clip(String s) { return s.length() > 160 ? s.substring(0, 160) + "…" : s; }
    static String escape(String s) {
        StringBuilder o = new StringBuilder("\"");
        s.codePoints().limit(80).forEach(c -> { if (c < 32 || c == 127 || (c >= 0x80 && c < 0xA0)) o.append(String.format("\\x%02x", c)); else o.appendCodePoint(c); });
        return o.append(s.codePointCount(0, s.length()) > 80 ? "…\"" : "\"").toString();
    }
}
