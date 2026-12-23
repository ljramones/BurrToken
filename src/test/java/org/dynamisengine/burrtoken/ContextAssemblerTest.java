package org.dynamisengine.burrtoken;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.dynamisengine.burrtoken.ContextAssembler.*;
import static org.dynamisengine.burrtoken.EvidencePlanner.*;
import static org.dynamisengine.burrtoken.EvidencePlanner.Strategy.*;
import static org.junit.jupiter.api.Assertions.*;

class ContextAssemblerTest {
    private static final Tokenizer T = Tokenizer.prepare(ProfileTest.definition("gpt-2", Map.of(), false));
    private static final EncodeOptions RAW = new EncodeOptions(false, false);
    private static final Prompt.Budget ROOM = new Prompt.Budget(512, 100);

    private static Group group(String id, int utility) {
        return new Group(id, utility, false, List.of());
    }

    private static Evidence item(String id, int utility, String text) {
        return new Source("rev-" + id, text).whole(group(id, utility));
    }

    @Test void coalescesConnectedRangesAndRetainsExactSubranges() {
        var source = new Source("local-revision", "XXab🌊cd東京efYY");
        var inputs = List.of(new Evidence(group("B", 4), source, 6, 12),
                new Evidence(group("A", 5), source, 2, 8),
                new Evidence(group("C", 2), source, 4, 6));
        var result = assemble(T, ROOM, "Read.", "Where?", inputs, true, EXACT);
        assertEquals("Read.\n\n[B][A][C] ab🌊cd東京ef\n\nWhere?", result.text());
        assertEquals(List.of("B", "A", "C"), result.plan().selected());
        assertEquals(11, result.plan().utility());
        assertEquals(3, result.citations().size());
        for (int i = 0; i < inputs.size(); i++) {
            var citation = result.citations().get(i);
            var item = inputs.get(i);
            assertEquals(item.group().id(), citation.id());
            assertEquals(source.revision(), citation.revision());
            assertEquals(item.start(), citation.sourceStart());
            assertEquals(item.end(), citation.sourceEnd());
            assertEquals(source.text().substring(item.start(), item.end()),
                    result.text().substring(citation.promptStart(), citation.promptEnd()));
        }
        assertArrayEquals(T.encode(result.text(), EncodeOptions.RAW), result.plan().prompt().ids(T));
        assertEquals(1, result.plan().report().initial());
        assertFalse(result.toString().contains("Where?"));
        assertFalse(source.toString().contains("東京"));
        assertThrows(UnsupportedOperationException.class, () -> result.citations().clear());
    }

    @Test void gapsAndSeparateRevisionsStaySeparate() {
        var source = new Source("v1", "abc OMIT def");
        var items = List.of(new Evidence(group("a", 1), source, 0, 3),
                new Evidence(group("b", 1), source, 9, 12),
                new Source("v2", "abc").whole(group("c", 1)));
        var result = assemble(T, ROOM, "I", "Q", items, false, GREEDY);
        assertEquals("I\n\n[a] abc\n\n[b] def\n\n[c] abc\n\nQ", result.text());
        assertFalse(result.text().contains("OMIT"));
        assertFalse(result.text().contains("v1"));
        assertEquals(3, result.citations().size());
    }

    @Test void reserveAndRequiredDependenciesCannotBeTruncated() {
        var premise = item("p", 1, "ab");
        var claim = new Source("rev-c", "<|endoftext|>").whole(new Group("c", 3, true, List.of("p")));
        var optional = item("x", 100, "optional");
        String minimum = "I\n\n[p] ab\n\n[c] <|endoftext|>\n\nQ";
        int cost = T.encode(minimum, RAW).length;
        for (var strategy : Strategy.values()) {
            var items = List.of(premise, claim, optional);
            var result = assemble(T, new Prompt.Budget(cost + 12, 12), "I", "Q", items, false, strategy);
            assertEquals(minimum, result.text());
            assertEquals(cost, result.plan().mandatoryTokens());
            assertEquals(0, result.plan().report().remaining());
            assertEquals(List.of(new Omission("x", Reason.OVER_BUDGET_WITH_SELECTION)), result.plan().omitted());
            assertEquals(2, result.citations().size());
            assertArrayEquals(T.encode(minimum, RAW), result.plan().prompt().ids(T));
            assertThrows(IllegalArgumentException.class, () ->
                    assemble(T, new Prompt.Budget(cost + 12, 13), "I", "Q", items, false, strategy));
        }
    }

    @Test void overlappingChunksFitTogetherUnderSharedBudget() {
        String text = "abcdefghijklmnop";
        var source = new Source("v1", text);
        var chunks = T.chunker(10, 4, TokenChunker.Boundary.TOKEN, RAW).split(text);
        assertEquals(2, chunks.size());
        var evidence = List.of(source.chunk(group("a", 3), chunks.get(0)), source.chunk(group("b", 4), chunks.get(1)));
        String expected = "I\n\n[a][b] " + text + "\n\nQ";
        var budget = new Prompt.Budget(T.count(expected, RAW), 0);
        var result = assemble(T, budget, "I", "Q", evidence, false, EXACT);
        assertEquals(expected, result.text());
        assertEquals(7, result.plan().utility());
        assertEquals(0, result.plan().report().remaining());
        assertEquals(4, result.citations().getFirst().promptEnd() - result.citations().getLast().promptStart());
    }

    @Test void exactMatchesIndependentEnumerationOfRenderedPrompts() {
        var random = new Random(215);
        for (int trial = 0; trial < 12; trial++) {
            var candidates = new ArrayList<Evidence>();
            for (int i = 0; i < 5; i++)
                candidates.add(item("s" + i, random.nextInt(7), " the".repeat(1 + random.nextInt(5))));
            int available = 8 + random.nextInt(42);
            int best = -1, bestTokens = Integer.MAX_VALUE;
            String winner = null;
            for (int mask = 0; mask < 32; mask++) {
                int score = 0;
                var text = new StringBuilder("I");
                for (int i = 0; i < 5; i++) {
                    if ((mask & (1 << i)) == 0) continue;
                    var candidate = candidates.get(i);
                    score += candidate.group().utility();
                    text.append("\n\n[s").append(i).append("] ").append(candidate.source().text());
                }
                text.append("\n\nQ");
                int tokens = T.encode(text.toString(), RAW).length;
                if (tokens <= available && (score > best || score == best && tokens < bestTokens)) {
                    best = score;
                    bestTokens = tokens;
                    winner = text.toString();
                }
            }
            var result = assemble(T, new Prompt.Budget(available + 8, 8), "I", "Q", candidates, false, EXACT);
            assertEquals(winner, result.text());
            assertEquals(best, result.plan().utility());
            assertEquals(bestTokens, result.plan().report().total());
        }
    }

    @Test void rejectsAmbiguityAndInvalidRanges() {
        var source = new Source("v1", "a🌊b");
        assertThrows(IllegalArgumentException.class, () -> new Evidence(group("a", 1), source, 0, 2));
        assertThrows(IllegalArgumentException.class, () -> new Evidence(group("a", 1), source, 2, 3));
        assertThrows(IllegalArgumentException.class, () -> new Evidence(group("a", 1), source, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> source.whole(group("a]\n[b", 1)));
        assertThrows(IllegalArgumentException.class, () -> new Source("v1", "\ud800"));
        var first = source.whole(group("a", 1));
        for (var conflict : List.of(source.whole(group("b", 2)), item("a", 2, "other"),
                new Source("v1", "other").whole(group("b", 2))))
            assertThrows(IllegalArgumentException.class, () ->
                    assemble(T, ROOM, "I", "Q", List.of(first, conflict), false, EXACT));
        assertThrows(IllegalArgumentException.class, () -> assemble(T, ROOM, " ", "Q", List.of(), false, GREEDY));
        assertEquals("I\n\nQ", assemble(T, ROOM, "I", "Q", List.of(), false, EXACT).text());
    }
}
