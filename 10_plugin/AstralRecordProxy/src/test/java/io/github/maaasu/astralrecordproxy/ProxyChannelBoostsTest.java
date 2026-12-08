package io.github.maaasu.astralrecordproxy;

import com.google.gson.JsonParser;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProxyChannelBoostsTest {
    @Test
    void tabIncludesOnlyActiveBoostsOnEnabledChannelsWithoutDroppingServerInfoState() {
        var state = JsonParser.parseString("""
            {"channels":[
              {"channelId":"ch2","displayName":"第二","networkBoostEnabled":false,"exp":{"multiplier":2,"expiresAt":"2026-01-01T00:10:00Z"},"drop":null},
              {"channelId":"ch3","displayName":"第三","exp":null,"drop":null},
              {"channelId":"ch1","displayName":"第一","networkBoostEnabled":true,"exp":null,"drop":null},
              {"channelId":"ch4","displayName":"第四","networkBoostEnabled":true,"exp":{"multiplier":2,"expiresAt":"2025-12-31T23:59:00Z"},"drop":{"multiplier":1.5,"expiresAt":"2026-01-01T00:10:00Z"}},
              {"channelId":"ch5","displayName":"第五","networkBoostEnabled":true,"exp":{"multiplier":2,"expiresAt":"2026-01-01T00:10:00Z"},"drop":{"multiplier":3,"expiresAt":"2026-01-01T00:05:00Z"}}
            ]}
            """).getAsJsonObject();

        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        var plain = PlainTextComponentSerializer.plainText();
        var rows = ProxyChannelBoosts.tabRows(state, now, "CH5");
        assertEquals(1, rows.size());
        assertEquals("EXP ×2 (10m left)   ·   DROP ×3 (5m left)", plain.serialize(rows.getFirst()));
        assertEquals("DROP ×1.5 (10m left)", plain.serialize(ProxyChannelBoosts.tabRows(state, now, "ch4").getFirst()));
        assertTrue(ProxyChannelBoosts.tabRows(state, now, "ch2").isEmpty());
        assertTrue(ProxyChannelBoosts.tabRows(state, now, "ch1").isEmpty());
        assertEquals(java.util.List.of("EXP 通常 / DROP 通常"), ProxyChannelBoosts.lines(state, now, "ch1"));
        assertEquals(java.util.List.of("ブースト情報を取得中"), ProxyChannelBoosts.lines(state, now, ""));
        assertTrue(ProxyChannelBoosts.tabRows(null, now, "ch5").isEmpty());
    }
}
