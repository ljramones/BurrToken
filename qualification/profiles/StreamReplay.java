package org.dynamisengine.burrtoken;

import java.nio.file.Path;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Constrained-heap correctness check with invented documents. No throughput measurement. */
public final class StreamReplay {
    public static void main(String[] args) throws Exception {
        var tokenizer = Tokenizer.load(Path.of(args[0]));
        var options = new EncodeOptions(false, false);
        int documents = 8192, window = 32;
        byte[] sample = "hello a ".repeat(1024).getBytes(UTF_8);
        int expected = tokenizer.countUtf8(sample, 0, sample.length, options);
        var produced = new AtomicInteger();
        var consumed = new AtomicInteger();
        Iterable<byte[]> source = () -> new Iterator<>() {
            public boolean hasNext() { return produced.get() < documents; }
            public byte[] next() {
                if (!hasNext()) throw new NoSuchElementException();
                if (produced.incrementAndGet() - consumed.get() > window)
                    throw new AssertionError("Source read ahead");
                return sample.clone();
            }
        };
        long delivered = tokenizer.batch().stream(window, sample.length).countUtf8(source, options, (first, counts) -> {
            if (first != consumed.get() || counts.length != window) throw new AssertionError("Wrong window");
            for (int count : counts) if (count != expected) throw new AssertionError("Wrong count");
            consumed.addAndGet(counts.length);
            return true;
        });
        if (delivered != documents || consumed.get() != documents) throw new AssertionError("Incomplete stream");
        System.out.println("documents=" + delivered + " inputBytes=" + delivered * sample.length + " window=" + window);
    }
}
