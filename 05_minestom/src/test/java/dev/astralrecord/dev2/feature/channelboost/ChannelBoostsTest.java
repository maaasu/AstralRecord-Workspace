package dev.astralrecord.dev2.feature.channelboost;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParser;
import java.time.Instant;
import java.util.List;
import org.junit.Test;

public class ChannelBoostsTest {
    @Test
    public void snapshotUsesIndependentEffectsAndExpiresWithoutAnotherPoll() {
        var snapshot = ChannelBoosts.Snapshot.parse(JsonParser.parseString("""
                {
                  "eventCursor": 42,
                  "channels": [
                    {"channelId": "DEV2", "exp": {"multiplier": 1.5, "expiresAt": "2026-12-05T12:02:00Z"},
                     "drop": {"multiplier": 2, "expiresAt": "2026-12-05T12:00:00"}},
                    {"channelId": "ch1", "exp": null, "drop": null}
                  ]
                }
                """).getAsJsonObject());
        var active = snapshot.channels().get("dev2");
        assertEquals(42, snapshot.cursor());
        assertEquals(new ChannelBoosts.Rates(1.5, 2), active.rates(Instant.parse("2026-12-05T11:59:59Z")));
        assertEquals(new ChannelBoosts.Rates(1.5, 1), active.rates(Instant.parse("2026-12-05T12:00:00Z")));
        assertEquals(new ChannelBoosts.Rates(1, 1), active.rates(Instant.parse("2026-12-05T12:02:00Z")));
    }

    @Test
    public void fractionalMinuteIsRoundedUpOnlyWhileActive() {
        var expiry = Instant.parse("2026-12-05T12:00:00Z");
        var effect = new ChannelBoosts.Effect(1.5, expiry);
        assertEquals(2, effect.remainingMinutes(expiry.minusSeconds(60).minusNanos(1)));
        assertEquals(1, effect.remainingMinutes(expiry.minusSeconds(60)));
        assertEquals(1, effect.remainingMinutes(expiry.minusNanos(1)));
        assertEquals(0, effect.remainingMinutes(expiry));
    }

    @Test
    public void eventsExcludeThePreviouslyDeliveredCursor() {
        var page = JsonParser.parseString("""
                {"eventCursor": 6, "events": [
                  {"eventCursor": 6, "boostKind": "DROP", "multiplier": 2, "expiresAt": "2026-12-05T12:00:00Z"},
                  {"eventCursor": 4},
                  {"eventCursor": 5, "boostKind": "EXP", "multiplier": 1.5, "expiresAt": "2026-12-05T12:00:00Z"}
                ]}
                """).getAsJsonObject();
        assertEquals(List.of(5L, 6L), ChannelBoosts.activations(page, 4).stream()
                .map(ChannelBoosts.Activation::cursor).toList());
    }

    @Test
    public void recognizesChannelTicketsByTheirMasterEffect() {
        assertTrue(ChannelBoosts.isTicket(JsonParser.parseString("""
                {"consumable": {"effects": [{"type": "CHANNEL_SPECIAL_BOOST"}]}}
                """).getAsJsonObject()));
        assertFalse(ChannelBoosts.isTicket(JsonParser.parseString("""
                {"consumable": {"effects": [{"type": "HP_HEAL"}]}}
                """).getAsJsonObject()));
    }
}
