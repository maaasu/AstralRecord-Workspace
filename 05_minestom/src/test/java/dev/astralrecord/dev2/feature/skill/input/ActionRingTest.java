package dev.astralrecord.dev2.feature.skill.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.event.player.PlayerTickEndEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.BlockFace;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.client.ClientPacket;
import net.minestom.server.network.packet.client.play.ClientAttackPacket;
import net.minestom.server.network.packet.client.play.ClientHeldItemChangePacket;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;
import net.minestom.server.network.packet.client.play.ClientPunchPacket;
import net.minestom.server.network.packet.client.play.ClientUseItemPacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.AcknowledgeBlockChangePacket;
import net.minestom.server.network.packet.server.play.ClearTitlesPacket;
import net.minestom.server.network.packet.server.play.HeldItemChangePacket;
import net.minestom.server.network.packet.server.play.SetPlayerInventorySlotPacket;
import net.minestom.server.network.packet.server.play.SetTitleSubTitlePacket;
import net.minestom.server.network.packet.server.play.SetTitleTextPacket;
import net.minestom.server.network.packet.server.play.WindowItemsPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.utils.inventory.PlayerInventoryUtils;
import org.junit.Before;
import org.junit.Test;

public final class ActionRingTest {
    private final List<SendablePacket> packets = new ArrayList<>();
    private final List<String> casts = new ArrayList<>();
    private final ItemStack weapon = ItemStack.of(Material.IRON_SWORD);
    private final UUID account = UUID.randomUUID();
    private final EventNode<Event> events = EventNode.all("action-ring-test");
    private ActionRing.Context context;
    private Instance world;
    private Player player;
    private long tick;
    private Pos pos = Pos.ZERO;
    private boolean castSucceeds = true;

    @Before
    public void initialize() {
        MinecraftServer.init();
        world = MinecraftServer.getInstanceManager().createInstanceContainer();
        new ActionRing(ignored -> context, (ignored, binding) -> {
            casts.add(binding);
            return castSucceeds;
        }).register(events);
    }

    @Test
    public void bedrockProjectsClockAndWeaponAndRestoresTheRealHotbarAfterCasting() {
        player(true);
        context(false, true, 21);
        assertTrue(use());
        assertTrue(packets.contains(new HeldItemChangePacket((byte) 8)));
        assertEquals(Material.CLOCK, lastSlot(1).material());
        assertEquals(2, lastSlot(1).amount());
        assertEquals(weapon, lastSlot(8));
        assertTrue(packet(new ClientHeldItemChangePacket((short) 0)));
        assertEquals(2, player.getHeldSlot());
        assertEquals(ItemStack.of(Material.STICK), player.getInventory().getItemStack(0));

        tick = 1;
        assertTrue(packet(new ClientPlayerActionPacket(ClientPlayerActionPacket.Status.STARTED_DIGGING,
                Pos.ZERO, BlockFace.BOTTOM, 2)));
        assertTrue(packets.contains(new AcknowledgeBlockChangePacket(2)));
        assertTrue(packet(new ClientPunchPacket()));
        assertTrue(casts.isEmpty());
        tick = 3;
        assertTrue(packet(new ClientAttackPacket(1)));
        assertTrue(packet(new ClientPunchPacket()));
        assertEquals(List.of("learned-edge"), casts);
        assertEquals(new HeldItemChangePacket((byte) 2), packets.stream()
                .filter(HeldItemChangePacket.class::isInstance).reduce((left, right) -> right).orElseThrow());
        WindowItemsPacket inventory = packets.stream().filter(WindowItemsPacket.class::isInstance)
                .map(WindowItemsPacket.class::cast).reduce((left, right) -> right).orElseThrow();
        assertEquals(ItemStack.of(Material.STICK), inventory.items().get(36));
        assertEquals(weapon, inventory.items().get(38));
        tick++;
        assertFalse(packet(new ClientPunchPacket()));
        assertEquals(List.of("learned-edge"), casts);
    }

    @Test
    public void bedrockGuardsTheProjectionAndKeepsSelectionAfterRejectedCast() {
        player(true);
        context(false, false, 0);
        assertTrue(use());
        assertTrue(packet(new ClientHeldItemChangePacket((short) 1)));
        var unsolicited = new SetPlayerInventorySlotPacket(1, weapon);
        var projected = (SetPlayerInventorySlotPacket) HotbarProjection.project(player, unsolicited);
        assertEquals(Material.PAPER, projected.itemStack().material());
        castSucceeds = false;
        tick = 3;
        assertTrue(packet(new ClientPunchPacket()));
        tick = 6;
        castSucceeds = true;
        assertTrue(packet(new ClientPunchPacket()));
        assertEquals(List.of(ActionRing.NORMAL_ATTACK, ActionRing.NORMAL_ATTACK), casts);
    }

    @Test
    public void bedrockHeldPacketInTheRealPlayQueueDoesNotChangeTheHeldWeapon() {
        player(true);
        context(false, false, 0);
        var dispatcher = MinecraftServer.getGlobalEventHandler();
        dispatcher.addChild(events);
        try {
            player.getPlayerConnection().setClientState(ConnectionState.PLAY);
            player.addPacketToQueue(new ClientUseItemPacket(PlayerHand.MAIN, 1, 0, 0));
            player.addPacketToQueue(new ClientHeldItemChangePacket((short) 0));
            player.interpretPacketQueue();
            assertEquals(2, player.getHeldSlot());
            assertTrue(packets.contains(new HeldItemChangePacket((byte) 8)));
            tick = 3;
            player.addPacketToQueue(new ClientPunchPacket());
            player.interpretPacketQueue();
            assertEquals(List.of("learned-edge"), casts);
            assertTrue(packets.contains(new HeldItemChangePacket((byte) 2)));
        } finally {
            dispatcher.removeChild(events);
        }
    }

    @Test
    public void bedrockRejectsAnOldSelectionAfterCharacterChange() {
        player(true);
        context(false, false, 0);
        assertTrue(use());
        assertTrue(packet(new ClientHeldItemChangePacket((short) 0)));
        context = new ActionRing.Context(UUID.randomUUID(), weapon, context.slots(), false, false);
        tick = 3;
        assertTrue(packet(new ClientPunchPacket()));
        assertTrue(casts.isEmpty());
        assertTrue(packets.contains(new HeldItemChangePacket((byte) 2)));
    }

    @Test
    public void javaReadsTheViewAtClientTickEndAndCastsOnTheNextAttack() {
        player(false);
        context(false, true, 0);
        assertTrue(use());
        assertTrue(packets.stream().anyMatch(SetTitleTextPacket.class::isInstance));
        assertEquals(Component.empty(), lastSubtitle());
        tick = 2;
        events.call(new PlayerTickEndEvent(player));
        assertEquals(Component.empty(), lastSubtitle());
        tick = 4;
        assertTrue(packet(new ClientPunchPacket()));
        pos = pos.withView(0, -10);
        assertTrue(packet(new ClientAttackPacket(1)));
        events.call(new PlayerTickEndEvent(player));
        assertTrue(casts.isEmpty());
        assertEquals(Component.text("  攻撃で発動", NamedTextColor.GREEN), lastSubtitle().children().getLast());
        assertTrue(packet(new ClientPunchPacket()));
        assertEquals(List.of("learned-edge"), casts);
        assertTrue(packets.contains(new ClearTitlesPacket(true)));
        assertTrue(packet(new ClientAttackPacket(1)));
        events.call(new PlayerTickEndEvent(player));
        assertFalse(packet(new ClientAttackPacket(1)));
    }

    @Test
    public void javaUsesAClientOnlyTridentAndConfirmsWhenUseIsReleased() {
        player(false);
        context(true, true, 0);
        events.call(new PlayerTickEvent(player));
        assertEquals(Material.TRIDENT, lastSlot(2).material());
        assertEquals(weapon, player.getItemInMainHand());
        assertTrue(use());
        tick = 2;
        events.call(new PlayerTickEndEvent(player));
        assertEquals(Component.empty(), lastSubtitle());
        tick = 4;
        assertTrue(packet(new ClientPlayerActionPacket(ClientPlayerActionPacket.Status.UPDATE_ITEM_STATE,
                Pos.ZERO, BlockFace.BOTTOM, 0)));
        pos = pos.withView(0, -10);
        events.call(new PlayerTickEndEvent(player));
        assertTrue(casts.isEmpty());
        tick++;
        assertTrue(packet(new ClientPunchPacket()));
        assertEquals(List.of("learned-edge"), casts);
    }

    @Test
    public void javaRingLabelUsesThePackFontAndShortColoredStates() {
        player(false);
        var hud = new ActionRingHud();
        var name = LegacyComponentSerializer.legacyAmpersand().deserialize("雷&b&l撃&r魔法");
        var ready = new ActionRing.Slot("learned-bolt", "adventurer_lightning_bolt", name,
                Material.TRIDENT, true, 0);
        var cooling = new ActionRing.Slot(ready.binding(), ready.skillId(), name, ready.material(), true, 60);
        var unavailable = new ActionRing.Slot(ready.binding(), ready.skillId(), name, ready.material(), false, 0);
        var slots = List.of(ready, cooling, unavailable);

        hud.render(player, slots, 0, -1, 0, 0, 0, 1);
        assertEquals(Component.empty(), lastSubtitle());
        hud.render(player, slots, -1, -1, 0, 0, 0, 2);
        assertEquals(Component.empty(), lastSubtitle());

        var expectedName = Component.text("雷")
                .append(Component.text("撃", NamedTextColor.AQUA).decoration(TextDecoration.BOLD, false))
                .append(Component.text("魔法"));
        var label = Component.text().font(Key.key("astralrecord", "action_ring_label"))
                .color(NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false).append(expectedName);
        hud.render(player, slots, 0, -1, 0, 2, 0, 2);
        assertEquals(label.build(), lastSubtitle());
        hud.render(player, slots, 1, -1, 0, 3, 0, 3);
        assertEquals(label.build().append(Component.text("  3秒", NamedTextColor.GOLD)), lastSubtitle());
        hud.render(player, slots, 2, -1, 0, 4, 0, 4);
        assertEquals(label.build().append(Component.text("  使用不可", NamedTextColor.RED)), lastSubtitle());
        hud.render(player, slots, 0, 0, 0, 5, 5, 5);
        assertEquals(label.build().append(Component.text("  攻撃で発動", NamedTextColor.GREEN)), lastSubtitle());
    }

    @Test
    public void ordinaryAttackPacketsPassThroughOnBothEditions() {
        for (boolean bedrock : new boolean[]{false, true}) {
            player(bedrock);
            context(false, true, 0);
            assertFalse(packet(new ClientPunchPacket()));
            assertFalse(packet(new ClientAttackPacket(1)));
            assertFalse(packet(new ClientPlayerActionPacket(ClientPlayerActionPacket.Status.STARTED_DIGGING,
                    Pos.ZERO, BlockFace.BOTTOM, 1)));
            assertFalse(packet(new ClientPlayerActionPacket(ClientPlayerActionPacket.Status.FINISHED_DIGGING,
                    Pos.ZERO, BlockFace.BOTTOM, 2)));
            assertTrue(casts.isEmpty());
            assertEquals(2, player.getHeldSlot());
        }
    }

    private void player(boolean bedrock) {
        player = new Player(new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        }, new GameProfile(UUID.randomUUID(), bedrock ? ".bedrock" : "java")) {
            @Override public Instance getInstance() { return world; }
            @Override public long getAliveTicks() { return tick; }
            @Override public Pos getPosition() { return pos; }
            @Override public boolean isOnline() { return true; }
        };
        player.getInventory().setItemStack(0, ItemStack.of(Material.STICK));
        player.getInventory().setItemStack(2, weapon);
        player.setHeldItemSlot((byte) 2);
        packets.clear();
    }

    private void context(boolean hold, boolean hud, long cooldown) {
        var slots = new ArrayList<>(Collections.nCopies(ActionRing.SLOT_COUNT, ActionRing.Slot.empty()));
        slots.set(0, new ActionRing.Slot("learned-edge", "adventurer_astral_edge", Component.text("アストラルエッジ"),
                Material.IRON_SWORD, true, 0));
        slots.set(1, new ActionRing.Slot(ActionRing.NORMAL_ATTACK, ActionRing.NORMAL_ATTACK, Component.text("武器通常攻撃"),
                Material.IRON_SWORD, true, cooldown));
        context = new ActionRing.Context(account, weapon, slots, hold, hud);
    }

    private boolean use() {
        return packet(new ClientUseItemPacket(PlayerHand.MAIN, 1, pos.yaw(), pos.pitch()));
    }

    private boolean packet(ClientPacket packet) {
        var event = new PlayerPacketEvent(player, packet);
        events.call(event);
        return event.isCancelled();
    }

    private ItemStack lastSlot(int slot) {
        int inventorySlot = PlayerInventoryUtils.convertMinestomSlotToPlayerInventorySlot(slot);
        return packets.stream().filter(SetPlayerInventorySlotPacket.class::isInstance)
                .map(SetPlayerInventorySlotPacket.class::cast).filter(packet -> packet.slot() == inventorySlot)
                .map(SetPlayerInventorySlotPacket::itemStack).reduce((left, right) -> right).orElseThrow();
    }

    private Component lastSubtitle() {
        return packets.stream().filter(SetTitleSubTitlePacket.class::isInstance)
                .map(SetTitleSubTitlePacket.class::cast).map(SetTitleSubTitlePacket::subtitle)
                .reduce((left, right) -> right).orElseThrow();
    }
}
