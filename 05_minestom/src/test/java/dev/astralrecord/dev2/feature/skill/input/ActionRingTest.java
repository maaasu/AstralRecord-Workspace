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
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.event.player.PlayerTickEndEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockFace;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.client.ClientPacket;
import net.minestom.server.network.packet.client.play.ClientAttackPacket;
import net.minestom.server.network.packet.client.play.ClientHeldItemChangePacket;
import net.minestom.server.network.packet.client.play.ClientInteractEntityPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;
import net.minestom.server.network.packet.client.play.ClientPunchPacket;
import net.minestom.server.network.packet.client.play.ClientUseItemPacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.AcknowledgeBlockChangePacket;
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
    @Before
    public void initialize() {
        MinecraftServer.init();
        world = MinecraftServer.getInstanceManager().createInstanceContainer();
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
    public void javaRingWithPanelOnlyShowsSkillAndStatusInTheStandardSubtitle() {
        player(false, false);
        context(false, true, 21);
        assertTrue(use());
        assertTrue(packets.stream().anyMatch(SetTitleTextPacket.class::isInstance));

        tick = 2;
        pos = pos.withView(0, 10);
        events.call(new PlayerTickEvent(player));
        var cooldown = lastSubtitle();
        assertEquals(Key.key("minecraft", "default"), cooldown.font());
        assertEquals(List.of(Component.text("武器通常攻撃"), Component.text("  2秒", NamedTextColor.GOLD)),
                cooldown.children());

        tick = 3;
        pos = pos.withView(0, -10);
        assertTrue(packet(new ClientPunchPacket()));
        events.call(new PlayerTickEndEvent(player));
        var confirmed = lastSubtitle();
        assertEquals(Key.key("minecraft", "default"), confirmed.font());
        assertEquals(List.of(Component.text("アストラルエッジ"), Component.text("  攻撃で発動", NamedTextColor.GREEN)),
                confirmed.children());
        assertTrue(packet(new ClientPunchPacket()));
        assertEquals(List.of("learned-edge"), casts);
    }

    @Test
    public void droppingTheResourcePackCancelsAnAlreadyConfirmedChoiceBeforeTheNextTick() {
        player(false);
        context(false, true, 0);
        assertTrue(use());
        tick = 2;
        pos = pos.withView(0, -10);
        assertTrue(packet(new ClientPunchPacket()));
        events.call(new PlayerTickEndEvent(player));

        context = new ActionRing.Context(context.accountId(), weapon, context.slots(), false, false);
        assertTrue(packet(new ClientPunchPacket()));
        assertTrue(casts.isEmpty());
        tick++;
        assertFalse(packet(new ClientPunchPacket()));
        assertTrue(casts.isEmpty());
    }

    @Test
    public void javaRingWithLabelAssetsKeepsTheDedicatedFont() {
        player(false);
        context(false, true, 0);
        assertTrue(use());
        tick = 2;
        pos = pos.withView(0, -10);
        events.call(new PlayerTickEvent(player));
        assertEquals(Key.key("astralrecord", "action_ring_label"), lastSubtitle().font());
        assertEquals(List.of(Component.text("アストラルエッジ")), lastSubtitle().children());
    }

    @Test
    public void facingAnNpcPreservesBothOrdersOfRightClickInputWithoutFlashingTheRing() {
        player(false);
        context(false, true, 0);
        var npc = npc();
        pos = pos.withView(180, 0);
        var interact = new ClientInteractEntityPacket(npc.getEntityId(), PlayerHand.MAIN, Vec.ZERO, false);
        assertFalse(packet(new ClientUseItemPacket(PlayerHand.MAIN, 1, 0, 0)));
        assertFalse(packet(interact));
        assertFalse(use()); // 同じtickの後続useが古い視線で届いても開かない
        assertFalse(packets.stream().anyMatch(SetTitleTextPacket.class::isInstance));
        tick++;
        assertTrue(use());
        assertFalse(packet(interact)); // 開いた後も NPC の直接操作は優先する
        tick++;
        assertFalse(packet(new ClientPunchPacket()));
        assertTrue(casts.isEmpty());
    }

    @Test
    public void aWallBetweenPlayerAndNpcDoesNotSuppressTheRing() {
        player(false);
        context(false, true, 0);
        npc();
        world.setBlock(0, 1, 1, Block.STONE);
        assertTrue(use());
    }

    private Entity npc() {
        world.loadChunk(0, 0).join();
        pos = new Pos(.5, 0, .5);
        var npc = new Entity(EntityType.INTERACTION);
        var meta = (InteractionMeta) npc.getEntityMeta();
        meta.setWidth(.6f);
        meta.setHeight(1.8f);
        npc.setInstance(world, new Pos(.5, 0, 2.5)).join();
        npc.addViewer(player);
        packets.clear();
        return npc;
    }

    private void player(boolean bedrock) {
        player(bedrock, true);
    }

    private void player(boolean bedrock, boolean javaRingLabel) {
        new ActionRing(ignored -> context, (ignored, binding) -> {
            casts.add(binding);
            return true;
        }, javaRingLabel, target -> target.getEntityType() == EntityType.INTERACTION).register(events);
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
