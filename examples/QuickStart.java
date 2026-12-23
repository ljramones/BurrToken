import org.dynamisengine.burrtoken.*;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import static java.nio.charset.StandardCharsets.UTF_8;

public class QuickStart {
    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 2)
            throw new IllegalArgumentException("Supply a local tokenizer path and optional expected definition ID");
        var file = Path.of(args[0]);
        var t = args.length == 2 ? Tokenizer.load(file, args[1]) : Tokenizer.load(file);
        var literal = new EncodeOptions(false, false);
        String text = "The boat arrived at noon.";
        byte[] bytes = text.getBytes(UTF_8);
        int[] ids = t.encodeUtf8(bytes, 0, bytes.length, literal);
        if (ids.length != t.count(text, literal)) throw new AssertionError("Count mismatch");
        System.out.println("Definition " + t.definitionId());
        System.out.println("UTF-8 path " + t.utf8Path(literal) + ", tokens " + ids.length);

        try (var edits = new TokenSession(t, literal)) {
            edits.append(text);
            edits.append(" It departed at two.");
            System.out.println("Edited tokens " + edits.count());
        }

        var budget = new Prompt.Budget(256, 64);
        var group = new EvidencePlanner.Group("A", 5, true, List.of());
        var source = new ContextAssembler.Source("example-v1", text);
        var result = ContextAssembler.assemble(t, budget, "Cite the evidence.",
                "When did the boat arrive?", List.of(source.whole(group)), false, EvidencePlanner.Strategy.EXACT);
        System.out.println("Citations " + result.citations().size()
                + ", tokens left " + result.plan().report().remaining());

        // For a custom wrapper, always render the full prompt for the supplied IDs.
        var detail = new EvidencePlanner.Group("B", 2, false, List.of("A"));
        var info = EvidencePlanner.selectWithDiagnostics(t, budget, List.of(group, detail),
                selected -> new Prompt(Optional.empty(), false, List.of(
                        Prompt.Part.text("task", "Report the schedule.\n"),
                        Prompt.Part.text("source", text),
                        Prompt.Part.text("detail", selected.contains("B") ? " It departed at two." : ""))),
                EvidencePlanner.Strategy.BOUNDED);
        System.out.println("Selected " + info.plan().selected() + ", remaining " + info.remainingTokens()
                + ", truncated " + info.truncated());
    }
}
