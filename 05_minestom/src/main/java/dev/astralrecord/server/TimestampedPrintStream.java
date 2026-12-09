package dev.astralrecord.server;

import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.InstantSource;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;

/** 標準ログの各行に、その行の最初の出力時刻を付ける。 */
final class TimestampedPrintStream extends PrintStream {
    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSS", Locale.ROOT)
                    .withZone(ZoneId.of("Asia/Tokyo"));

    private final InstantSource clock;
    private final byte[] singleByte = new byte[1];
    private boolean lineStart = true;

    TimestampedPrintStream(OutputStream destination, InstantSource clock) {
        super(destination, true, StandardCharsets.UTF_8);
        this.clock = clock;
    }

    static void install() {
        InstantSource clock = InstantSource.system();
        if (!(System.out instanceof TimestampedPrintStream)) {
            System.setOut(new TimestampedPrintStream(System.out, clock));
        }
        if (!(System.err instanceof TimestampedPrintStream)) {
            System.setErr(new TimestampedPrintStream(System.err, clock));
        }
    }

    @Override
    public synchronized void write(int value) {
        if (lineStart) {
            singleByte[0] = (byte) value;
            write(singleByte, 0, 1);
        } else {
            super.write(value);
            lineStart = (byte) value == '\n';
        }
    }

    @Override
    public synchronized void write(byte[] bytes, int offset, int length) {
        Objects.checkFromIndexSize(offset, length, bytes.length);
        if (length == 0) {
            super.write(bytes, offset, length);
            return;
        }
        int end = offset + length;
        // UTF-8の本文はそのまま転送し、LFで次の行へ進む。CRLFのCRも元の出力に残す。
        while (offset < end) {
            int next = offset + 1;
            while (next < end && bytes[next - 1] != '\n') {
                next++;
            }
            int size = next - offset;
            if (lineStart) {
                String timestamp = "[" + TIMESTAMP.format(clock.instant()) + " JST] ";
                byte[] prefix = timestamp.getBytes(StandardCharsets.US_ASCII);
                byte[] prefixed = Arrays.copyOf(prefix, prefix.length + size);
                System.arraycopy(bytes, offset, prefixed, prefix.length, size);
                super.write(prefixed, 0, prefixed.length);
            } else {
                super.write(bytes, offset, size);
            }
            lineStart = bytes[next - 1] == '\n';
            offset = next;
        }
    }
}
