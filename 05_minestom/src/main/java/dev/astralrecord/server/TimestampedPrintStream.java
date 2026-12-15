package dev.astralrecord.server;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.InstantSource;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;

/** 標準ログの各行に、その行の最初の出力時刻とANSIカラーを付ける。 */
final class TimestampedPrintStream extends PrintStream {
    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSS", Locale.ROOT)
                    .withZone(ZoneId.of("Asia/Tokyo"));
    private static final byte[] ANSI_RESET = "\u001b[0m".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] ANSI_TIMESTAMP = "\u001b[90m".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] ANSI_TAG = "\u001b[36m".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] ANSI_INFO_MSG = "\u001b[97m".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] ANSI_WARN = "\u001b[33m".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] ANSI_ERROR = "\u001b[31m".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] WARNING_MARKER = "WARNING".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] JP_WARNING_MARKER = "[警告]".getBytes(StandardCharsets.UTF_8);

    private final InstantSource clock;
    private final boolean errorChannel;
    private final byte[] singleByte = new byte[1];
    private boolean lineStart = true;
    private boolean resetAtLineEnd = false;

    TimestampedPrintStream(OutputStream destination, InstantSource clock) {
        this(destination, clock, false);
    }

    TimestampedPrintStream(OutputStream destination, InstantSource clock, boolean errorChannel) {
        super(destination, true, StandardCharsets.UTF_8);
        this.clock = clock;
        this.errorChannel = errorChannel;
    }

    static void install() {
        InstantSource clock = InstantSource.system();
        if (!(System.out instanceof TimestampedPrintStream)) {
            System.setOut(new TimestampedPrintStream(System.out, clock, false));
        }
        if (!(System.err instanceof TimestampedPrintStream)) {
            System.setErr(new TimestampedPrintStream(System.err, clock, true));
        }
    }

    @Override
    public synchronized void write(int value) {
        if (lineStart) {
            singleByte[0] = (byte) value;
            write(singleByte, 0, 1);
        } else if ((byte) value == '\n') {
            if (resetAtLineEnd) {
                super.write(ANSI_RESET, 0, ANSI_RESET.length);
                resetAtLineEnd = false;
            }
            super.write(value);
            lineStart = true;
        } else {
            super.write(value);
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
            boolean endsWithLf = bytes[next - 1] == '\n';
            int contentSize = size;
            if (endsWithLf) {
                contentSize = (size >= 2 && bytes[next - 2] == '\r') ? size - 2 : size - 1;
            }
            if (lineStart) {
                writeLineStart(bytes, offset, size, contentSize, endsWithLf);
            } else {
                writeLineContinuation(bytes, offset, size, contentSize, endsWithLf);
            }
            lineStart = endsWithLf;
            offset = next;
        }
    }

    private void writeLineStart(byte[] bytes, int offset, int size, int contentSize, boolean endsWithLf) {
        String timestamp = "[" + TIMESTAMP.format(clock.instant()) + " JST] ";
        byte[] tsBytes = timestamp.getBytes(StandardCharsets.US_ASCII);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(ANSI_TIMESTAMP.length + tsBytes.length + ANSI_RESET.length + size + 24);
        buffer.writeBytes(ANSI_TIMESTAMP);
        buffer.writeBytes(tsBytes);
        buffer.writeBytes(ANSI_RESET);

        boolean hasAnsi = containsAnsiEscape(bytes, offset, contentSize);
        if (!hasAnsi && contentSize > 0) {
            if (errorChannel) {
                byte[] color = isWarningLine(bytes, offset, contentSize) ? ANSI_WARN : ANSI_ERROR;
                buffer.writeBytes(color);
                buffer.write(bytes, offset, contentSize);
                if (endsWithLf) {
                    buffer.writeBytes(ANSI_RESET);
                } else {
                    resetAtLineEnd = true;
                }
            } else {
                int tagEnd = findLeadingTagEnd(bytes, offset, contentSize);
                if (tagEnd > 0) {
                    buffer.writeBytes(ANSI_TAG);
                    buffer.write(bytes, offset, tagEnd);
                    buffer.writeBytes(ANSI_RESET);
                    int restOffset = offset + tagEnd;
                    int restLength = contentSize - tagEnd;
                    if (restLength > 0) {
                        buffer.writeBytes(ANSI_INFO_MSG);
                        buffer.write(bytes, restOffset, restLength);
                        if (endsWithLf) {
                            buffer.writeBytes(ANSI_RESET);
                        } else {
                            resetAtLineEnd = true;
                        }
                    }
                } else {
                    buffer.write(bytes, offset, contentSize);
                }
            }
        } else {
            buffer.write(bytes, offset, contentSize);
        }

        if (endsWithLf) {
            buffer.write(bytes, offset + contentSize, size - contentSize);
        }
        byte[] out = buffer.toByteArray();
        super.write(out, 0, out.length);
    }

    private void writeLineContinuation(byte[] bytes, int offset, int size, int contentSize, boolean endsWithLf) {
        if (!resetAtLineEnd || !endsWithLf) {
            super.write(bytes, offset, size);
            return;
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(size + ANSI_RESET.length);
        buffer.write(bytes, offset, contentSize);
        buffer.writeBytes(ANSI_RESET);
        buffer.write(bytes, offset + contentSize, size - contentSize);
        resetAtLineEnd = false;
        byte[] out = buffer.toByteArray();
        super.write(out, 0, out.length);
    }

    private static boolean containsAnsiEscape(byte[] bytes, int offset, int length) {
        int limit = offset + length - 1;
        for (int i = offset; i < limit; i++) {
            if (bytes[i] == 0x1B && bytes[i + 1] == '[') return true;
        }
        return false;
    }

    private static boolean isWarningLine(byte[] bytes, int offset, int length) {
        return containsBytes(bytes, offset, length, WARNING_MARKER)
                || containsBytes(bytes, offset, length, JP_WARNING_MARKER);
    }

    private static int findLeadingTagEnd(byte[] bytes, int offset, int length) {
        if (length < 3 || bytes[offset] != '[') return -1;
        int limit = Math.min(length, 48);
        for (int i = 1; i < limit; i++) {
            byte b = bytes[offset + i];
            if (b == ']') return i + 1;
            if (b == '\r' || b == '\n') return -1;
        }
        return -1;
    }

    private static boolean containsBytes(byte[] haystack, int offset, int length, byte[] needle) {
        if (needle.length == 0 || length < needle.length) return false;
        int maxStart = offset + length - needle.length;
        for (int i = offset; i <= maxStart; i++) {
            boolean match = true;
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    match = false;
                    break;
                }
            }
            if (match) return true;
        }
        return false;
    }
}
