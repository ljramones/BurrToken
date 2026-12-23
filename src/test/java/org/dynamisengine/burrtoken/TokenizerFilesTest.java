package org.dynamisengine.burrtoken;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class TokenizerFilesTest {
    @TempDir Path dir;
    private static final EncodeOptions PLAIN = new EncodeOptions(false, false);
    private static final String BYTE = """
            {"version":"1.0","pre_tokenizer":{"type":"ByteLevel","add_prefix_space":false,"use_regex":true},
             "decoder":{"type":"ByteLevel"},"model":{"type":"BPE","vocab":{"a":0,"b":1,"ab":2},
             "merges":[["a","b"]]}}
            """;

    private Path write(String data) throws IOException {
        return Files.writeString(dir.resolve("tokenizer.json"), data);
    }

    private static String special(int id, String content) {
        return """
                {"id":%d,"content":"%s","special":true,"normalized":false,
                 "single_word":false,"lstrip":false,"rstrip":false}
                """.formatted(id, content);
    }

    private static String bert() {
        return """
                {"version":"1.0","added_tokens":[%s,%s,%s,%s],
                 "normalizer":{"type":"BertNormalizer","clean_text":true,"lowercase":true,
                  "handle_chinese_chars":true,"strip_accents":null},
                 "pre_tokenizer":{"type":"BertPreTokenizer"},
                 "post_processor":{"type":"BertProcessing","cls":["[CLS]",2],"sep":["[SEP]",3]},
                 "decoder":{"type":"WordPiece","prefix":"##","cleanup":true},
                 "model":{"type":"WordPiece","max_input_chars_per_word":100,"unk_token":"[UNK]",
                  "continuing_subword_prefix":"##","vocab":{"[PAD]":0,"[UNK]":1,"[CLS]":2,"[SEP]":3,
                  "cafe":4,"##s":5,"a":6,"##a":7}}}
                """.formatted(special(0, "[PAD]"), special(1, "[UNK]"), special(2, "[CLS]"), special(3, "[SEP]"));
    }

    @Test void discoversAndPinsEitherMergeRepresentation() throws IOException {
        write(BYTE);
        Files.writeString(dir.resolve("config.json"), "ignored");
        var t = Tokenizer.load(dir);
        assertArrayEquals(new int[]{2, 0}, t.encode("aba", PLAIN));
        var path = write("\ufeff " + BYTE.replace("[\"a\",\"b\"]", "\"a b\""));
        var p = Tokenizer.load(Files.move(path, dir.resolve("misleading.gguf")), t.definitionId());
        assertEquals(2, p.countUtf8("aba".getBytes(UTF_8), 0, 3, PLAIN));
        assertEquals(TokenizerFailure.Code.IDENTITY_MISMATCH,
                assertThrows(InvalidArgument.class, () -> Tokenizer.load(dir, "wrong")).code());
        assertThrows(InvalidArgument.class, () -> p.encode("a", EncodeOptions.RAW));
        assertThrows(InvalidArgument.class, () -> p.count("a", EncodeOptions.RAW));
    }

    @Test void directoriesRequireOneCandidate() throws IOException {
        assertThrows(IOException.class, () -> Tokenizer.load(dir));
        var file = write(BYTE);
        Files.writeString(dir.resolve("other.gguf"), "GGUF");
        assertThrows(IOException.class, () -> Tokenizer.load(dir));
        assertEquals(1, Tokenizer.load(file).count("ab", PLAIN));
        Files.delete(file);
        assertThrows(IOException.class, () -> Tokenizer.load(dir));
        Files.writeString(dir.resolve("another.GGUF"), BYTE);
        assertThrows(IOException.class, () -> Tokenizer.load(dir));
    }

    @Test void rejectsBadJsonAndInvalidUtf8() throws IOException {
        for (String bad : new String[]{BYTE + "true", BYTE.replace("\"a\":0", "\"a\":0,\"\\u0061\":0"),
                BYTE.replace("\"a\":0", "\"\\ud800\":0"), BYTE.replace(":0", ":01"), BYTE.replace(":0", ":0.1"),
                BYTE.replace(":0", ":9"), BYTE.replace(":0", ":1"), BYTE.replace(":0", ":1e+"),
                "[".repeat(34) + "]".repeat(34), "{\"private\":null,\"private\":2}", "{"}) {
            assertThrows(IOException.class, () -> Tokenizer.load(write(bad)));
        }
        var path = Files.write(dir.resolve("tokenizer.json"), new byte[]{'{', '"', (byte) 0xff});
        assertThrows(IOException.class, () -> Tokenizer.load(path));
    }

    @Test void rejectsUnsupportedPipelines() {
        for (String bad : new String[]{BYTE.replace("false", "true"), BYTE.replace("BPE", "custom"),
                BYTE.replace("\"model\":", "\"normalizer\":{\"type\":\"NFC\"},\"model\":"),
                BYTE.replace("\"model\":", "\"truncation\":{},\"model\":"),
                BYTE.replace("\"merges\":", "\"byte_fallback\":true,\"merges\":"),
                bert().replace("\"lowercase\":true", "\"lowercase\":false"),
                bert().replace("\"rstrip\":false", "\"rstrip\":true"),
                bert().replace("\"[SEP]\",3", "\"[SEP]\",2")}) {
            assertThrows(IOException.class, () -> {
                if (bad.contains("WordPiece")) Tokenizer.loadExperimental(write(bad));
                else Tokenizer.load(write(bad));
            });
        }
    }

    @Test void explicitSpecialHandlingAndAppendedIds() throws IOException {
        var json = BYTE.replace("\"model\":", "\"added_tokens\":[" + special(3, "<tag>") + "],\"model\":");
        var t = Tokenizer.load(write(json));
        assertArrayEquals(new int[]{2, 3}, t.encode("ab<tag>", new EncodeOptions(false, true)));
        assertThrows(IOException.class, () -> Tokenizer.load(write(json.replace("\"id\":3", "\"id\":1"))));
        assertThrows(IOException.class, () -> Tokenizer.load(write(json.replace("\"id\":3", "\"id\":8"))));
    }

    @Test void wordPieceUsesUncasedNormalizationAndWordLimit() throws IOException {
        var path = write(bert());
        assertThrows(IOException.class, () -> Tokenizer.load(path));
        var t = Tokenizer.loadExperimental(dir);
        assertArrayEquals(new int[]{2, 4, 5, 1, 3}, t.encode("CAFÉS xx[SEP]", new EncodeOptions(true, true)));
        assertEquals(100, t.count("a".repeat(100), PLAIN));
        assertArrayEquals(new int[]{1}, t.encode("a".repeat(101), PLAIN));
        assertEquals(1, Tokenizer.loadExperimental(path, t.definitionId()).count("a".repeat(101), PLAIN));
    }

    @Test void unigramPreservesRepeatedAndTrailingMetaspaces() throws IOException {
        String meta = """
                {"type":"Metaspace","replacement":"▁","prepend_scheme":"always","split":true}
                """;
        String json = """
                {"version":"1.0","added_tokens":[%s,%s,%s],"pre_tokenizer":%s,"decoder":%s,
                 "model":{"type":"Unigram","unk_id":0,"byte_fallback":false,
                 "vocab":[["<unk>",0],["<s>",0],["</s>",0],["▁",-1],["a",-2.0],["▁a",-1e0]]}}
                """.formatted(special(0, "<unk>"), special(1, "<s>"), special(2, "</s>"), meta, meta);
        var t = Tokenizer.loadExperimental(write(json));
        assertArrayEquals(new int[]{5, 3, 5, 3}, t.encode("a  a ", PLAIN));
        assertArrayEquals(new int[]{3, 0}, t.encode("🌊🌊", PLAIN));
        assertEquals(0, t.count("", PLAIN));
        assertThrows(IOException.class, () -> Tokenizer.loadExperimental(write(json.replace("always", "never"))));
    }
}
