package dev.astralrecord.dev2.feature.channelboost;

import static org.junit.Assert.assertEquals;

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
    @Test public void newAnnouncementsOnlyMatchTheConfiguredServerIdentity() {
        var page = JsonParser.parseString("""
                {"events":[
                  {"eventCursor":5,"channelId":"DEV2","boostKind":"EXP","multiplier":1.5,"expiresAt":"2026-12-05T12:00:00Z"},
                  {"eventCursor":6,"channelId":"obsolete","boostKind":"DROP","multiplier":5,"expiresAt":"2026-12-05T12:00:00Z"},
                  {"eventCursor":7,"channelId":"dEv2","boostKind":"EXP","multiplier":2,"expiresAt":"2026-12-05T12:00:00Z"}
                ]}
                """).getAsJsonObject();
        assertEquals(List.of(5L, 7L), ChannelBoosts.forServer(ChannelBoosts.activations(page, 4), "dev2")
                .stream().map(ChannelBoosts.Activation::cursor).toList());
    }
    @Test public void nextLegacyWindowTakesEffectAtExpiryWithoutAnApiPoll() {
        var row = JsonParser.parseString("""
                {"channelId":"dev2","exp":{"multiplier":2,"expiresAt":"2026-12-05T12:00:00Z"},
                 "expWindows":[{"multiplier":2,"expiresAt":"2026-12-05T12:00:00Z"},
                  {"multiplier":1.5,"expiresAt":"2026-12-05T12:02:00Z"}],
                 "dropWindows":[{"multiplier":1.2,"expiresAt":"2026-12-05T12:01:00Z"}]}
                """).getAsJsonObject();
        var server = ChannelBoosts.Channel.parse(row);
        assertEquals(new ChannelBoosts.Rates(2, 1.2), server.rates(Instant.parse("2026-12-05T11:59:59Z")));
        assertEquals(new ChannelBoosts.Rates(1.5, 1.2), server.rates(Instant.parse("2026-12-05T12:00:00Z")));
        assertEquals(Instant.parse("2026-12-05T12:02:00Z"), server.currentExp(Instant.parse("2026-12-05T12:00:00Z")).expires());
        assertEquals(new ChannelBoosts.Rates(1.5, 1), server.rates(Instant.parse("2026-12-05T12:01:00Z")));
        assertEquals(new ChannelBoosts.Rates(1, 1), server.rates(Instant.parse("2026-12-05T12:02:00Z")));
    }

    @Test public void invalidWindowDoesNotBecomeAnAppliedBoost() {
        var row = JsonParser.parseString("""
                {"channelId":"dev2","expWindows":[{"multiplier":3,"expiresAt":"2026-12-05T12:00:00Z"}]}
                """).getAsJsonObject();
        org.junit.Assert.assertThrows(IllegalArgumentException.class, () -> ChannelBoosts.Channel.parse(row));
        var bounded = new com.google.gson.JsonArray();
        for (int i = 0; i < 66; i++) bounded.add(row.getAsJsonArray("expWindows").get(0));
        row.add("expWindows", bounded);
        org.junit.Assert.assertThrows(IllegalArgumentException.class, () -> ChannelBoosts.Channel.parse(row));
    }
}
