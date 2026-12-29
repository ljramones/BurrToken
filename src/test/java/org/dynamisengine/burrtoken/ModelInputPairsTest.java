package org.dynamisengine.burrtoken;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.dynamisengine.burrtoken.ModelInputsTest.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Pairs and rectangular batches of model inputs (BG4). Expected arrays come from tokenizers 0.23.3 on
 * {@link ModelInputsTest}'s fixture, called as {@code encode(A, B, add_special_tokens=True)} with
 * {@code longest_first} truncation and right padding to the length. Every case is also checked with the segments
 * swapped.
 */
class ModelInputPairsTest {
    @TempDir Path dir;

    record Pair(String name, String first, String second, int length, boolean parseSpecial, int[] ids, int[] mask,
                int[] types, int unpadded, boolean truncated) { }

    private final List<Pair> pairs = new ArrayList<>();

    void pair(String name, String first, String second, int length, boolean parseSpecial, String ids, String mask,
              String types, int unpadded, boolean truncated) {
        pairs.add(new Pair(name, first, second, length, parseSpecial, rle(ids), rle(mask), rle(types), unpadded, truncated));
    }

    Tokenizer load(String postProcessor) throws IOException {
        return Tokenizer.loadExperimental(Files.writeString(dir.resolve("tokenizer.json"), fixture(postProcessor),
                StandardCharsets.UTF_8));
    }

    static Expected expected(Pair p) {
        return new Expected(p.name(), p.first(), p.length(), p.parseSpecial(), p.ids(), p.mask(), p.types(), p.unpadded(),
                p.truncated());
    }

    void expectations() {
        pair("tie-even", words(4, "x"), words(4, "y"), 9, P, "2,8x3,3,9x3,3", "1x9", "0x5,1x4", 9, true);
        pair("tie-even", words(4, "x"), words(4, "y"), 9, L, "2,8x3,3,9x3,3", "1x9", "0x5,1x4", 9, true);
        pair("tie-even-swap", words(4, "y"), words(4, "x"), 9, P, "2,9x3,3,8x3,3", "1x9", "0x5,1x4", 9, true);
        pair("tie-even-swap", words(4, "y"), words(4, "x"), 9, L, "2,9x3,3,8x3,3", "1x9", "0x5,1x4", 9, true);
        pair("tie-odd", words(4, "x"), words(4, "y"), 8, P, "2,8x2,3,9x3,3", "1x8", "0x4,1x4", 8, true);
        pair("tie-odd", words(4, "x"), words(4, "y"), 8, L, "2,8x2,3,9x3,3", "1x8", "0x4,1x4", 8, true);
        pair("tie-odd-swap", words(4, "y"), words(4, "x"), 8, P, "2,9x2,3,8x3,3", "1x8", "0x4,1x4", 8, true);
        pair("tie-odd-swap", words(4, "y"), words(4, "x"), 8, L, "2,9x2,3,8x3,3", "1x8", "0x4,1x4", 8, true);
        pair("tie-fit", words(3, "x"), words(3, "y"), 9, P, "2,8x3,3,9x3,3", "1x9", "0x5,1x4", 9, false);
        pair("tie-fit", words(3, "x"), words(3, "y"), 9, L, "2,8x3,3,9x3,3", "1x9", "0x5,1x4", 9, false);
        pair("tie-fit-swap", words(3, "y"), words(3, "x"), 9, P, "2,9x3,3,8x3,3", "1x9", "0x5,1x4", 9, false);
        pair("tie-fit-swap", words(3, "y"), words(3, "x"), 9, L, "2,9x3,3,8x3,3", "1x9", "0x5,1x4", 9, false);
        pair("short-first", words(2, "x"), words(9, "y"), 8, P, "2,8x2,3,9x3,3", "1x8", "0x4,1x4", 8, true);
        pair("short-first", words(2, "x"), words(9, "y"), 8, L, "2,8x2,3,9x3,3", "1x8", "0x4,1x4", 8, true);
        pair("short-first-swap", words(9, "y"), words(2, "x"), 8, P, "2,9x3,3,8x2,3", "1x8", "0x5,1x3", 8, true);
        pair("short-first-swap", words(9, "y"), words(2, "x"), 8, L, "2,9x3,3,8x2,3", "1x8", "0x5,1x3", 8, true);
        pair("short-second", words(9, "x"), words(2, "y"), 8, P, "2,8x3,3,9x2,3", "1x8", "0x5,1x3", 8, true);
        pair("short-second", words(9, "x"), words(2, "y"), 8, L, "2,8x3,3,9x2,3", "1x8", "0x5,1x3", 8, true);
        pair("short-second-swap", words(2, "y"), words(9, "x"), 8, P, "2,9x2,3,8x3,3", "1x8", "0x4,1x4", 8, true);
        pair("short-second-swap", words(2, "y"), words(9, "x"), 8, L, "2,9x2,3,8x3,3", "1x8", "0x4,1x4", 8, true);
        pair("both-cut-short-first", words(3, "x"), words(9, "y"), 8, P, "2,8x2,3,9x3,3", "1x8", "0x4,1x4", 8, true);
        pair("both-cut-short-first", words(3, "x"), words(9, "y"), 8, L, "2,8x2,3,9x3,3", "1x8", "0x4,1x4", 8, true);
        pair("both-cut-short-first-swap", words(9, "y"), words(3, "x"), 8, P, "2,9x3,3,8x2,3", "1x8", "0x5,1x3", 8, true);
        pair("both-cut-short-first-swap", words(9, "y"), words(3, "x"), 8, L, "2,9x3,3,8x2,3", "1x8", "0x5,1x3", 8, true);
        pair("both-cut-short-second", words(9, "x"), words(3, "y"), 8, P, "2,8x3,3,9x2,3", "1x8", "0x5,1x3", 8, true);
        pair("both-cut-short-second", words(9, "x"), words(3, "y"), 8, L, "2,8x3,3,9x2,3", "1x8", "0x5,1x3", 8, true);
        pair("both-cut-short-second-swap", words(3, "y"), words(9, "x"), 8, P, "2,9x2,3,8x3,3", "1x8", "0x4,1x4", 8, true);
        pair("both-cut-short-second-swap", words(3, "y"), words(9, "x"), 8, L, "2,9x2,3,8x3,3", "1x8", "0x4,1x4", 8, true);
        pair("both-long", words(10, "x"), words(10, "y"), 8, P, "2,8x2,3,9x3,3", "1x8", "0x4,1x4", 8, true);
        pair("both-long", words(10, "x"), words(10, "y"), 8, L, "2,8x2,3,9x3,3", "1x8", "0x4,1x4", 8, true);
        pair("both-long-swap", words(10, "y"), words(10, "x"), 8, P, "2,9x2,3,8x3,3", "1x8", "0x4,1x4", 8, true);
        pair("both-long-swap", words(10, "y"), words(10, "x"), 8, L, "2,9x2,3,8x3,3", "1x8", "0x4,1x4", 8, true);
        pair("both-long-even", words(10, "x"), words(10, "y"), 9, P, "2,8x3,3,9x3,3", "1x9", "0x5,1x4", 9, true);
        pair("both-long-even", words(10, "x"), words(10, "y"), 9, L, "2,8x3,3,9x3,3", "1x9", "0x5,1x4", 9, true);
        pair("both-long-even-swap", words(10, "y"), words(10, "x"), 9, P, "2,9x3,3,8x3,3", "1x9", "0x5,1x4", 9, true);
        pair("both-long-even-swap", words(10, "y"), words(10, "x"), 9, L, "2,9x3,3,8x3,3", "1x9", "0x5,1x4", 9, true);
        pair("empty-first", "", words(9, "y"), 8, P, "2,3,9x5,3", "1x8", "0x2,1x6", 8, true);
        pair("empty-first", "", words(9, "y"), 8, L, "2,3,9x5,3", "1x8", "0x2,1x6", 8, true);
        pair("empty-first-swap", words(9, "y"), "", 8, P, "2,9x5,3x2", "1x8", "0x7,1", 8, true);
        pair("empty-first-swap", words(9, "y"), "", 8, L, "2,9x5,3x2", "1x8", "0x7,1", 8, true);
        pair("empty-second", words(9, "x"), "", 8, P, "2,8x5,3x2", "1x8", "0x7,1", 8, true);
        pair("empty-second", words(9, "x"), "", 8, L, "2,8x5,3x2", "1x8", "0x7,1", 8, true);
        pair("empty-second-swap", "", words(9, "x"), 8, P, "2,3,8x5,3", "1x8", "0x2,1x6", 8, true);
        pair("empty-second-swap", "", words(9, "x"), 8, L, "2,3,8x5,3", "1x8", "0x2,1x6", 8, true);
        pair("both-empty", "", "", 5, P, "2,3x2,0x2", "1x3,0x2", "0x2,1,0x2", 3, false);
        pair("both-empty", "", "", 5, L, "2,3x2,0x2", "1x3,0x2", "0x2,1,0x2", 3, false);
        pair("both-empty-swap", "", "", 5, P, "2,3x2,0x2", "1x3,0x2", "0x2,1,0x2", 3, false);
        pair("both-empty-swap", "", "", 5, L, "2,3x2,0x2", "1x3,0x2", "0x2,1,0x2", 3, false);
        pair("empty-second-fits", "a b", "", 8, P, "2,5,6,3x2,0x3", "1x5,0x3", "0x4,1,0x3", 5, false);
        pair("empty-second-fits", "a b", "", 8, L, "2,5,6,3x2,0x3", "1x5,0x3", "0x4,1,0x3", 5, false);
        pair("empty-second-fits-swap", "", "a b", 8, P, "2,3,5,6,3,0x3", "1x5,0x3", "0x2,1x3,0x3", 5, false);
        pair("empty-second-fits-swap", "", "a b", 8, L, "2,3,5,6,3,0x3", "1x5,0x3", "0x2,1x3,0x3", 5, false);
        pair("exact-fit", words(3, "x"), words(2, "y"), 8, P, "2,8x3,3,9x2,3", "1x8", "0x5,1x3", 8, false);
        pair("exact-fit", words(3, "x"), words(2, "y"), 8, L, "2,8x3,3,9x2,3", "1x8", "0x5,1x3", 8, false);
        pair("exact-fit-swap", words(2, "y"), words(3, "x"), 8, P, "2,9x2,3,8x3,3", "1x8", "0x4,1x4", 8, false);
        pair("exact-fit-swap", words(2, "y"), words(3, "x"), 8, L, "2,9x2,3,8x3,3", "1x8", "0x4,1x4", 8, false);
        pair("one-over", words(3, "x"), words(3, "y"), 8, P, "2,8x2,3,9x3,3", "1x8", "0x4,1x4", 8, true);
        pair("one-over", words(3, "x"), words(3, "y"), 8, L, "2,8x2,3,9x3,3", "1x8", "0x4,1x4", 8, true);
        pair("one-over-swap", words(3, "y"), words(3, "x"), 8, P, "2,9x2,3,8x3,3", "1x8", "0x4,1x4", 8, true);
        pair("one-over-swap", words(3, "y"), words(3, "x"), 8, L, "2,9x2,3,8x3,3", "1x8", "0x4,1x4", 8, true);
        pair("minimum", "a", "b", 3, P, "2,3x2", "1x3", "0x2,1", 3, true);
        pair("minimum", "a", "b", 3, L, "2,3x2", "1x3", "0x2,1", 3, true);
        pair("minimum-swap", "b", "a", 3, P, "2,3x2", "1x3", "0x2,1", 3, true);
        pair("minimum-swap", "b", "a", 3, L, "2,3x2", "1x3", "0x2,1", 3, true);
        pair("minimum-empty", "", "", 3, P, "2,3x2", "1x3", "0x2,1", 3, false);
        pair("minimum-empty", "", "", 3, L, "2,3x2", "1x3", "0x2,1", 3, false);
        pair("minimum-empty-swap", "", "", 3, P, "2,3x2", "1x3", "0x2,1", 3, false);
        pair("minimum-empty-swap", "", "", 3, L, "2,3x2", "1x3", "0x2,1", 3, false);
        pair("one-each", words(5, "x"), words(5, "y"), 5, P, "2,8,3,9,3", "1x5", "0x3,1x2", 5, true);
        pair("one-each", words(5, "x"), words(5, "y"), 5, L, "2,8,3,9,3", "1x5", "0x3,1x2", 5, true);
        pair("one-each-swap", words(5, "y"), words(5, "x"), 5, P, "2,9,3,8,3", "1x5", "0x3,1x2", 5, true);
        pair("one-each-swap", words(5, "y"), words(5, "x"), 5, L, "2,9,3,8,3", "1x5", "0x3,1x2", 5, true);
        pair("odd-one", words(5, "x"), words(5, "y"), 4, P, "2,3,9,3", "1x4", "0x2,1x2", 4, true);
        pair("odd-one", words(5, "x"), words(5, "y"), 4, L, "2,3,9,3", "1x4", "0x2,1x2", 4, true);
        pair("odd-one-swap", words(5, "y"), words(5, "x"), 4, P, "2,3,8,3", "1x4", "0x2,1x2", 4, true);
        pair("odd-one-swap", words(5, "y"), words(5, "x"), 4, L, "2,3,8,3", "1x4", "0x2,1x2", 4, true);
        pair("removals", words(40, "x"), words(25, "y"), 16, P, "2,8x7,3,9x6,3", "1x16", "0x9,1x7", 16, true);
        pair("removals", words(40, "x"), words(25, "y"), 16, L, "2,8x7,3,9x6,3", "1x16", "0x9,1x7", 16, true);
        pair("removals-swap", words(25, "y"), words(40, "x"), 16, P, "2,9x6,3,8x7,3", "1x16", "0x8,1x8", 16, true);
        pair("removals-swap", words(25, "y"), words(40, "x"), 16, L, "2,9x6,3,8x7,3", "1x16", "0x8,1x8", 16, true);
        pair("specials-in-content", "a [SEP] b", "[PAD] x", 12, P, "2,5,3,6,3,0,8,3,0x4", "1x8,0x4", "0x5,1x3,0x4", 8, false);
        pair("specials-in-content", "a [SEP] b", "[PAD] x", 12, L, "2,5,14,17,15,6,3,14,16,15,8,3", "1x12", "0x7,1x5", 12, false);
        pair("specials-in-content-swap", "[PAD] x", "a [SEP] b", 12, P, "2,0,8,3,5,3,6,3,0x4", "1x8,0x4", "0x4,1x4,0x4", 8, false);
        pair("specials-in-content-swap", "[PAD] x", "a [SEP] b", 12, L, "2,14,16,15,8,3,5,14,17,15,6,3", "1x12", "0x6,1x6", 12, false);
        pair("mixed", "hello, world!", "don't \u4e2d", 10, P, "2,10,13,11,3,24,22,23,25,3", "1x10", "0x5,1x5", 10, true);
        pair("mixed", "hello, world!", "don't \u4e2d", 10, L, "2,10,13,11,3,24,22,23,25,3", "1x10", "0x5,1x5", 10, true);
        pair("mixed-swap", "don't \u4e2d", "hello, world!", 10, P, "2,24,22,23,3,10,13,11,21,3", "1x10", "0x5,1x5", 10, true);
        pair("mixed-swap", "don't \u4e2d", "hello, world!", 10, L, "2,24,22,23,3,10,13,11,21,3", "1x10", "0x5,1x5", 10, true);
        pair("unknown", "zzz hello", "qqq", 8, P, "2,1,10,3,1,3,0x2", "1x6,0x2", "0x4,1x2,0x2", 6, false);
        pair("unknown", "zzz hello", "qqq", 8, L, "2,1,10,3,1,3,0x2", "1x6,0x2", "0x4,1x2,0x2", 6, false);
        pair("unknown-swap", "qqq", "zzz hello", 8, P, "2,1,3,1,10,3,0x2", "1x6,0x2", "0x3,1x3,0x2", 6, false);
        pair("unknown-swap", "qqq", "zzz hello", 8, L, "2,1,3,1,10,3,0x2", "1x6,0x2", "0x3,1x3,0x2", 6, false);
        pair("ws-second", "a", " \t\n", 6, P, "2,5,3x2,0x2", "1x4,0x2", "0x3,1,0x2", 4, false);
        pair("ws-second", "a", " \t\n", 6, L, "2,5,3x2,0x2", "1x4,0x2", "0x3,1,0x2", 4, false);
        pair("ws-second-swap", " \t\n", "a", 6, P, "2,3,5,3,0x2", "1x4,0x2", "0x2,1x2,0x2", 4, false);
        pair("ws-second-swap", " \t\n", "a", 6, L, "2,3,5,3,0x2", "1x4,0x2", "0x2,1x2,0x2", 4, false);
    }

    @Test void pairsMatchTheReference() throws IOException {
        expectations();
        assertEquals(96, pairs.size());
        ModelInputs inputs = load(template(PAIR)).modelInputs();
        assertTrue(inputs.supportsPairs());
        for (Pair p : pairs) {
            var options = ModelInputOptions.truncating(p.length()).withParseSpecial(p.parseSpecial());
            assertMatches(expected(p), inputs.pair(p.first(), p.second(), options));
            var refusing = ModelInputOptions.refusing(p.length()).withParseSpecial(p.parseSpecial());
            if (p.truncated()) {
                var failure = assertThrows(IllegalArgumentException.class, () -> inputs.pair(p.first(), p.second(), refusing));
                assertEquals(TokenizerFailure.Code.LIMIT_EXCEEDED, ((TokenizerFailure) failure).code(), p.name());
            } else {
                assertMatches(expected(p), inputs.pair(p.first(), p.second(), refusing));
            }
        }
    }

    @Test void longestFirstFollowsTheReferenceFormula() {
        // Hand-checked against tokenizers' truncate_encodings (LongestFirst) for budgets 0 to 7.
        assertArrayEquals(new int[]{2, 3}, ModelInputs.keep(4, 4, 5));
        assertArrayEquals(new int[]{3, 3}, ModelInputs.keep(4, 4, 6));
        assertArrayEquals(new int[]{2, 3}, ModelInputs.keep(3, 9, 5));
        assertArrayEquals(new int[]{3, 2}, ModelInputs.keep(9, 3, 5));
        assertArrayEquals(new int[]{2, 3}, ModelInputs.keep(2, 9, 5));
        assertArrayEquals(new int[]{0, 5}, ModelInputs.keep(0, 9, 5));
        assertArrayEquals(new int[]{0, 0}, ModelInputs.keep(7, 7, 0));
        assertArrayEquals(new int[]{0, 1}, ModelInputs.keep(7, 7, 1));
        assertArrayEquals(new int[]{3, 2}, ModelInputs.keep(3, 2, 5));
        assertArrayEquals(new int[]{Integer.MAX_VALUE / 2 - 1, Integer.MAX_VALUE / 2},
                ModelInputs.keep(Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE - 2));
        for (int budget = 0; budget <= 12; budget++) {
            for (int a = 0; a <= 15; a++) {
                for (int b = 0; b <= 15; b++) {
                    int[] kept = ModelInputs.keep(a, b, budget);
                    assertTrue(kept[0] <= a && kept[1] <= b && kept[0] + kept[1] <= Math.max(budget, 0));
                    if (a + b <= budget) assertArrayEquals(new int[]{a, b}, kept);
                    else assertEquals(budget, kept[0] + kept[1], a + "," + b + " @" + budget);
                    int[] swapped = ModelInputs.keep(b, a, budget);
                    if (a != b) assertArrayEquals(new int[]{kept[1], kept[0]}, swapped);
                }
            }
        }
    }

    @Test void absentAndEmptySecondSequencesDiffer() throws IOException {
        ModelInputs inputs = load(template(PAIR)).modelInputs();
        var options = ModelInputOptions.truncating(8);
        assertArrayEquals(new int[]{2, 5, 6, 3, 0, 0, 0, 0}, inputs.single("a b", options).inputIds());
        ModelInput empty = inputs.pair("a b", "", options);
        assertArrayEquals(new int[]{2, 5, 6, 3, 3, 0, 0, 0}, empty.inputIds());
        assertArrayEquals(new int[]{0, 0, 0, 0, 1, 0, 0, 0}, empty.tokenTypeIds());
        assertEquals(5, empty.length());
    }

    @Test void batchesEqualTheirIndividualCalls() throws IOException {
        ModelInputs inputs = load(template(PAIR)).modelInputs();
        List<String> texts = List.of("a b", "", words(20, "x"), "hello, world!", "[PAD] a", " ", "a b", "\u4e2d x y");
        for (int size : new int[]{0, 1, 2, 7, 32}) {
            List<String> first = new ArrayList<>(), second = new ArrayList<>();
            for (int i = 0; i < size; i++) {
                first.add(texts.get(i % texts.size()));
                second.add(texts.get((i * 3 + 1) % texts.size()));
            }
            for (boolean parse : List.of(true, false)) {
                for (int length : new int[]{3, 8, 16}) {
                    var options = ModelInputOptions.truncating(length).withParseSpecial(parse);
                    ModelInputBatch pairs = inputs.pairs(first, second, options);
                    ModelInputBatch singles = inputs.singles(first, options);
                    assertEquals(size, pairs.rows());
                    assertEquals(length, pairs.width());
                    assertEquals(size * length, pairs.inputIds().length);
                    int[] ids = pairs.inputIds(), lengths = pairs.lengths();
                    for (int r = 0; r < size; r++) {
                        ModelInput alone = inputs.pair(first.get(r), second.get(r), options);
                        assertEquals(alone, pairs.row(r));
                        assertArrayEquals(alone.inputIds(), Arrays.copyOfRange(ids, r * length, (r + 1) * length));
                        assertEquals(alone.length(), lengths[r]);
                        assertEquals(alone.truncated(), pairs.truncated(r));
                        assertEquals(inputs.single(first.get(r), options), singles.row(r));
                    }
                }
            }
        }
        var empty = inputs.singles(List.of(), ModelInputOptions.truncating(8));
        assertEquals(0, empty.rows());
        assertEquals(8, empty.width());
        assertEquals(0, empty.inputIds().length);
        assertThrows(IndexOutOfBoundsException.class, () -> empty.row(0));
    }

    @Test void batchesRefuseWithoutPartialResults() throws IOException {
        ModelInputs inputs = load(template(PAIR)).modelInputs();
        List<String> rows = List.of("a", "a b", words(9, "x"), "b", "a\ud800");
        var refused = assertThrows(ModelInputBatch.Failure.class, () -> inputs.singles(rows, ModelInputOptions.refusing(8)));
        assertEquals(2, refused.row());
        assertEquals(TokenizerFailure.Code.LIMIT_EXCEEDED, refused.code());
        var malformed = assertThrows(ModelInputBatch.Failure.class, () -> inputs.singles(rows, ModelInputOptions.truncating(8)));
        assertEquals(4, malformed.row());
        assertEquals(TokenizerFailure.Code.MALFORMED_INPUT, malformed.code());
        assertEquals(TokenizerFailure.Unit.UTF16_INDEX, malformed.unit());
        var second = assertThrows(ModelInputBatch.Failure.class,
                () -> inputs.pairs(List.of("a", "b"), List.of("a", "\udc00"), ModelInputOptions.truncating(8)));
        assertEquals(1, second.row());
        assertTrue(second.getMessage().contains("second text"), second.getMessage());
        // The same instance works after a failure.
        assertEquals(4, inputs.singles(rows.subList(0, 4), ModelInputOptions.truncating(8)).rows());
        // Nulls, mismatched sizes and lengths below the frame are refused before any row is encoded.
        var withNull = new ArrayList<String>(List.of("a", "b"));
        withNull.add(null);
        var npe = assertThrows(NullPointerException.class, () -> inputs.singles(withNull, ModelInputOptions.truncating(8)));
        assertTrue(npe.getMessage().contains("row 2"), npe.getMessage());
        assertThrows(NullPointerException.class, () -> inputs.singles(null, ModelInputOptions.truncating(8)));
        assertThrows(NullPointerException.class, () -> inputs.pairs(List.of("a"), null, ModelInputOptions.truncating(8)));
        assertThrows(NullPointerException.class, () -> inputs.pair("a", null, ModelInputOptions.truncating(8)));
        var sizes = assertThrows(IllegalArgumentException.class,
                () -> inputs.pairs(List.of("a", "b"), List.of("a"), ModelInputOptions.truncating(8)));
        assertEquals(TokenizerFailure.Code.INCOMPATIBLE_OPTIONS, ((TokenizerFailure) sizes).code());
        var tooShort = assertThrows(IllegalArgumentException.class,
                () -> inputs.pairs(List.of("a"), List.of("b"), ModelInputOptions.truncating(2)));
        assertEquals(TokenizerFailure.Code.INCOMPATIBLE_OPTIONS, ((TokenizerFailure) tooShort).code());
    }

    @Test void batchSizeIsCheckedBeforeAllocating() throws IOException {
        ModelInputs inputs = load(template(PAIR)).modelInputs();
        // 4,096 rows of 2^20 positions: 2^32, past int arithmetic. Refused before any row is encoded or allocated.
        List<String> many = Collections.nCopies(4096, "\ud800");
        var huge = assertThrows(IllegalArgumentException.class,
                () -> inputs.singles(many, ModelInputOptions.truncating(ModelInputOptions.MAX_LENGTH)));
        assertEquals(TokenizerFailure.Code.LIMIT_EXCEEDED, ((TokenizerFailure) huge).code());
        assertFalse(huge instanceof ModelInputBatch.Failure);
        List<String> justOver = Collections.nCopies(ModelInputs.MAX_BATCH_POSITIONS / 128 + 1, "\ud800");
        var over = assertThrows(IllegalArgumentException.class,
                () -> inputs.pairs(justOver, justOver, ModelInputOptions.truncating(128)));
        assertEquals(TokenizerFailure.Code.LIMIT_EXCEEDED, ((TokenizerFailure) over).code());
        // At the bound the size check passes and the first row fails before any result array is allocated.
        List<String> atBound = Collections.nCopies(ModelInputs.MAX_BATCH_POSITIONS / 128, "\ud800");
        var first = assertThrows(ModelInputBatch.Failure.class, () -> inputs.singles(atBound, ModelInputOptions.truncating(128)));
        assertEquals(0, first.row());
    }

    /** A list that reports a size and fails if anything reads, iterates or copies its elements. */
    static final class SizeOnlyList extends java.util.AbstractList<String> {
        private final int size;
        SizeOnlyList(int size) { this.size = size; }
        private static AssertionError touched() { return new AssertionError("list elements were read"); }
        @Override public int size() { return size; }
        @Override public String get(int index) { throw touched(); }
        @Override public java.util.Iterator<String> iterator() { throw touched(); }
        @Override public java.util.ListIterator<String> listIterator() { throw touched(); }
        @Override public java.util.ListIterator<String> listIterator(int index) { throw touched(); }
        @Override public Object[] toArray() { throw touched(); }
        @Override public <T> T[] toArray(T[] a) { throw touched(); }
        @Override public <T> T[] toArray(java.util.function.IntFunction<T[]> generator) { throw touched(); }
        @Override public java.util.Spliterator<String> spliterator() { throw touched(); }
        @Override public java.util.stream.Stream<String> stream() { throw touched(); }
        @Override public void forEach(java.util.function.Consumer<? super String> action) { throw touched(); }
    }

    @Test void oversizedListsAreRefusedFromTheirSizeAlone() throws IOException {
        ModelInputs inputs = load(template(PAIR)).modelInputs();
        var options = ModelInputOptions.truncating(128);
        int justOver = ModelInputs.MAX_BATCH_POSITIONS / 128 + 1;
        for (int size : new int[]{justOver, Integer.MAX_VALUE}) {
            var singles = assertThrows(IllegalArgumentException.class, () -> inputs.singles(new SizeOnlyList(size), options));
            assertEquals(TokenizerFailure.Code.LIMIT_EXCEEDED, ((TokenizerFailure) singles).code());
            assertFalse(singles instanceof ModelInputBatch.Failure);
            var pairs = assertThrows(IllegalArgumentException.class,
                    () -> inputs.pairs(new SizeOnlyList(size), new SizeOnlyList(size), options));
            assertEquals(TokenizerFailure.Code.LIMIT_EXCEEDED, ((TokenizerFailure) pairs).code());
        }
        // Mismatched sizes are refused before either list is read, whatever their sizes.
        for (int[] sizes : new int[][]{{3, 4}, {5, Integer.MAX_VALUE}, {Integer.MAX_VALUE, 5}}) {
            var mismatch = assertThrows(IllegalArgumentException.class,
                    () -> inputs.pairs(new SizeOnlyList(sizes[0]), new SizeOnlyList(sizes[1]), options));
            assertEquals(TokenizerFailure.Code.INCOMPATIBLE_OPTIONS, ((TokenizerFailure) mismatch).code());
            assertTrue(mismatch.getMessage().contains(sizes[0] + " and " + sizes[1]), mismatch.getMessage());
        }
        // Below the frame, the length is refused before the list's size is used.
        var tooShort = assertThrows(IllegalArgumentException.class,
                () -> inputs.singles(new SizeOnlyList(Integer.MAX_VALUE), ModelInputOptions.truncating(1)));
        assertEquals(TokenizerFailure.Code.INCOMPATIBLE_OPTIONS, ((TokenizerFailure) tooShort).code());
        // A list whose copy disagrees with its size is refused.
        var shifting = new ArrayList<>(List.of("a", "b")) {
            @Override public int size() { return 1; }
        };
        assertThrows(java.util.ConcurrentModificationException.class, () -> inputs.singles(shifting, options));
    }

    @Test void repeatedLongTextsAtNarrowWidthsMatchTheirIndividualCalls() throws IOException {
        ModelInputs inputs = load(template(PAIR)).modelInputs();
        String longX = words(5000, "x"), longY = words(4999, "y") + " hello";
        List<String> first = new ArrayList<>(), second = new ArrayList<>();
        for (int i = 0; i < 64; i++) {
            first.add(i % 3 == 0 ? "a" : longX);
            second.add(i % 5 == 0 ? "" : longY);
        }
        for (int width : new int[]{3, 4, 5, 8}) {
            for (var overflow : ModelInputOptions.Overflow.values()) {
                var options = new ModelInputOptions(width, overflow, false);
                if (overflow == ModelInputOptions.Overflow.REFUSE) {
                    var refused = assertThrows(ModelInputBatch.Failure.class, () -> inputs.pairs(first, second, options));
                    assertEquals(width < 4 ? 0 : 1, refused.row(), "width " + width);
                    continue;
                }
                ModelInputBatch pairs = inputs.pairs(first, second, options), singles = inputs.singles(first, options);
                for (int r = 0; r < first.size(); r++) {
                    assertEquals(inputs.pair(first.get(r), second.get(r), options), pairs.row(r), "pair row " + r);
                    assertEquals(inputs.single(first.get(r), options), singles.row(r), "single row " + r);
                }
            }
        }
    }

    @Test void lateFailuresNameTheLastRow() throws IOException {
        ModelInputs inputs = load(template(PAIR)).modelInputs();
        String longX = words(2000, "x");
        List<String> texts = new ArrayList<>(java.util.Collections.nCopies(499, longX));
        texts.add("x\udc00");
        var malformed = assertThrows(ModelInputBatch.Failure.class, () -> inputs.singles(texts, ModelInputOptions.truncating(8)));
        assertEquals(499, malformed.row());
        assertEquals(TokenizerFailure.Code.MALFORMED_INPUT, malformed.code());
        assertEquals(1, malformed.position());
        List<String> fits = new ArrayList<>(java.util.Collections.nCopies(499, "a b"));
        fits.add(words(7, "x"));
        var refused = assertThrows(ModelInputBatch.Failure.class, () -> inputs.singles(fits, ModelInputOptions.refusing(8)));
        assertEquals(499, refused.row());
        assertEquals(TokenizerFailure.Code.LIMIT_EXCEEDED, refused.code());
        assertTrue(refused.getMessage().contains("9 positions with the template exceed the length 8"), refused.getMessage());
        List<String> seconds = new ArrayList<>(java.util.Collections.nCopies(499, longX));
        seconds.add("\ud800");
        List<String> firsts = new ArrayList<>(texts.subList(0, 499));
        firsts.add("a");
        var second = assertThrows(ModelInputBatch.Failure.class,
                () -> inputs.pairs(firsts, seconds, ModelInputOptions.truncating(8)));
        assertEquals(499, second.row());
        assertTrue(second.getMessage().contains("second text"), second.getMessage());
        // The same instance gives the full result once the failing row is removed.
        assertEquals(499, inputs.singles(texts.subList(0, 499), ModelInputOptions.truncating(8)).rows());
    }

    @Test void pairsNeedAPairTemplate() throws IOException {
        ModelInputs singleOnly = load(template("null")).modelInputs();
        assertFalse(singleOnly.supportsPairs());
        for (var call : List.<org.junit.jupiter.api.function.Executable>of(
                () -> singleOnly.pair("a", "b", ModelInputOptions.truncating(8)),
                () -> singleOnly.pairs(List.of("a"), List.of("b"), ModelInputOptions.truncating(8)))) {
            var failure = assertThrows(IllegalArgumentException.class, call);
            assertEquals(TokenizerFailure.Code.UNSUPPORTED_RULE, ((TokenizerFailure) failure).code());
            assertTrue(failure.getMessage().contains("post_processor.pair"), failure.getMessage());
        }
        assertTrue(load("{\"type\":\"BertProcessing\",\"sep\":[\"[SEP]\",3],\"cls\":[\"[CLS]\",2]}").modelInputs().supportsPairs());
    }

    @Test void concurrentCallsAgree() throws Exception {
        ModelInputs inputs = load(template(PAIR)).modelInputs();
        List<String> first = new ArrayList<>(), second = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            first.add(words(i % 11, "x") + " hello");
            second.add("[PAD] " + words(i % 7, "y"));
        }
        var options = ModelInputOptions.truncating(16).withParseSpecial(true);
        ModelInputBatch expected = inputs.pairs(first, second, options);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<Boolean>> tasks = new ArrayList<>();
            for (int t = 0; t < 8; t++) {
                tasks.add(() -> {
                    for (int k = 0; k < 25; k++) {
                        if (!inputs.pairs(first, second, options).equals(expected)) return false;
                        if (!inputs.pair(first.get(k), second.get(k), options).equals(expected.row(k))) return false;
                    }
                    return true;
                });
            }
            for (Future<Boolean> f : pool.invokeAll(tasks)) assertTrue(f.get());
        } finally {
            pool.shutdown();
        }
    }
}
