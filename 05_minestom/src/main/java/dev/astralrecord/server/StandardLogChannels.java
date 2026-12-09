package dev.astralrecord.server;

import java.io.PrintStream;
import java.util.logging.ConsoleHandler;
import java.util.logging.ErrorManager;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogManager;
import java.util.logging.LogRecord;

/** 標準設定の通常ログはstdout、警告とエラーはstderrに残す。 */
final class StandardLogChannels {
    private StandardLogChannels() {}

    static void install() {
        if (System.getProperty("java.util.logging.config.file") != null
                || System.getProperty("java.util.logging.config.class") != null) return;
        var root = LogManager.getLogManager().getLogger("");
        if (root == null) return;
        for (var existing : root.getHandlers()) {
            if (existing.getClass() != ConsoleHandler.class) continue;
            var replacement = new ChannelHandler(existing, System.out, System.err);
            root.removeHandler(existing);
            existing.close();
            root.addHandler(replacement);
        }
    }

    static final class ChannelHandler extends Handler {
        private final PrintStream normal;
        private final PrintStream diagnostics;

        ChannelHandler(Handler previous, PrintStream normal, PrintStream diagnostics) {
            this.normal = normal;
            this.diagnostics = diagnostics;
            setLevel(previous.getLevel());
            setFilter(previous.getFilter());
            setFormatter(previous.getFormatter());
            setErrorManager(previous.getErrorManager());
        }

        @Override public void publish(LogRecord entry) {
            if (entry == null || !isLoggable(entry)) return;
            try {
                var channel = entry.getLevel().intValue() >= Level.WARNING.intValue() ? diagnostics : normal;
                channel.print(getFormatter().format(entry));
            } catch (RuntimeException failure) {
                reportError("Could not format log entry", failure, ErrorManager.FORMAT_FAILURE);
            }
        }

        @Override public void flush() {
            normal.flush();
            diagnostics.flush();
        }

        @Override public void close() { flush(); }
    }
}
