import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.dynamisengine.nn.tokenizers.*;
public class NnCompare {
    public static void main(String[] a) throws Exception {
        var t = TokenizerAssets.huggingFace(Path.of(a[0]), TokenizerAssets.Options.noSpecialTokens());
        List<String> in = Files.readAllLines(Path.of(a[1])), want = Files.readAllLines(Path.of(a[2]));
        int same = 0, differ = 0, refused = 0, shown = 0; Map<String, Integer> reasons = new TreeMap<>();
        for (int i = 0; i < in.size(); i++) {
            String text = new String(HexFormat.of().parseHex(in.get(i)), StandardCharsets.UTF_8);
            try {
                int[] ids = t.encode(text, EncodeOptions.plain());
                StringBuilder g = new StringBuilder();
                for (int id : ids) { if (g.length() > 0) g.append(' '); g.append(id); }
                if (g.toString().equals(want.get(i).trim())) same++;
                else { differ++; if (shown++ < 3) System.out.println("  differs #" + i + " " + Families.escape(text) + "\n    llama.cpp " + Families.clip(want.get(i).trim()) + "\n    NNJava    " + Families.clip(g.toString())); }
            } catch (RuntimeException e) { refused++; reasons.merge(e.getMessage(), 1, Integer::sum); }
        }
        System.out.println("NNJava vs llama.cpp on SmolLM2: same " + same + ", different " + differ + ", refused " + refused + " " + reasons);
    }
}
