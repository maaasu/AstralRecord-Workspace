package dev.astralrecord.server.feature.player.hud;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import net.minestom.server.entity.Player;

/** Quest panel updates over the existing verified proxy route; no Java HUD glyphs. */
public final class BedrockQuestPanel {
    private static final String TYPE = "bedrock_quest_hud_v2";
    private static final String CLEAR = " ";
    private static final long HEARTBEAT_NANOS = 2_000_000_000L;

    @FunctionalInterface
    public interface Sender { boolean send(Player player, byte[] payload); }

    public static final class State {
        private String last;
        private long sentAt;
    }

    private final Predicate<Player> ready;
    private final Function<Player, String> rows;
    private final Sender sender;
    private final LongSupplier clock;

    public BedrockQuestPanel(Predicate<Player> ready, Function<Player, String> rows) {
        this(ready, rows, (player, payload) -> {
            player.sendPluginMessage(BedrockLocationClockReadiness.CHANNEL, payload);
            return true;
        }, System::nanoTime);
    }

    public BedrockQuestPanel(Predicate<Player> ready, Function<Player, String> rows, Sender sender, LongSupplier clock) {
        this.ready = ready;
        this.rows = rows;
        this.sender = sender;
        this.clock = clock;
    }

    public boolean ready(Player player) { return ready.test(player); }

    /** Returns true only if the requested nonempty panel is already sent on this connection. */
    public boolean update(Player player, State state, boolean visible) {
        if (!ready(player)) {
            state.last = null;
            return false;
        }
        String text = visible ? rows.apply(player) : CLEAR;
        if (text == null || text.isBlank()) text = CLEAR;
        long now = clock.getAsLong();
        boolean heartbeat = !CLEAR.equals(text) && now - state.sentAt >= HEARTBEAT_NANOS;
        if ((!text.equals(state.last) || heartbeat) && send(player, text)) {
            state.last = text;
            state.sentAt = now;
        }
        return !CLEAR.equals(text) && text.equals(state.last);
    }

    public void clear(Player player, State state) {
        if (state.last != null && !CLEAR.equals(state.last) && ready(player)) send(player, CLEAR);
        state.last = null;
    }

    private boolean send(Player player, String text) {
        try {
            return sender.send(player, encode(text));
        } catch (IOException | RuntimeException failed) {
            return false; // keep the existing display and retry without hiding the ordinary fallback
        }
    }

    public static byte[] encode(String text) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(bytes)) {
            output.writeUTF(TYPE);
            output.writeUTF(text);
        }
        return bytes.toByteArray();
    }
}
