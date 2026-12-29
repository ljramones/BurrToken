import org.dynamisengine.burrtoken.*;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * Experimental BERT model inputs (2.2.0). Supply a trusted all-MiniLM-L6-v2 tokenizer.json and, after reviewing it,
 * its definition ID. Without an ID the example prints the identity to review and stops.
 */
public class ModelInputsExample {
    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 2)
            throw new IllegalArgumentException("Supply a local tokenizer.json and its reviewed definition ID");
        var file = Path.of(args[0]);
        if (args.length == 1) {
            System.out.println("Review this definition ID, then pass it: " + Tokenizer.loadExperimental(file).definitionId());
            return;
        }
        var tokenizer = Tokenizer.loadExperimental(file, args[1]);
        var inputs = tokenizer.modelInputs();
        var options = ModelInputOptions.truncating(16).withParseSpecial(true);

        ModelInput one = inputs.single("A man is eating food.", options);
        System.out.println("single " + Arrays.toString(one.inputIds()) + " length " + one.length());
        ModelInput two = inputs.pair("A man is eating food.", "Someone eats.", options);
        System.out.println("pair types " + Arrays.toString(two.tokenTypeIds()));

        ModelInputBatch batch = inputs.pairs(List.of("q1", "q2"), List.of("d1", "d2"), options);
        System.out.println("batch " + batch.rows() + " x " + batch.width() + ", lengths " + Arrays.toString(batch.lengths()));

        try {
            inputs.singles(List.of("fits", "this sentence is too long for eight positions"), ModelInputOptions.refusing(8));
        } catch (ModelInputBatch.Failure failure) {
            System.out.println("refused row " + failure.row() + ": " + failure.code());
        }
    }
}
