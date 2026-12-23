package org.dynamisengine.burrtoken;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dynamisengine.burrtoken.ModelComparison.*;
import static org.dynamisengine.burrtoken.ModelComparison.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class ModelComparisonTest {
    private static final Tokenizer A = Tokenizer.prepare(ProfileTest.definition("gpt-2", Map.of(), false));
    private static final Tokenizer B = Tokenizer.prepare(ProfileTest.definition("smollm", Map.of(), false));
    private static final Tokenizer LIMITED = Tokenizer.prepare(ProfileTest.definition("smollm", Map.of(), true));
    private static final ModelCatalog CATALOG = new ModelCatalog(List.of(binding("A", A), binding("B", B),
            binding("C", A), binding("D", LIMITED)));

    private static ModelCatalog.Binding binding(String name, Tokenizer t) {
        return new ModelCatalog.Binding(new ModelCatalog.Model(name, "r1"), t.definitionId(), "fixture",
                List.of(name + "-alias"));
    }

    private static Target target(String name, Tokenizer t, int available, boolean bos) {
        return new Target(new ModelCatalog.Model(name, "r1"), t, new Prompt.Budget(10 + available, 10), bos);
    }

    @Test void comparesSameEvidenceAtExactFitAndOverflow() {
        var inputs = List.of(target("B", B, 2, false), target("A", A, 2, false), target("C", A, 3, true));
        var report = compare(CATALOG, "123", inputs);
        assertEquals(List.of(OVER_BUDGET, FITS, FITS), report.rows().stream().map(Row::status).toList());
        assertEquals(List.of(-1, 0, 0), report.rows().stream().map(r -> r.remaining().orElseThrow()).toList());
        assertEquals(List.of(report.rows().get(1)), report.fewestTokensThatFit());
        assertThrows(UnsupportedOperationException.class, () -> report.rows().clear());
    }

    @Test void keepsTiesAndExcludesCheaperOverBudgetRows() {
        var targets = List.of(target("A", A, 1, false), target("B", B, 3, false), target("C", A, 3, true));
        var report = compare(CATALOG, "123", targets);
        assertEquals(report.rows().subList(1, 3), report.fewestTokensThatFit());
        assertTrue(compare(CATALOG, "123", targets.subList(0, 1)).fewestTokensThatFit().isEmpty());
        assertEquals(0, compare(CATALOG, "", targets).rows().getFirst().tokens().orElseThrow());
    }

    @Test void isolatesUnavailableCountsAndResolvesAliases() {
        var targets = List.of(target("unknown", A, 20, false), target("A", B, 20, false),
                target("D", LIMITED, 20, false), target("B-alias", B, 20, false));
        var report = compare(CATALOG, "a\u0004b", targets);
        assertEquals(List.of(UNPINNED, PIN_MISMATCH, UNREPRESENTABLE_INPUT, FITS),
                report.rows().stream().map(Row::status).toList());
        for (var row : report.rows().subList(0, 3)) {
            assertTrue(row.tokens().isEmpty());
            assertTrue(row.remaining().isEmpty());
        }
        assertEquals("B", report.fewestTokensThatFit().getFirst().model().name());
        assertThrows(IllegalArgumentException.class, () -> compare(CATALOG, "x",
                List.of(target("A", A, 2, false), target("A-alias", A, 3, true))));
        assertThrows(IllegalArgumentException.class, () -> compare(CATALOG, "x", List.of()));
    }

    @Test void missingBosIsNeverSilentlyDropped() {
        var def = ProfileTest.definition("gpt-2", Map.of(), false);
        var t = Tokenizer.prepare(new TokenizerDefinition("gpt2", "gpt-2", Map.of(), def.vocabulary(),
                def.tokenTypes(), def.merges(), -1, def.eos()));
        var catalog = new ModelCatalog(List.of(binding("plain", t)));
        var row = compare(catalog, "text", List.of(target("plain", t, 20, true))).rows().getFirst();
        assertEquals(MISSING_BOS, row.status());
        assertTrue(row.tokens().isEmpty());
    }

    @Test void slicesMatchRawIdsAndRejectMalformedInputEvenWithoutPins() {
        var text = "A🌊東京é<|endoftext|>";
        byte[] bytes = ("!" + text + "?").getBytes(UTF_8);
        var targets = List.of(target("A", A, 60, true), target("B", B, 60, false));
        var report = compareUtf8(CATALOG, bytes, 1, bytes.length - 2, targets);
        assertEquals(compare(CATALOG, text, targets), report);
        assertFalse(report.toString().contains(text));
        for (int i = 0; i < targets.size(); i++) {
            var t = targets.get(i);
            assertEquals(t.tokenizer().encode(text, new EncodeOptions(t.addBos(), false)).length,
                    report.rows().get(i).tokens().orElseThrow());
        }
        for (var catalog : List.of(CATALOG, new ModelCatalog(List.of()))) {
            assertThrows(IllegalArgumentException.class, () -> compare(catalog, "\ud800", targets));
            assertThrows(IllegalArgumentException.class, () -> compareUtf8(catalog, bytes, 3, 1, targets));
            assertThrows(IndexOutOfBoundsException.class, () -> compareUtf8(catalog, bytes, -1, 1, targets));
        }
    }
}
