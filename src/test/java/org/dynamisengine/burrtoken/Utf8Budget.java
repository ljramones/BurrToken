package org.dynamisengine.burrtoken;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Test-only 2.0 design trial. Each optional slice includes its own separators.
 * The caller supplies stable bytes in priority order and owns all template decisions.
 */
final class Utf8Budget {
    record Slice(byte[] bytes, int offset, int length) {
        Slice {
            Objects.checkFromIndexSize(offset, length, bytes.length);
        }
    }

    record Report(String definitionId, int baseTokens, List<Integer> selected,
                  List<Integer> deltas, int inputTokens, int remaining) {}

    static Report plan(Tokenizer tokenizer, Slice prefix, List<Slice> evidence, Slice suffix,
                       int context, int reserve, EncodeOptions options) {
        if (reserve < 0 || context < reserve || options.skipMissingBytes() || options.parseSpecial())
            throw new IllegalArgumentException("Require lossless literal input and a valid reserve");
        int limit = context - reserve;
        var encoder = tokenizer.newEncoder();
        try {
            var pieces = new ArrayList<Slice>();
            pieces.add(prefix);
            pieces.addAll(evidence);
            pieces.add(suffix);
            // Reject split scalars even if adjacent slices would repair them.
            for (var p : pieces)
                encoder.encodeUtf8(p.bytes, p.offset, p.length, new EncodeOptions(false, false));
            var chosen = new ArrayList<Integer>();
            var deltas = new ArrayList<Integer>();
            var accepted = new ByteArrayOutputStream();
            accepted.write(prefix.bytes, prefix.offset, prefix.length);
            int base = count(encoder, accepted, suffix, options);
            if (base > limit) throw new IllegalArgumentException("Required input exceeds budget");
            int total = base;
            for (int i = 0; i < evidence.size(); i++) {
                var trial = new ByteArrayOutputStream();
                trial.writeBytes(accepted.toByteArray());
                var p = evidence.get(i);
                trial.write(p.bytes, p.offset, p.length);
                int next = count(encoder, trial, suffix, options);
                if (next <= limit) {
                    chosen.add(i);
                    deltas.add(next - total);
                    total = next;
                    accepted = trial;
                }
            }
            return new Report(tokenizer.definitionId(), base, List.copyOf(chosen),
                    List.copyOf(deltas), total, limit - total);
        } finally {
            encoder.clear();
        }
    }

    private static int count(TokenEncoder encoder, ByteArrayOutputStream prefix, Slice suffix,
                             EncodeOptions options) {
        byte[] bytes = java.util.Arrays.copyOf(prefix.toByteArray(), Math.addExact(prefix.size(), suffix.length));
        System.arraycopy(suffix.bytes, suffix.offset, bytes, prefix.size(), suffix.length);
        return encoder.encodeUtf8(bytes, 0, bytes.length, options).length;
    }
}
