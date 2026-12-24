import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.dynamisengine.burrtoken.*;

/** Replays NNJava's frozen record of its replaced encoder through a BurrToken 2.1.0 custom definition. */
public class NnjavaFrozenReplay {
    static String b64(String s) { return new String(Base64.getDecoder().decode(s), StandardCharsets.UTF_8); }

    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]);
        var vocabLines = Files.readAllLines(dir.resolve("vocab.txt"));
        String[] vocab = new String[vocabLines.size()];
        int[] types = new int[vocab.length];
        var controls = new TreeSet<String>();
        for (int i = 0; i < vocab.length; i++) {
            String[] f = vocabLines.get(i).split("\t");
            types[i] = Integer.parseInt(f[0]);
            vocab[i] = b64(f[1]);
            if (types[i] == 3) controls.add(vocab[i]);
        }
        String[] merges = Files.readAllLines(dir.resolve("merges.txt")).stream().map(NnjavaFrozenReplay::b64).toArray(String[]::new);
        var definition = TokenizerDefinition.customBpe(Splitting.family("smollm"), null, vocab, types, merges, -1, -1);
        Tokenizer t = Tokenizer.prepare(definition);
        System.out.println(t.definitionId() + " controls=" + controls.size() + " path=" + t.encoderPath());
        var plain = new EncodeOptions(false, false);
        var special = new EncodeOptions(false, true);
        long ids = 0; int records = 0, refused = 0, mismatches = 0, subsetChecks = 0;
        String one = "<|im_start|>";
        for (String line : Files.readAllLines(dir.resolve("frozen.txt"))) {
            String[] f = line.split("\t", -1);
            char[] units = new char[f[1].length() / 4];
            for (int i = 0; i < units.length; i++) {
                int lo = Integer.parseInt(f[1].substring(4 * i, 4 * i + 2), 16), hi = Integer.parseInt(f[1].substring(4 * i + 2, 4 * i + 4), 16);
                units[i] = (char) (lo | hi << 8);
            }
            String text = new String(units);
            int[] wantPlain = parse(f[2]), wantSpecial = parse(f[3]);
            records++;
            if (wantPlain == null) refused++; else ids += wantPlain.length + wantSpecial.length;
            mismatches += differs(wantPlain, outcome(() -> t.encode(text, plain)));
            mismatches += differs(wantSpecial, outcome(() -> t.encode(text, special, controls)));
            mismatches += differs(wantSpecial, outcome(() -> t.encode(text, special)));
            mismatches += differs(wantPlain, outcome(() -> t.encode(text, special, Set.of())));
            // A one-control subset agrees with encoding each stretch between that control's spellings separately.
            if (wantPlain != null) {
                subsetChecks++;
                var expected = new ArrayList<Integer>();
                int from = 0, at, controlId = Arrays.asList(vocab).indexOf(one);
                while ((at = text.indexOf(one, from)) >= 0) {
                    for (int id : t.encode(text.substring(from, at), plain)) expected.add(id);
                    expected.add(controlId);
                    from = at + one.length();
                }
                for (int id : t.encode(text.substring(from), plain)) expected.add(id);
                mismatches += differs(expected.stream().mapToInt(Integer::intValue).toArray(), t.encode(text, special, Set.of(one)));
            }
        }
        System.out.println("records=" + records + " refused=" + refused + " frozenIDs=" + ids + " subsetChecks=" + subsetChecks + " mismatches=" + mismatches);
        if (mismatches != 0 || records != 4132 || refused != 360) throw new AssertionError("frozen replay failed");
    }

    interface Call { int[] run(); }
    static int[] outcome(Call c) { try { return c.run(); } catch (IllegalArgumentException refused) { return null; } }
    static int differs(int[] a, int[] b) { return Arrays.equals(a, b) ? 0 : 1; }
    static int[] parse(String s) {
        if (s.equals("-")) return null;
        if (s.isEmpty()) return new int[0];
        return Arrays.stream(s.split(",")).mapToInt(Integer::parseInt).toArray();
    }
}
