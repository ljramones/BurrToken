package org.dynamisengine.burrtoken;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class GgufTokenizerTest {
    @TempDir Path dir;
    private final ByteBuffer buf = ByteBuffer.allocate(65536).order(ByteOrder.LITTLE_ENDIAN);
    private int fields;

    private void header(int version) {
        fields = 0;
        buf.clear().put("GGUF".getBytes(UTF_8)).putInt(version).putLong(0).putLong(0);
    }

    private void text(String value) {
        byte[] bytes = value.getBytes(UTF_8);
        buf.putLong(bytes.length).put(bytes);
    }

    private ByteBuffer field(String name, int tag) {
        fields++;
        text(name.contains(".") ? name : "tokenizer.ggml." + name);
        return buf.putInt(tag);
    }

    private void strings(String name, String... values) {
        field(name, 9).putInt(8).putLong(values.length);
        for (String value : values) text(value);
    }

    private void vocabulary(String model, String[] tokens, int[] types, int bos, int eos) {
        field("model", 8);
        text(model);
        field("token_type", 9).putInt(5).putLong(types.length);
        for (int type : types) buf.putInt(type);
        field("bos_token_id", 4).putInt(bos);
        field("eos_token_id", 4).putInt(eos);
        strings("tokens", tokens);
    }

    private TokenizerDefinition bpe(int version, String pre) {
        header(version);
        var def = ProfileTest.definition(pre, Map.of("add_bos_token", false), false);
        strings("general.tags", "one", "two");
        field("tokenizer.chat_template", 8);
        text("ignored");
        field("other.data", 9).putInt(12).putLong(2).putDouble(1).putDouble(2);
        strings("merges", def.merges());
        vocabulary("gpt2", def.vocabulary(), def.tokenTypes(), def.bos(), def.eos());
        field("add_bos_token", 7).put((byte) 0);
        field("pre", 8);
        text(pre);
        return def;
    }

    private Path file() throws IOException {
        buf.putLong(16, fields);
        return Files.write(dir.resolve("unrelated-name.bin"), Arrays.copyOf(buf.array(), buf.position()));
    }

    @Test void matchesManualDefinitionsAndUtf8() throws IOException {
        for (String pre : List.of("qwen2", "gpt-2", "gpt-4o", "smollm")) {
            for (int version : List.of(2, 3)) {
                var expected = Tokenizer.prepare(bpe(version, pre));
                var actual = GgufTokenizer.load(file());
                assertEquals(expected.definitionId(), actual.definitionId());
                var options = new EncodeOptions(false, true);
                String text = " the 🌊<tool>12";
                byte[] bytes = text.getBytes(UTF_8);
                assertArrayEquals(expected.encode(text, options), actual.encodeUtf8(bytes, 0, bytes.length, options));
            }
        }
    }

    @Test void surveyDefinitionsRequireOptInAndExactPins() throws IOException {
        var base = ProfileTest.definition("gpt-2", Map.of(), false);
        for (String pre : List.of("deepseek-llm", "deepseek-coder", "qwen35", "mpt", "refact", "falcon",
                "starcoder", "command-r")) {
            header(3);
            vocabulary("gpt2", base.vocabulary(), base.tokenTypes(), base.bos(), base.eos());
            strings("merges", base.merges());
            field("pre", 8);
            text(pre);
            var path = file();
            assertThrows(InvalidArgument.class, () -> Tokenizer.load(path));
            assertThrows(IOException.class, () -> Tokenizer.loadExperimental(path));
            boolean clean = List.of("mpt", "refact", "falcon", "starcoder").contains(pre);
            var expected = Tokenizer.prepare(TokenizerDefinition.experimentalBpe(pre, Map.of("clean_spaces", clean),
                    base.vocabulary(), base.tokenTypes(), base.merges(), base.bos(), base.eos()));
            if (pre.equals("command-r")) {
                assertThrows(IOException.class, () -> Tokenizer.loadExperimental(path, expected.definitionId()));
                continue;
            }
            var actual = Tokenizer.loadExperimental(path, expected.definitionId());
            assertEquals(Tokenizer.EncoderPath.REFERENCE, actual.encoderPath());
            assertEquals(Tokenizer.Utf8Path.DECODE_TO_STRING, actual.utf8Path(new EncodeOptions(false, true)));
            assertThrows(InvalidArgument.class, () -> Tokenizer.loadExperimental(path, "wrong"));
            field("clean_spaces", 7).put((byte) (clean ? 0 : 1));
            assertThrows(IOException.class, () -> Tokenizer.loadExperimental(file(), expected.definitionId()));
        }
    }

    @Test void packedMergesDoNotImplyDirectByteInput() {
        var tokenizer = Tokenizer.prepare(ProfileTest.definition("gpt-2", Map.of(), false));
        assertNotEquals(Tokenizer.EncoderPath.REFERENCE, tokenizer.encoderPath());
        for (boolean parse : List.of(false, true))
            assertEquals(Tokenizer.Utf8Path.DECODE_TO_STRING, tokenizer.utf8Path(new EncodeOptions(false, parse)));
    }

    @Test void stopsAfterMetadataAndClosesFile() throws IOException {
        String pin = Tokenizer.prepare(bpe(3, "gpt-2")).definitionId();
        Path path = file();
        try (var sparse = new RandomAccessFile(path.toFile(), "rw")) {
            sparse.setLength(3L << 30);
        }
        assertEquals(pin, GgufTokenizer.load(path, pin).definitionId());
        assertEquals(pin, Tokenizer.load(path, pin).definitionId());
        Files.move(path, dir.resolve("model.gguf"));
        assertEquals(pin, Tokenizer.load(dir).definitionId());
        Files.delete(dir.resolve("model.gguf"));
    }

    @Test void wrongPinAndUnknownProfileFail() throws IOException {
        bpe(3, "qwen2");
        var failure = assertThrows(InvalidArgument.class, () -> GgufTokenizer.load(file(), "wrong"));
        assertEquals(TokenizerFailure.Code.IDENTITY_MISMATCH, failure.code());
        buf.position(buf.position() - 5).put("other".getBytes(UTF_8));
        assertEquals(TokenizerFailure.Code.UNSUPPORTED_RULE,
                assertThrows(InvalidArgument.class, () -> GgufTokenizer.load(file())).code());
    }

    @Test void rejectsUnsupportedHeadersAndLengths() {
        for (int version : List.of(1, 4, Integer.reverseBytes(3))) {
            header(version);
            assertThrows(IOException.class, () -> GgufTokenizer.load(file()));
        }
        header(3);
        buf.putInt(0, 0);
        assertThrows(IOException.class, () -> GgufTokenizer.load(file()));
        for (long size : new long[]{-1, 1L << 32, Long.MAX_VALUE}) {
            header(3);
            field("tokens", 9).putInt(8).putLong(size);
            assertThrows(IOException.class, () -> GgufTokenizer.load(file()));
        }
    }

    @Test void rejectsMalformedTextAndTruncationIncludingSkippedData() {
        bpe(3, "gpt-2");
        buf.put(buf.position() - 1, (byte) 0xff);
        assertThrows(IOException.class, () -> GgufTokenizer.load(file()));
        bpe(3, "gpt-2");
        buf.position(buf.position() - 1);
        assertThrows(IOException.class, () -> GgufTokenizer.load(file()));
        bpe(3, "gpt-2");
        field("other.truncated", 8).putLong(10);
        assertThrows(IOException.class, () -> GgufTokenizer.load(file()));
    }

    @Test void rejectsDuplicateAndIncompatibleFields() {
        bpe(3, "smollm");
        field("eos_token_id", 4).putInt(1);
        assertThrows(IOException.class, () -> GgufTokenizer.load(file()));
        bpe(3, "smollm");
        field("scores", 9).putInt(5).putLong(0);
        assertThrows(IOException.class, () -> GgufTokenizer.load(file()));
        bpe(3, "smollm");
        field("add_space_prefix", 7).put((byte) 2);
        assertThrows(IOException.class, () -> GgufTokenizer.load(file()));
        bpe(3, "smollm");
        field("padding_token_id", 4).putInt(-1);
        assertThrows(IOException.class, () -> GgufTokenizer.load(file()));
        bpe(3, "smollm");
        field("precompiled_charsmap", 9).putInt(0).putLong(1).put((byte) 0);
        assertThrows(IOException.class, () -> GgufTokenizer.load(file()));
    }

    @Test void wordPieceRequiresOptInAndIndependentPinAndConsistentControls() throws IOException {
        header(3);
        String[] tokens = {"[PAD]", "[UNK]", "[CLS]", "[SEP]", "[MASK]", "▁hello"};
        int[] types = {3, 3, 3, 3, 3, 1};
        vocabulary("bert", tokens, types, 2, 3);
        field("padding_token_id", 4).putInt(0);
        field("unknown_token_id", 4).putInt(1);
        field("seperator_token_id", 4).putInt(3);
        String pin = Tokenizer.prepare(TokenizerDefinition.experimentalWordPiece(tokens, types, 2, 3, 1, 0))
                .definitionId();
        assertThrows(IOException.class, () -> GgufTokenizer.load(file()));
        assertThrows(IOException.class, () -> GgufTokenizer.loadExperimental(file()));
        var t = Tokenizer.loadExperimental(file(), pin);
        assertArrayEquals(new int[]{5}, t.encode("Hello", new EncodeOptions(false, false)));
        field("separator_token_id", 4).putInt(2);
        assertThrows(IOException.class, () -> GgufTokenizer.loadExperimental(file(), pin));
    }
}
