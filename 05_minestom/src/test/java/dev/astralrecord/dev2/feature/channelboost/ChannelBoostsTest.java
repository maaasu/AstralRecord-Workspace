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
}
