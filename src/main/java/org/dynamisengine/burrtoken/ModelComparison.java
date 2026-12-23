package org.dynamisengine.burrtoken;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.function.ToIntFunction;

/**
 * Compare one unchanged raw input against local tokenizer pins and caller-supplied budgets.
 * No template, truncation, evidence selection or model inference. Literal control parsing
 * and missing-byte skipping are disabled. Results retain neither input nor tokenizers.
 */
public final class ModelComparison {
    private ModelComparison() {}

    public record Target(ModelCatalog.Model model, Tokenizer tokenizer, Prompt.Budget budget, boolean addBos) {
        public Target {
            Objects.requireNonNull(model);
            Objects.requireNonNull(tokenizer);
            Objects.requireNonNull(budget);
        }
    }

    public enum Status { FITS, OVER_BUDGET, UNPINNED, PIN_MISMATCH, MISSING_BOS, UNREPRESENTABLE_INPUT }

    /** The definition ID identifies the supplied tokenizer, even for a rejected row. */
    public record Row(ModelCatalog.Model model, String definitionId, Prompt.Budget budget,
                      boolean addBos, Status status, OptionalInt tokens) {
        /** Negative values give the shortfall after reserving generation capacity. */
        public OptionalInt remaining() {
            return tokens.isPresent() ? OptionalInt.of(budget.available() - tokens.getAsInt()) : OptionalInt.empty();
        }
    }

    public record Report(List<Row> rows) {
        public Report { rows = List.copyOf(rows); }

        /** All minimum-count fits, preserving input order and ties. */
        public List<Row> fewestTokensThatFit() {
            var fits = rows.stream().filter(r -> r.status() == Status.FITS).toList();
            int min = fits.stream().mapToInt(r -> r.tokens().orElseThrow()).min().orElse(-1);
            return fits.stream().filter(r -> r.tokens().orElseThrow() == min).toList();
        }
    }

    public static Report compare(ModelCatalog catalog, String text, List<Target> targets) {
        Objects.requireNonNull(text);
        var report = measure(catalog, targets, t -> t.tokenizer().count(text, new EncodeOptions(t.addBos(), false)));
        if (noCounts(report) && !java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(text))
            throw new IllegalArgumentException("Malformed UTF-16");
        return report;
    }

    public static Report compareUtf8(ModelCatalog catalog, byte[] input, int offset, int length, List<Target> targets) {
        Objects.checkFromIndexSize(offset, length, input.length);
        var report = measure(catalog, targets, t -> t.tokenizer().countUtf8(input, offset, length,
                new EncodeOptions(t.addBos(), false)));
        // Even if every target was refused before encoding, reject malformed input.
        if (noCounts(report)) Tokenizer.strictText(input, offset, length);
        return report;
    }

    private static boolean noCounts(Report report) {
        return report.rows().stream().noneMatch(r -> r.tokens().isPresent());
    }

    private record Key(String definitionId, boolean addBos) {}

    private static Report measure(ModelCatalog catalog, List<Target> targets, ToIntFunction<Target> count) {
        if (targets.isEmpty()) throw new IllegalArgumentException("No comparison targets");
        var seen = new HashSet<ModelCatalog.Model>();
        var counts = new HashMap<Key, Integer>();
        var rows = new ArrayList<Row>();
        for (var target : targets) {
            var binding = catalog.binding(target.model());
            var model = binding.map(ModelCatalog.Binding::model).orElse(target.model());
            if (!seen.add(model)) throw new IllegalArgumentException("Duplicate model revision");
            String id = target.tokenizer().definitionId();
            var tokens = OptionalInt.empty();
            Status status;
            if (binding.isEmpty()) status = Status.UNPINNED;
            else if (!binding.get().definitionId().equals(id)) status = Status.PIN_MISMATCH;
            else if (target.addBos() && target.tokenizer().bosTokenId() < 0) status = Status.MISSING_BOS;
            else {
                try {
                    int total = counts.computeIfAbsent(new Key(id, target.addBos()), k -> count.applyAsInt(target));
                    tokens = OptionalInt.of(total);
                    status = total <= target.budget().available() ? Status.FITS : Status.OVER_BUDGET;
                } catch (InvalidArgument failure) {
                    if (failure.code() != TokenizerFailure.Code.UNREPRESENTABLE_INPUT) throw failure;
                    status = Status.UNREPRESENTABLE_INPUT;
                }
            }
            rows.add(new Row(model, id, target.budget(), target.addBos(), status, tokens));
        }
        return new Report(rows);
    }
}
