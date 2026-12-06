package dev.astralrecord.dev2.feature.item;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import static org.junit.Assert.*;

public class PotionRecoveryTest {
    @Test public void readsTimingUsesFractionForPercentAndRollsOncePerUncertainEffect() throws Exception {
        var master = JsonParser.parseString("""
                {"category":"consumable","consumable":{
                  "onUse":{"amount":1,"useTimeTicks":20,"cooldownTicks":40},"effects":[
                   {"type":"RECOVER","status":"HP","value":35,"rate":100},
                   {"type":"RECOVER","status":"MP","value":0.15,"isPercent":true,"rate":50},
                   {"type":"RECOVER","status":"EN","value":5,"rate":0}]}}
                """).getAsJsonObject();
        var plan = PotionRecovery.from(master);
        assertEquals(20, plan.waitTicks());
        assertEquals(40, plan.cooldownTicks());
        assertEquals(1, plan.consumeAmount());
        var samples = new AtomicInteger();
        var effects = plan.select(() -> { samples.incrementAndGet(); return 49.9; });
        assertEquals(1, samples.get());
        assertEquals(2, effects.size());
        assertEquals(35, effects.getFirst().amount(200), 0d);
        assertEquals(30, effects.getLast().amount(200), 0d);
        assertEquals(1, plan.select(() -> 50).size());
    }

    @Test public void recoveryLoreMatchesTheSameMasterAndSkipsOtherTicketTypes() {
        net.minestom.server.MinecraftServer.init();
        var master = JsonParser.parseString("""
                {"category":"consumable","name":"試験","consumable":{
                  "onUse":{"amount":2,"useTimeTicks":20,"cooldownTicks":40},"effects":[
                   {"type":"RECOVER","status":"HP","value":35},
                   {"type":"RECOVER","status":"MP","value":0.25,"isPercent":true}]}}
                """).getAsJsonObject();
        var rendered = dev.astralrecord.dev2.shared.item.ItemAppearance.displayStack(
                master, "potion_fixture", "試験", 1, false, false, true);
        var lore = rendered.get(net.minestom.server.component.DataComponents.LORE).stream()
                .map(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()::serialize).toList();
        assertTrue(lore.contains("   ▹ HP : 35回復"));
        assertTrue(lore.contains("   ▹ MP : 25%回復"));
        assertTrue(lore.contains(" ▸ 待機時間: 1秒"));
        assertTrue(lore.contains(" ▸ クールタイム: 2秒"));
        assertTrue(lore.contains(" ▸ 消費数: 2"));
        var ticket = JsonParser.parseString("""
                {"category":"consumable","name":"試験券","consumable":{"effects":[{"type":"CHANNEL_BOOST"}]}}
                """).getAsJsonObject();
        var other = dev.astralrecord.dev2.shared.item.ItemAppearance.displayStack(
                ticket, "ticket_fixture", "試験券", 1, false, false, false);
        assertFalse(other.get(net.minestom.server.component.DataComponents.LORE).stream()
                .map(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()::serialize)
                .anyMatch(line -> line.contains("使用情報")));

    }

    @Test public void unsupportedMixedEffectsCannotBeSilentlyConsumed() {
        var master = JsonParser.parseString("""
                {"category":"consumable","consumable":{"effects":[
                  {"type":"RECOVER","status":"HP","value":35},
                  {"type":"BUFF","buffId":"nocturnal"}]}}
                """).getAsJsonObject();
        assertThrows(IOException.class, () -> PotionRecovery.from(master));
    }
}
