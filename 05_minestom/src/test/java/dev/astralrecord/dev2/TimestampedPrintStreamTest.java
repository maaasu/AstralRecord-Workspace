package dev.astralrecord.dev2;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

public final class TimestampedPrintStreamTest {
    private static final Instant NOW = Instant.parse("2026-12-04T15:06:07.890Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String PREFIX = "[2026-12-05 00:06:07.890 JST] ";

    @Test
    public void timestampsEveryLineAndPreservesItsSeparator() throws IOException {
        var output = new ByteArrayOutputStream();
        try (var stream = new TimestampedPrintStream(output, FIXED_CLOCK)) {
            stream.printf("起動 %d%%%n", 100);
            stream.write("一行目\r\n二行目\n\n末尾".getBytes(StandardCharsets.UTF_8));
        }
        assertEquals(PREFIX + "起動 100%" + System.lineSeparator()
                + PREFIX + "一行目\r\n" + PREFIX + "二行目\n" + PREFIX + "\n" + PREFIX + "末尾",
                output.toString(StandardCharsets.UTF_8));
    }

    @Test
    public void flushAndFragmentedWritesKeepTheOriginalLineTimestamp() {
        var now = new AtomicReference<>(NOW);
        var output = new FlushCountingOutput();
        byte[] text = "字".getBytes(StandardCharsets.UTF_8);
        try (var stream = new TimestampedPrintStream(output, now::get)) {
            int flushes = output.flushes;
            stream.write(new byte[0], 0, 0);
            assertEquals(flushes + 1, output.flushes);
            flushes = output.flushes;
            stream.flush();
            assertEquals(flushes + 1, output.flushes);
            assertEquals(0, output.size());

            stream.write(text[0]);
            stream.flush();
            byte[] prefix = PREFIX.getBytes(StandardCharsets.UTF_8);
            byte[] partial = new byte[prefix.length + 1];
            System.arraycopy(prefix, 0, partial, 0, prefix.length);
            partial[prefix.length] = text[0];
            assertArrayEquals(partial, output.toByteArray());

            now.set(NOW.plusSeconds(1));
            stream.write(text, 1, text.length - 1);
            stream.write('\r');
            stream.flush();
            stream.write('\n');
            stream.print("次");
        }
        assertEquals(PREFIX + "字\r\n[2026-12-05 00:06:08.890 JST] 次",
                output.toString(StandardCharsets.UTF_8));
    }

    @Test
    public void preservesEveryStackTraceLine() {
        var trace = new IllegalStateException("起動に失敗", new IOException("原因"));
        var original = new ByteArrayOutputStream();
        var timestamped = new ByteArrayOutputStream();
        try (var plain = new PrintStream(original, true, StandardCharsets.UTF_8);
                var stream = new TimestampedPrintStream(timestamped, FIXED_CLOCK)) {
            trace.printStackTrace(plain);
            trace.printStackTrace(stream);
        }
        assertEquals(original.toString(StandardCharsets.UTF_8).lines().map(line -> PREFIX + line).toList(),
                timestamped.toString(StandardCharsets.UTF_8).lines().toList());
    }

    private static final class FlushCountingOutput extends ByteArrayOutputStream {
        private int flushes;

        @Override
        public void flush() {
            flushes++;
        }
    }
}
