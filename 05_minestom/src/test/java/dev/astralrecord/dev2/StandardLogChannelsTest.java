package dev.astralrecord.dev2;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.logging.ConsoleHandler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import org.junit.Test;

public class StandardLogChannelsTest {
    @Test public void routesInformationToUsualOutputAndRetainsDiagnosticSeverityAndCause() {
        var normal = new ByteArrayOutputStream();
        var diagnostics = new ByteArrayOutputStream();
        var previous = new ConsoleHandler();
        previous.setLevel(Level.INFO);
        var logs = new StandardLogChannels.ChannelHandler(previous,
                new PrintStream(normal, false, StandardCharsets.UTF_8),
                new PrintStream(diagnostics, false, StandardCharsets.UTF_8));
        var failure = new LogRecord(Level.SEVERE, "fixture severity");
        failure.setThrown(new IllegalStateException("fixture cause"));
        logs.publish(new LogRecord(Level.FINE, "filtered record"));
        logs.publish(new LogRecord(Level.INFO, "normal startup"));
        logs.publish(new LogRecord(Level.WARNING, "fixture warning"));
        logs.publish(failure);
        logs.flush();
        var out = normal.toString(StandardCharsets.UTF_8);
        var err = diagnostics.toString(StandardCharsets.UTF_8);
        assertTrue(out.contains("normal startup"));
        assertFalse(out.contains("fixture warning"));
        assertFalse(out.contains("filtered record"));
        assertFalse(err.contains("normal startup"));
        assertTrue(err.contains("fixture warning"));
        assertTrue(err.contains("fixture severity"));
        assertTrue(err.contains("fixture cause"));
        logs.close();
    }
}
