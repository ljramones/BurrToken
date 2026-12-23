package org.dynamisengine.burrtoken;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dynamisengine.burrtoken.ContextAssembler.*;
import static org.dynamisengine.burrtoken.TokenAttribution.*;
import static org.dynamisengine.burrtoken.TokenAttribution.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class TokenAttributionTest {
    private static final Tokenizer T = Tokenizer.prepare(ProfileTest.definition("gpt-2", Map.of(), false));

    private static Report check(Report report, int[] ids) {
        assertArrayEquals(ids, report.tokens().stream().mapToInt(Token::id).toArray());
        assertEquals(ids.length, report.shared() + Arrays.stream(Kind.values()).mapToLong(report::exclusive).sum());
        int cursor = 0;
        for (var token : report.tokens()) {
            assertEquals(cursor, token.start());
            assertFalse(token.hits().isEmpty());
            for (var hit : token.hits()) {
                assertEquals(Math.max(token.start(), hit.component().start()), hit.start());
                assertEquals(Math.min(token.end(), hit.component().end()), hit.end());
                assertTrue(hit.start() <= cursor);
                cursor = Math.max(cursor, hit.end());
            }
            assertEquals(token.end(), cursor);
        }
        return report;
    }

    @Test void threePartsShareOneTokenWithoutChargingItThreeTimes() {
        var prompt = new Prompt(Optional.empty(), false, List.of(Prompt.Part.text("same", " "),
                Prompt.Part.text("same", "t"), Prompt.Part.text("empty", ""),
                Prompt.Part.utf8("suffix", "_he".getBytes(UTF_8), 1, 2)));
        var report = check(of(T, prompt), new int[]{258});
        assertEquals(1, report.shared());
        assertEquals(List.of(0, 1, 3), report.tokens().getFirst().hits().stream()
                .map(h -> h.component().partIndex()).toList());
        assertThrows(UnsupportedOperationException.class, () -> report.tokens().getFirst().hits().clear());
    }

    @Test void insertedIdsAndPartialUnicodePiecesHavePreciseOffsets() {
        var prompt = new Prompt(Optional.of("template"), true, List.of(Prompt.Part.text("left", "h"),
                Prompt.Part.trustedId("control", 260), Prompt.Part.text("right", "e🌊"),
                Prompt.Part.trustedId("end", 260)));
        var report = check(of(T, prompt), prompt.ids(T));
        assertEquals(1, report.exclusive(BOS));
        assertEquals(2, report.exclusive(CONTROL));
        assertEquals(6, report.exclusive(LITERAL));
        assertEquals(1, report.tokens().get(2).start());
        assertEquals(6, report.tokens().getLast().end());
        assertEquals(0, of(T, new Prompt(Optional.empty(), false, List.of())).total());
    }

    private static Result context() {
        var source = new Source("private-revision", "the🌊 sea");
        var a = new Evidence(new EvidencePlanner.Group("A", 1, true, List.of()), source, 1, 9);
        var b = new Evidence(new EvidencePlanner.Group("B", 1, true, List.of()), source, 0, 5);
        return assemble(T, new Prompt.Budget(256, 10), "Read [A] 東京.", "Where?", List.of(a, b),
                true, EvidencePlanner.Strategy.EXACT);
    }

    @Test void labelsFormattingAndOverlappingCitationsStayDistinct() {
        var result = context();
        var report = check(of(T, result), T.encode(result.text(), new EncodeOptions(true, false)));
        assertEquals(6, report.exclusive(CITATION));
        assertEquals(4, report.exclusive(FORMAT));
        assertTrue(report.exclusive(QUESTION) > 0);
        assertTrue(report.exclusive(INSTRUCTIONS) > 0);
        var joined = report.tokens().stream().filter(t -> t.id() == 258).findFirst().orElseThrow();
        assertEquals(List.of(FORMAT, SOURCE, SOURCE), joined.hits().stream().map(h -> h.component().kind()).toList());
        assertEquals(List.of("space", "B", "A"), joined.hits().stream().map(h -> h.component().label()).toList());
        assertEquals(5, report.shared());
        assertFalse(report.toString().contains("private-revision"));
        for (var c : result.citations()) {
            int bytes = report.tokens().stream().flatMap(t -> t.hits().stream())
                    .filter(h -> h.component().kind() == SOURCE && h.component().label().equals(c.id()))
                    .mapToInt(h -> h.end() - h.start()).sum();
            assertEquals(result.text().substring(c.promptStart(), c.promptEnd()).getBytes(UTF_8).length, bytes);
        }
    }

    @Test void rejectsWrongTokenizerOrAlteredResult() {
        var result = context();
        var other = Tokenizer.prepare(ProfileTest.definition("smollm", Map.of(), false));
        assertThrows(IllegalArgumentException.class, () -> of(other, result));
        assertThrows(IllegalArgumentException.class, () -> of(T, new Result(
                result.text().replace("Read", "Tell"), result.citations(), result.plan())));
        assertThrows(IllegalArgumentException.class, () -> of(T, new Result(result.text(), List.of(), result.plan())));
    }

    @Test void everySplitOfInventedTextPreservesTheFinalEncoding() {
        String text = " the🌊1234 é\n東京 <tool> the";
        for (int i = 0; i <= text.length(); i++) {
            if (i < text.length() && Character.isLowSurrogate(text.charAt(i))) continue;
            var prompt = new Prompt(Optional.empty(), false, List.of(Prompt.Part.text("a", text.substring(0, i)),
                    Prompt.Part.text("b", text.substring(i))));
            check(of(T, prompt), T.encode(text, new EncodeOptions(false, false)));
        }
    }
}
