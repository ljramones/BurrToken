package org.dynamisengine.burrtoken;

import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Development check for 1.0.0: Llama 3.1 identity and IDs unchanged; general families against llama.cpp. */
public final class ProfileCheck {
    public static void main(String[] a) throws Exception {
        List<String> texts = new ArrayList<>();
        if (a[0].equals("llama") || a[0].equals("gguf")) for (String line : Files.readAllLines(Path.of(a[2]))) texts.add(new String(HexFormat.of().parseHex(line), StandardCharsets.UTF_8));
        if (a[0].equals("llama")) llama(Path.of(a[1]), texts);
        else if (a[0].equals("decode")) decode(Path.of(a[1]), a[2], a[3], a[4]);
        else if (a[0].equals("attrs")) attrs(Path.of(a[1]), a[2]);
        else if (a[0].equals("speed")) speed(Path.of(a[1]), Path.of(a[2]));
        else if (a[0].equals("fuzz")) fuzz(Path.of(a[1]), Integer.parseInt(a[2]), Long.parseLong(a[3]), a.length > 4 && a[4].equals("long"));
        else general(Path.of(a[1]), texts, a[3], a[4]);
    }

    static void llama(Path bin, List<String> texts) throws Exception {
        String[] tokens, merges; int[] types; int bos, eos;
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(bin)))) {
            bos = in.readInt(); eos = in.readInt();
            tokens = new String[in.readInt()]; types = new int[tokens.length];
            for (int i = 0; i < tokens.length; i++) { tokens[i] = text(in); types[i] = in.readInt(); }
            merges = new String[in.readInt()];
            for (int i = 0; i < merges.length; i++) merges[i] = text(in);
        }
        var tokenizer = Tokenizer.prepare(new TokenizerDefinition("gpt2", "llama-bpe", Map.of(), tokens, types, merges, bos, eos));
        System.out.println("llama 3.1 identity " + tokenizer.definitionId() + " path " + tokenizer.encoderPath());
        var general = new GeneralEncoder(Profile.LLAMA3, tokens, types, merges, eos);
        long ids = 0, t0 = System.nanoTime(); int differ = 0, reference = 0, utf8 = 0;
        var encoder = tokenizer.newEncoder();
        for (int parse = 0; parse < 2; parse++) {
            var options = new EncodeOptions(parse == 1, parse == 1);
            for (String text : texts) {
                int[] want = tokenizer.encode(text, options);
                ids += want.length;
                if (!Arrays.equals(want, general.encode(text, bos, options))) differ++;
                if (!Arrays.equals(want, tokenizer.encodeReference(text, options))) reference++;
                byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
                if (!Arrays.equals(want, tokenizer.encodeUtf8(bytes, 0, bytes.length, options))
                        || !Arrays.equals(want, encoder.encodeUtf8(bytes, 0, bytes.length, options))) utf8++;
            }
        }
        System.out.printf("llama 3.1 texts=%d ids=%d general-path differs=%d reference differs=%d utf8 differs=%d (%d ms)%n", texts.size() * 2, ids, differ, reference, utf8, (System.nanoTime() - t0) / 1_000_000);
    }

    static void decode(Path file, String idFile, String dec0, String dec1) throws Exception {
        var tokenizer = open(file);
        List<String> lines = Files.readAllLines(Path.of(idFile));
        int differ = 0, stream = 0, shown = 0;
        for (int special = 0; special < 2; special++) {
            List<String> want = Files.readAllLines(Path.of(special == 0 ? dec0 : dec1));
            for (int i = 0; i < lines.size(); i++) {
                int[] ids = lines.get(i).isBlank() ? new int[0] : Arrays.stream(lines.get(i).trim().split(" ")).mapToInt(Integer::parseInt).toArray();
                String expected = new String(HexFormat.of().parseHex(want.get(i)), StandardCharsets.UTF_8);
                String got = tokenizer.decode(ids, special == 1);
                if (!got.equals(expected)) { differ++; if (shown++ < 3) System.out.println("  decode differs #" + i + " special=" + special + "\n    want " + want.get(i) + "\n    got  " + HexFormat.of().formatHex(got.getBytes(StandardCharsets.UTF_8))); }
                var d = tokenizer.newDecoder(special == 1);
                var b = new StringBuilder();
                for (int id : ids) b.append(d.accept(new int[] {id}));
                b.append(d.finish());
                if (!b.toString().equals(got)) stream++;
            }
        }
        System.out.printf("  decodes=%d differ=%d stream-differs=%d%n", lines.size() * 2, differ, stream);
    }

    /** Token classes and ends of generation against llama.cpp's attributes (attr.cpp). */
    static void attrs(Path file, String attrFile) throws Exception {
        var kv = gguf(file);
        String[] tokens = (String[]) kv.get("ggml.tokens"), merges = (String[]) kv.get("ggml.merges");
        long[] t = (long[]) kv.get("ggml.token_type");
        int[] types = new int[t.length];
        for (int i = 0; i < t.length; i++) types[i] = (int) t[i];
        var tokenizer = open(file);
        int[] burr = "llama-bpe".equals(kv.get("ggml.pre")) ? types
                : new GeneralEncoder(Profile.GENERAL.get((String) kv.get("ggml.pre")), tokens, types, merges, tokenizer.eosTokenId()).types;
        var want = new HashMap<Integer, String>();
        for (String line : Files.readAllLines(Path.of(attrFile))) {
            String[] f = line.split(" ");
            int attr = Integer.parseInt(f[1]);
            String kind = (attr & 0x180) != 0 ? "STRIP" + attr : (attr & 8) != 0 ? "CONTROL" : (attr & 16) != 0 ? "USER_DEFINED"
                    : (attr & 1) != 0 ? "UNKNOWN" : (attr & 2) != 0 ? "UNUSED" : "NORMAL";
            want.put(Integer.parseInt(f[0]), kind + (f[2].equals("1") ? " eog" : ""));
        }
        String[] names = {"?", "NORMAL", "UNKNOWN", "CONTROL", "USER_DEFINED", "UNUSED"};
        int differ = 0;
        for (int i = 0; i < tokens.length; i++) {
            String got = names[burr[i]] + (tokenizer.isEndOfGeneration(i) ? " eog" : "");
            String expected = want.getOrDefault(i, "NORMAL");
            if (!got.equals(expected) && differ++ < 5) System.out.println("  token " + i + " " + tokens[i] + ": llama.cpp " + expected + ", Burr " + got);
        }
        System.out.printf("  tokens=%d special-or-eog=%d differ=%d%n", tokens.length, want.size(), differ);
    }

    /** Random text from awkward pieces: the packed path against the reference, which matches llama.cpp. */
    static void fuzz(Path file, int count, long seed, boolean long_) throws Exception {
        var tokenizer = open(file);
        String[] pool = {" ", " ", " ", "  ", "\t", "\n", "\r", "\r\n", "\u000B", "\u000C", "\u00A0", "\u2003", "\u3000", "\u0085",
                "a", "the", "The", "x", "Z", "hello", "World", "0", "1", "7", "12", "123", "2026", "\u00B2", "\u00BD", "\u0663", "\u2167",
                "'", "'s", "'S", "'re", "'ll", "'ve", "'d", "'m", "'t", "''", "!", ".", ",", "?", "-", "--", "(", ")", "\"", "/", "_", "$", "+",
                "\u0301", "e\u0301", "\u00E9", "\u00DF", "\u03A3", "\u03C3", "\u4E2D", "\u6587", "\u3042", "\u0645", "\u05D0", "\u0915\u094D",
                "\uD83D\uDE00", "\uD835\uDC00", "\u200D", "\u00AD", "\uFEFF", "\u0000", "\u0004", "\u0013", "\u001F", "\u007F", "\u0080",
                "<|endoftext|>", "<|im_start|>", "<|im_end|>", "<", "|", ">"};
        if (long_) pool = new String[] {" ", " ", " ", " ", "  ", "   ", "\t", "\n", "\n\n", "\r\n", "\r", "\u000B", "\u000C", "a", "the",
                "The", "x", "Z", "hello", "World", "tokens", "0", "1", "7", "12", "123", "2026", "'", "'s", "'S", "'re", "'ll", "'ve",
                "'d", "'m", "'t", "''", "'r", "'l", "'v", "!", ".", ",", "?", "-", "--", "(", ")", "\"", "/", "_", "$", "+", "\u0000",
                "\u001F", "\u007F", "<|endoftext|>", "\u00E9", "\u4E2D"};
        var random = new Random(seed);
        int differ = 0, remembered = 0, refused = 0, shown = 0;
        var encoder = tokenizer.newEncoder();
        for (int i = 0; i < count; i++) {
            var text = new StringBuilder();
            for (int k = random.nextInt(long_ ? 400 : 24); k > 0; k--) text.append(pool[random.nextInt(pool.length)]);
            String t = text.toString();
            for (int parse = 0; parse < 2; parse++) {
                var options = new EncodeOptions(parse == 1, parse == 1, true);
                int[] want = tokenizer.encodeReference(t, options), got = tokenizer.encode(t, options);
                if (!Arrays.equals(want, got)) {
                    differ++;
                    if (shown++ < 5) System.out.println("  differs " + t.codePoints().mapToObj(c -> String.format("%04X", c)).toList() + "\n    reference " + Arrays.toString(want) + "\n    packed    " + Arrays.toString(got));
                }
                if (!Arrays.equals(want, encoder.encode(t, options))) remembered++;
                try { tokenizer.encode(t, new EncodeOptions(false, parse == 1)); } catch (RuntimeException e) { refused++; }
            }
        }
        System.out.printf("  fuzz %s path=%s texts=%d differ=%d remembering-encoder-differs=%d refused-by-default=%d%n", file.getFileName(), tokenizer.encoderPath(), count * 2, differ, remembered, refused);
    }

    /** Indicative speed on length-prefixed documents: medians of seven rounds after three to warm up. Not a benchmark. */
    static void speed(Path file, Path docs) throws Exception {
        var tokenizer = open(file);
        var texts = new ArrayList<String>();
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(docs)))) {
            while (in.available() > 0) texts.add(new String(in.readNBytes(in.readInt()), StandardCharsets.UTF_8));
        }
        long bytes = texts.stream().mapToLong(t -> t.getBytes(StandardCharsets.UTF_8).length).sum();
        var options = new EncodeOptions(false, false, true);
        var encoder = tokenizer.newEncoder();
        String[] names = {"reference", "per-call", "remembering"};
        var line = new StringBuilder(String.format("  %s path=%s docs=%d MB=%.1f", file.getFileName(), tokenizer.encoderPath(), texts.size(), bytes / 1e6));
        for (int mode = 0; mode < 3; mode++) {
            long[] times = new long[7];
            long ids = 0;
            for (int round = -3; round < 7; round++) {
                long t0 = System.nanoTime();
                ids = 0;
                for (String t : texts) ids += (mode == 0 ? tokenizer.encodeReference(t, options) : mode == 1 ? tokenizer.encode(t, options) : encoder.encode(t, options)).length;
                if (round >= 0) times[round] = System.nanoTime() - t0;
            }
            Arrays.sort(times);
            line.append(String.format(" | %s %.1f MB/s %.2fM IDs/s", names[mode], bytes / (times[3] / 1e3), ids / (times[3] / 1e3)));
        }
        System.out.println(line);
    }

    static Tokenizer open(Path file) throws Exception {
        var kv = gguf(file);
        String[] tokens = (String[]) kv.get("ggml.tokens"), merges = (String[]) kv.get("ggml.merges");
        long[] t = (long[]) kv.get("ggml.token_type");
        int[] types = new int[t.length];
        for (int i = 0; i < t.length; i++) types[i] = (int) t[i];
        var flags = new TreeMap<String, Boolean>();
        for (String key : List.of("add_bos_token", "add_eos_token", "clean_spaces")) {
            if (kv.get("ggml." + key) instanceof Long v) flags.put(key, v != 0);
        }
        int bos = ((Long) kv.get("ggml.bos_token_id")).intValue(), eos = ((Long) kv.get("ggml.eos_token_id")).intValue();
        return Tokenizer.prepare(new TokenizerDefinition("gpt2", (String) kv.get("ggml.pre"), flags, tokens, types, merges, bos, eos));
    }

    static void general(Path file, List<String> texts, String oracle0, String oracle1) throws Exception {
        var kv = gguf(file);
        String[] tokens = (String[]) kv.get("ggml.tokens"), merges = (String[]) kv.get("ggml.merges");
        long[] t = (long[]) kv.get("ggml.token_type");
        int[] types = new int[t.length];
        for (int i = 0; i < t.length; i++) types[i] = (int) t[i];
        var flags = new TreeMap<String, Boolean>();
        for (String key : List.of("add_bos_token", "add_eos_token", "clean_spaces")) {
            if (kv.get("ggml." + key) instanceof Long v) flags.put(key, v != 0);
        }
        int bos = ((Long) kv.get("ggml.bos_token_id")).intValue(), eos = ((Long) kv.get("ggml.eos_token_id")).intValue();
        var tokenizer = Tokenizer.prepare(new TokenizerDefinition("gpt2", (String) kv.get("ggml.pre"), flags, tokens, types, merges, bos, eos));
        System.out.println(file.getFileName() + " pre=" + kv.get("ggml.pre") + " flags=" + flags + " identity " + tokenizer.definitionId() + " path " + tokenizer.encoderPath());
        long ids = 0, t0 = System.nanoTime(); int differ = 0, refused = 0, shown = 0, remembered = 0, reference = 0, utf8 = 0, utf8Refused = 0;
        var encoder = tokenizer.newEncoder();
        for (int parse = 0; parse < 2; parse++) {
            List<String> want = Files.readAllLines(Path.of(parse == 0 ? oracle0 : oracle1));
            for (int i = 0; i < texts.size(); i++) {
                String text = texts.get(i);
                int[] got = tokenizer.encode(text, new EncodeOptions(false, parse == 1, true));
                ids += got.length;
                String g = Arrays.stream(got).mapToObj(String::valueOf).reduce((x, y) -> x + " " + y).orElse("");
                if (!Arrays.equals(got, encoder.encode(text, new EncodeOptions(false, parse == 1, true)))) remembered++;
                if (!Arrays.equals(got, tokenizer.encodeReference(text, new EncodeOptions(false, parse == 1, true)))) reference++;
                byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
                var skip = new EncodeOptions(false, parse == 1, true);
                if (!Arrays.equals(got, tokenizer.encodeUtf8(bytes, 0, bytes.length, skip))
                        || !Arrays.equals(got, encoder.encodeUtf8(bytes, 0, bytes.length, skip))) utf8++;
                try { tokenizer.encodeUtf8(bytes, 0, bytes.length, new EncodeOptions(false, parse == 1)); } catch (RuntimeException e) {
                    if (e instanceof TokenizerFailure f && f.code() == TokenizerFailure.Code.UNREPRESENTABLE_INPUT) utf8Refused++; else throw e;
                }
                if (!g.equals(want.get(i).trim())) { differ++; if (shown++ < 3) System.out.println("  differs #" + i + " parse=" + parse + "\n    want " + want.get(i).trim() + "\n    got  " + g); }
                try { tokenizer.encode(text, new EncodeOptions(false, parse == 1)); } catch (RuntimeException e) {
                    if (e instanceof TokenizerFailure f && f.code() == TokenizerFailure.Code.UNREPRESENTABLE_INPUT) refused++; else throw e;
                }
            }
        }
        System.out.printf("  texts=%d ids=%d differ=%d remembering-encoder-differs=%d reference-differs=%d refused-by-default=%d utf8-differs=%d utf8-refused-by-default=%d (%d ms)%n", texts.size() * 2, ids, differ, remembered, reference, refused, utf8, utf8Refused, (System.nanoTime() - t0) / 1_000_000);
    }

    static String text(DataInputStream in) throws IOException { return new String(in.readNBytes(in.readInt()), StandardCharsets.UTF_8); }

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

}
