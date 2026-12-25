package dev.astralrecord.server.feature.skill.input;

import dev.astralrecord.server.feature.combat.CombatDisplay;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.world.NpcAttackTargeting;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.gui.InputSeat;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.instance.RemoveEntityFromInstanceEvent;
import net.minestom.server.event.inventory.InventoryOpenEvent;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.event.player.PlayerChangeHeldSlotEvent;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.event.player.PlayerTickEndEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.client.play.ClientAttackPacket;
import net.minestom.server.network.packet.client.play.ClientClickWindowPacket;
import net.minestom.server.network.packet.client.play.ClientCloseWindowPacket;
import net.minestom.server.network.packet.client.play.ClientHeldItemChangePacket;
import net.minestom.server.network.packet.client.play.ClientInteractEntityPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;
import net.minestom.server.network.packet.client.play.ClientPunchPacket;
import net.minestom.server.network.packet.client.play.ClientUseItemPacket;
import net.minestom.server.network.packet.server.play.AcknowledgeBlockChangePacket;
import net.minestom.server.network.packet.server.play.HeldItemChangePacket;
import net.minestom.server.tag.Tag;

/** Java の視線選択と統合版の仮想ホットバーから、同じスキル発動処理を呼ぶ。 */
public final class ActionRing {
    public static final int SLOT_COUNT = 8;
    public static final String NORMAL_ATTACK = "__weapon_normal_attack__";
    static final int JAVA_SELECTION_TICKS = 100;
    private static final int BEDROCK_CLICK_INTERVAL = 3;
    private static final int BEDROCK_REFRESH_TICKS = 5;
    private static final int JAVA_CONFIRM_FALLBACK_TICKS = 2;
    private static final Tag<String> ITEM_ID = Tag.String("astralrecord.projected_item");
    private static final Tag<String> INSTANCE_ID = Tag.String("astralrecord.instance");
    private static final Sound CAST = sound("minecraft:entity.illusioner.cast_spell", 0.55f, 1.15f);

    /** binding は習得個体 ID または通常攻撃の予約 ID。skillId はパック内の絵柄を選ぶ。 */
    public record Slot(String binding, String skillId, Component name, Material material,
                       boolean available, long remainingTicks) {
        public Slot {
            Objects.requireNonNull(name);
            Objects.requireNonNull(material);
            if (remainingTicks < 0) throw new IllegalArgumentException("クールタイムが負です");
        }

        public static Slot empty() {
            return new Slot(null, null, Component.empty(), Material.AIR, false, 0);
        }

        boolean ready() {
            return available && remainingTicks == 0;
        }
    }

    /** 確定済みキャラクターの実主手と、現在のプリセットの8枠。使用できる武器がない場合は供給元で null にする。 */
    public record Context(UUID accountId, ItemStack weapon, List<Slot> slots, boolean holdSelect, boolean javaHud) {
        public Context(Player player, UUID accountId, ItemStack weapon, List<Slot> slots, boolean javaHud) {
            this(accountId, weapon, slots, PlayerSettings.enabled(player, PlayerSettingKey.ACTION_RING_HOLD_SELECT), javaHud);
        }

        public Context {
            Objects.requireNonNull(accountId);
            Objects.requireNonNull(weapon);
            slots = List.copyOf(slots);
            if (weapon.isAir() || slots.size() != SLOT_COUNT) {
                throw new IllegalArgumentException("アクションリングの武器か枠数が不正です");
            }
        }

        List<Slot> configured() {
            return slots.stream().filter(slot -> slot.binding() != null).toList();
        }
    }

    private static class Session {
        final Instance world;
        final UUID accountId;
        final ItemStack weapon;
        final byte weaponSlot;
        final List<String> bindings;

        Session(Player player, Context context) {
            world = player.getInstance();
            accountId = context.accountId();
            weapon = context.weapon();
            weaponSlot = player.getHeldSlot();
            bindings = context.slots().stream().map(Slot::binding).toList();
        }

        boolean matches(Player player, Context context) {
            return context != null && world == player.getInstance() && weaponSlot == player.getHeldSlot()
                    && accountId.equals(context.accountId()) && sameWeapon(weapon, context.weapon())
                    && bindings.equals(context.slots().stream().map(Slot::binding).toList());
        }
    }

    private static final class BedrockSession extends Session {
        int selected = SLOT_COUNT;
        long dismissAt = -1;
        long lastRefreshed;

        BedrockSession(Player player, Context context) {
            super(player, context);
        }
    }

    private static final class JavaSession extends Session {
        final ActionRingHud hud;
        final long openedAt;
        ActionRingAim aim;
        Vec followedView;
        boolean holding;
        int focus = -1;
        int readyFocus = -1;
        long focusedAt;
        int confirmed = -1;
        long confirmedAt;
        long confirmationRequestedAt = -1;

        JavaSession(Player player, Context context, boolean holding, boolean javaRingLabel,
                    boolean javaRingVfx, boolean hudOpacityReady) {
            super(player, context);
            hud = new ActionRingHud(javaRingLabel, javaRingVfx, hudOpacityReady);
            aim = ActionRingAim.from(player.getPosition().direction());
            openedAt = player.getAliveTicks();
            this.holding = holding;
        }

        void focus(Vec direction, int count, long tick, boolean follow) {
            ActionRingAim adjusted = direction.equals(followedView) && !follow ? aim : aim.follow(direction);
            if (follow) {
                aim = adjusted;
                followedView = direction;
            }
            int next = adjusted.focus(direction, count, focus);
            if (focus != next) focusedAt = tick;
            focus = next;
        }
    }

    private final Function<Player, Context> current;
    private final BiPredicate<Player, String> cast;
    private final boolean javaRingLabel;
    private volatile boolean javaRingVfx;
    private volatile Predicate<Player> hudOpacityReady = ignored -> false;
    private final Predicate<Entity> npc;
    private final MessageCatalog messages;
    private final Function<Player, String> language;
    private final Map<Player, Session> sessions = new ConcurrentHashMap<>();
    private final Map<Player, Long> lastBedrockClick = new ConcurrentHashMap<>();
    private final Map<Player, Long> lastRingAttack = new ConcurrentHashMap<>();
    private final Map<Player, Long> lastUse = new ConcurrentHashMap<>();
    private final Set<Player> pendingBlockUse = ConcurrentHashMap.newKeySet();
    private final Map<Player, Long> lastNpcUse = new ConcurrentHashMap<>();
    private final HotbarProjection projection = new HotbarProjection();

    public ActionRing(Function<Player, Context> current, BiPredicate<Player, String> cast) {
        this(current, cast, true);
    }

    public ActionRing(Function<Player, Context> current, BiPredicate<Player, String> cast, boolean javaRingLabel) {
        this(current, cast, javaRingLabel, ignored -> false);
    }

    public ActionRing(Function<Player, Context> current, BiPredicate<Player, String> cast, boolean javaRingLabel,
                      Predicate<Entity> npc) {
        this(current, cast, javaRingLabel, npc, null, ignored -> "ja");
    }

    public ActionRing(Function<Player, Context> current, BiPredicate<Player, String> cast, boolean javaRingLabel,
                      Predicate<Entity> npc, MessageCatalog messages, Function<Player, String> language) {
        this.current = Objects.requireNonNull(current);
        this.cast = Objects.requireNonNull(cast);
        this.javaRingLabel = javaRingLabel;
        this.npc = Objects.requireNonNull(npc);
        this.messages = messages;
        this.language = language == null ? ignored -> "ja" : language;
    }

    /** アクションリング v2（シェーダーVFX・飛行アニメーション・照準外ドック・アイコン付きラベル）の有効状態を設定する。 */
    public void javaVfx(boolean enabled) {
        this.javaRingVfx = enabled;
    }

    /** HUD 透明度シェーダー（actionRingLabel v4）が適用済みかの判定を設定する。 */
    public void hudOpacityReady(Predicate<Player> ready) {
        this.hudOpacityReady = ready == null ? ignored -> false : ready;
    }

    /** 配布マニフェストの Java リング互換版と照合する識別子。 */
    public static String javaHudRevision() {
        return ActionRingIcons.revision();
    }

    /** PLAY の同じ受信列で、実際の持ち替え・攻撃より先に選択中のパケットを消費する。 */
    public void register(EventNode<Event> events) {
        register(events, ignored -> false);
    }

    /** ダンジョンなどが管理する直接のブロック操作を、武器の使用より先に処理する。 */
    public void register(EventNode<Event> events, Predicate<PlayerBlockInteractEvent> priorityBlockUse) {
        events.addListener(PlayerPacketEvent.class, this::incoming);
        events.addListener(PlayerTickEvent.class, event -> tick(event.getPlayer()));
        events.addListener(PlayerTickEndEvent.class, event -> {
            Player player = event.getPlayer();
            if (pendingBlockUse.remove(player)) use(player, context(player), true);
            confirmJava(player);
            // 同じサーバーtickで連続したクライアントtickが処理されても、後続の攻撃を独立して受け付ける。
            lastRingAttack.remove(player);
            lastUse.remove(player);
            lastNpcUse.remove(player);
        });
        events.addListener(PlayerBlockInteractEvent.class, event -> {
            if (event.isCancelled()) return;
            Player player = event.getPlayer();
            boolean selecting = sessions.containsKey(player);
            if (event.isBlockingItemUse() && !selecting) return;
            if (event.getHand() == PlayerHand.MAIN && priorityBlockUse.test(event)) {
                pendingBlockUse.remove(player);
                lastUse.put(player, player.getAliveTicks());
                event.setCancelled(true);
                event.setBlockingItemUse(true);
                return;
            }
            Context current = event.getHand() == PlayerHand.MAIN ? context(player) : null;
            if (preserveNpcUse(player, player.getPosition(), current, selecting)) return;
            boolean consumed = event.getHand() == PlayerHand.MAIN ? useOnBlock(player, current) : selecting;
            if (consumed) {
                event.setCancelled(true);
                event.setBlockingItemUse(true);
            }
        });
        events.addListener(PlayerChangeHeldSlotEvent.class, event -> {
            if (event.getOldSlot() != event.getNewSlot()) pendingBlockUse.remove(event.getPlayer());
        });
        events.addListener(InventoryOpenEvent.class, event -> {
            if (!event.isCancelled()) close(event.getPlayer());
        });
        events.addListener(PlayerDeathEvent.class, event -> close(event.getPlayer()));
        events.addListener(RemoveEntityFromInstanceEvent.class, event -> {
            if (event.getEntity() instanceof Player player) close(player);
        });
        events.addListener(PlayerDisconnectEvent.class, event -> forget(event.getPlayer()));
    }

    /** 主手の使用を既存入力処理で消費したか返す。 */
    public boolean use(Player player) {
        return use(player, context(player), false);
    }

    /** 転送、キャラクター切替、死亡、メニュー表示に先立って、本人の実ホットバーへ戻す。 */
    public void close(Player player) {
        closeSelection(player, player.isOnline());
        projection.clear(player, player.isOnline());
    }

    /** 切断後の選択状態と入力履歴を解放する。 */
    public void forget(Player player) {
        closeSelection(player, false);
        projection.clear(player, false);
        lastBedrockClick.remove(player);
        lastRingAttack.remove(player);
        lastUse.remove(player);
        lastNpcUse.remove(player);
    }

    private Context context(Player player) {
        if (player.isDead() || player.getInstance() == null || player.getOpenInventory() != null || InputSeat.active(player))
            return null;
        return current.apply(player);
    }

    private void incoming(PlayerPacketEvent event) {
        if (event.isCancelled()) return;
        Player player = event.getPlayer();
        Session session = sessions.get(player);
        var packet = event.getPacket();
        if (packet instanceof ClientUseItemPacket use) {
            if (use.hand() == PlayerHand.MAIN) pendingBlockUse.remove(player);
            Context current = use.hand() == PlayerHand.MAIN ? context(player) : null;
            if (preserveNpcUse(player, player.getPosition().withView(use.yaw(), use.pitch()), current,
                    session != null)) return;
            if (use.hand() == PlayerHand.MAIN ? use(player, current, false) : session != null) {
                event.setCancelled(true);
                acknowledge(player, use.sequence());
            }
        } else if (packet instanceof ClientInteractEntityPacket interact) {
            if (npcTarget(player, interact.targetId())) {
                lastNpcUse.put(player, player.getAliveTicks());
                closeSelection(player, true);
                return;
            }
            if (session != null) {
                event.setCancelled(true);
                if (interact.hand() == PlayerHand.MAIN) use(player);
            } else if (interact.hand() == PlayerHand.MAIN && use(player, context(player), true)) {
                event.setCancelled(true);
            }
        } else if (packet instanceof ClientAttackPacket hit) {
            if (session != null && npcTarget(player, hit.targetId())) closeSelection(player, true);
            else if (attack(player)) event.setCancelled(true);
        } else if (packet instanceof ClientPunchPacket) {
            if (attack(player)) event.setCancelled(true);
        } else if (packet instanceof ClientPlayerActionPacket action) {
            if (session != null) handleAction(event, action, session);
            else if ((action.status() == ClientPlayerActionPacket.Status.STARTED_DIGGING
                    || action.status() == ClientPlayerActionPacket.Status.STAB) && attack(player)) {
                event.setCancelled(true);
                if (action.status() == ClientPlayerActionPacket.Status.STARTED_DIGGING) acknowledge(player, action.sequence());
            }
        } else if (packet instanceof ClientHeldItemChangePacket slot && session != null) {
            event.setCancelled(true);
            if (session instanceof BedrockSession bedrock) selectBedrock(player, bedrock, slot.slot());
            else {
                JavaSession java = (JavaSession) session;
                if (java.holding || java.confirmed >= 0) closeSelection(player, true);
                player.sendPacket(new HeldItemChangePacket(player.getHeldSlot()));
            }
        } else if (packet instanceof ClientClickWindowPacket && session instanceof BedrockSession bedrock) {
            event.setCancelled(true);
            if (bedrock.dismissAt < 0) bedrock.dismissAt = player.getAliveTicks();
        } else if (packet instanceof ClientCloseWindowPacket && session instanceof BedrockSession) {
            closeSelection(player, true);
        }
    }

    private boolean preserveNpcUse(Player player, Pos view, Context current, boolean selecting) {
        if (lastNpcUse.getOrDefault(player, -1L) == player.getAliveTicks()) return true;
        if (current == null && !selecting) return false;
        if (NpcAttackTargeting.find(player, view.add(0, player.getEyeHeight(), 0), npc) == null) return false;
        closeSelection(player, true);
        return true;
    }

    private boolean npcTarget(Player player, int targetId) {
        var instance = player.getInstance();
        if (instance == null) return false;
        var target = instance.getEntityById(targetId);
        return target != null && target.getInstance() == instance && !target.isRemoved()
                && target.getViewers().contains(player) && npc.test(target);
    }

    private void handleAction(PlayerPacketEvent event, ClientPlayerActionPacket action, Session session) {
        Player player = event.getPlayer();
        switch (action.status()) {
            case UPDATE_ITEM_STATE -> {
                if (!(session instanceof JavaSession java) || !java.holding) return;
                java.confirmationRequestedAt = player.getAliveTicks();
            }
            case STARTED_DIGGING, STAB -> attack(player);
            case CHANGED_DIGGING_DIRECTION, CANCELLED_DIGGING, FINISHED_DIGGING -> { }
            case DROP_ITEM, DROP_ITEM_STACK, SWAP_ITEM_HAND -> {
                if (session instanceof JavaSession) closeSelection(player, true);
            }
        }
        event.setCancelled(true);
        switch (action.status()) {
            case STARTED_DIGGING, CHANGED_DIGGING_DIRECTION, CANCELLED_DIGGING, FINISHED_DIGGING ->
                    acknowledge(player, action.sequence());
            default -> { }
        }
    }

    private boolean useOnBlock(Player player, Context context) {
        if (!sessions.containsKey(player) && context != null && context.holdSelect()
                && !BedrockInventoryBridge.isBedrock(player) && context.configured().size() > 1) {
            // 床などは同じクライアント tick に通常の使用も送るため、届くまでは長押しの機会を残す。
            pendingBlockUse.add(player);
            return true;
        }
        return use(player, context, true);
    }

    private boolean use(Player player, Context context, boolean block) {
        long tick = player.getAliveTicks();
        if (lastUse.getOrDefault(player, -1L) == tick) return true;
        if (BedrockInventoryBridge.isBedrock(player)) return useBedrock(player, context);
        if (sessions.containsKey(player)) {
            lastUse.put(player, tick);
            closeSelection(player, true);
            GuiSound.CLOSE.play(player);
            return true;
        }
        if (context == null) return false;
        List<Slot> configured = context.configured();
        // ブロック使用だけが届く場合は、解除パケットを待たずクリックで選択する。
        boolean holding = !block && context.holdSelect() && configured.size() > 1;
        lastUse.put(player, tick);
        if (configured.isEmpty()) {
            unset(player);
        } else if (configured.size() == 1) {
            castSlot(player, configured.getFirst());
        } else if (context.javaHud()) {
            JavaSession session = new JavaSession(player, context, holding, javaRingLabel, javaRingVfx,
                hudOpacityReady.test(player));
            sessions.put(player, session);
            if (PlayerSettings.enabled(player, PlayerSettingKey.ACTION_RING_COOLDOWN_CENTER_DISPLAY)) {
                CombatDisplay.invalidateHud(player);
            }
            renderJava(player, session, configured);
            GuiSound.OPEN.play(player);
        } else {
            sendSystem(player, "action_ring_pack_required",
                    "&eアクションリングを表示するにはリソースパックを読み込んでください。", null);
        }
        return true;
    }

    private boolean useBedrock(Player player, Context context) {
        Session session = sessions.get(player);
        if (bedrockCoolingDown(player)) return true;
        if (session instanceof BedrockSession bedrock) {
            if (bedrock.dismissAt >= 0) return true;
            lastBedrockClick.put(player, player.getAliveTicks());
            closeSelection(player, true);
            GuiSound.CLOSE.play(player);
            return true;
        }
        if (context == null) return false;
        lastBedrockClick.put(player, player.getAliveTicks());
        if (context.configured().isEmpty()) {
            unset(player);
        } else {
            BedrockSession opened = new BedrockSession(player, context);
            sessions.put(player, opened);
            refreshBedrock(player, opened, context);
            player.sendPacket(new HeldItemChangePacket((byte) SLOT_COUNT));
            hintBedrock(player, opened, context);
            GuiSound.RING_OPEN.play(player);
        }
        return true;
    }

    private void selectBedrock(Player player, BedrockSession session, int slot) {
        if (slot < 0 || slot > SLOT_COUNT || slot == session.selected || session.dismissAt >= 0) return;
        Context context = context(player);
        if (!session.matches(player, context)) {
            closeSelection(player, true);
            return;
        }
        session.selected = slot;
        hintBedrock(player, session, context);
    }

    private boolean attack(Player player) {
        long tick = player.getAliveTicks();
        // 選択の完了と同じ入力に由来する攻撃・腕振りだけ、閉じた後も消費する。
        if (lastRingAttack.getOrDefault(player, -1L) == tick) return true;
        Session session = sessions.get(player);
        if (session == null) return false;
        lastRingAttack.put(player, tick);
        if (session instanceof BedrockSession bedrock) {
            if (bedrockCoolingDown(player) || bedrock.dismissAt >= 0) return true;
            lastBedrockClick.put(player, tick);
            Context context = context(player);
            if (!bedrock.matches(player, context)) closeSelection(player, true);
            else if (bedrock.selected < SLOT_COUNT && castSlot(player, context.slots().get(bedrock.selected))) {
                closeSelection(player, true);
            }
            return true;
        }
        JavaSession java = (JavaSession) session;
        Context context = context(player);
        if (!java.matches(player, context) || !context.javaHud()) {
            close(player);
        } else if (java.holding) {
            closeSelection(player, true);
        } else if (java.confirmed >= 0) {
            Slot slot = context.configured().get(java.confirmed);
            if (slot.ready()) {
                closeSelection(player, true);
                castSlot(player, slot);
            } else GuiSound.DENY.play(player);
        } else if (java.confirmationRequestedAt < 0) {
            java.confirmationRequestedAt = tick;
        }
        return true;
    }

    private void confirmJava(Player player) {
        if (!(sessions.get(player) instanceof JavaSession java) || java.confirmationRequestedAt < 0) return;
        java.confirmationRequestedAt = -1;
        Context context = context(player);
        if (!java.matches(player, context) || !context.javaHud()) {
            closeSelection(player, true);
            return;
        }
        List<Slot> configured = context.configured();
        long tick = player.getAliveTicks();
        java.focus(player.getPosition().direction(), configured.size(), tick, false);
        if (java.focus >= 0 && configured.get(java.focus).ready()) {
            java.confirmed = java.focus;
            java.confirmedAt = tick;
            java.holding = false;
            GuiSound.SELECT.play(player);
            renderJava(player, java, configured);
        } else {
            if (java.holding) closeSelection(player, true);
            GuiSound.DENY.play(player);
        }
    }

    private void tick(Player player) {
        Session session = sessions.get(player);
        long tick = player.getAliveTicks();
        if (session == null && (BedrockInventoryBridge.isBedrock(player) || tick % 5 != 0)) return;
        Context context = context(player);
        if (session != null && !session.matches(player, context)) {
            close(player);
            return;
        }
        if (session instanceof BedrockSession bedrock) {
            if (bedrock.dismissAt >= 0 && tick > bedrock.dismissAt) closeSelection(player, true);
            else if (tick - bedrock.lastRefreshed >= BEDROCK_REFRESH_TICKS) {
                refreshBedrock(player, bedrock, context);
                if (tick % 20 == 0) hintBedrock(player, bedrock, context);
            }
            return;
        }
        if (session instanceof JavaSession java) {
            if (!context.javaHud() || java.confirmed < 0 && tick - java.openedAt > JAVA_SELECTION_TICKS) {
                closeSelection(player, true);
                if (context.javaHud()) GuiSound.CLOSE.play(player);
            } else if (java.confirmationRequestedAt >= 0 && tick - java.confirmationRequestedAt >= JAVA_CONFIRM_FALLBACK_TICKS) {
                confirmJava(player);
            } else {
                List<Slot> configured = context.configured();
                if (java.confirmed < 0) {
                    java.focus(player.getPosition().direction(), configured.size(), tick, true);
                    int selected = java.focus >= 0 && configured.get(java.focus).ready() ? java.focus : -1;
                    if (selected >= 0 && java.readyFocus != selected) GuiSound.RING_SWITCH.play(player);
                    java.readyFocus = selected;
                }
                renderJava(player, java, configured);
            }
        }
        if (context != null && context.javaHud() && context.holdSelect() && context.configured().size() > 1) {
            ItemStack[] projected = new ItemStack[SLOT_COUNT + 1];
            ItemStack weapon = context.weapon();
            String model = weapon.get(DataComponents.ITEM_MODEL, weapon.material().key().asString());
            projected[player.getHeldSlot()] = weapon.builder().material(Material.TRIDENT)
                    .set(DataComponents.ITEM_MODEL, model).build();
            projection.show(player, projected);
        } else projection.clear(player, player.isOnline());
    }

    private void refreshBedrock(Player player, BedrockSession session, Context context) {
        ItemStack[] view = new ItemStack[SLOT_COUNT + 1];
        for (int i = 0; i < SLOT_COUNT; i++) {
            Slot slot = context.slots().get(i);
            int cooldown = cooldownCount(slot.remainingTicks());
            view[i] = cooldown == 0 ? ActionRingIcons.icon(slot) : ItemStack.of(Material.CLOCK, cooldown)
                    .withCustomName(Component.text("クールタイム " + cooldown + "秒", NamedTextColor.YELLOW));
        }
        view[SLOT_COUNT] = context.weapon();
        projection.show(player, view);
        session.lastRefreshed = player.getAliveTicks();
    }

    private void hintBedrock(Player player, BedrockSession session, Context context) {
        Component hint;
        if (session.selected == SLOT_COUNT) {
            hint = Component.text("ホットバー1～8でスキルを選択｜左クリックで発動｜右クリックでキャンセル");
        } else {
            Slot slot = context.slots().get(session.selected);
            hint = slot.binding() == null || slot.name().equals(Component.empty())
                    ? Component.text("この枠に発動できるスキルがありません｜右クリックでキャンセル", NamedTextColor.YELLOW)
                    : Component.text("左クリックで「").append(slot.name())
                            .append(Component.text("」を発動｜右クリックでキャンセル"));
        }
        player.sendActionBar(hint);
    }

    private void renderJava(Player player, JavaSession session, List<Slot> slots) {
        session.hud.render(player, slots, session.focus, session.confirmed, session.openedAt,
                session.focusedAt, session.confirmedAt, player.getAliveTicks());
    }

    public boolean isSelectingBedrock(Player player) {
        return player != null && sessions.get(player) instanceof BedrockSession;
    }

    public boolean isSelectingJava(Player player) {
        return player != null && sessions.get(player) instanceof JavaSession;
    }

    private void closeSelection(Player player, boolean restore) {
        pendingBlockUse.remove(player);
        Session removed = sessions.remove(player);
        if (removed instanceof BedrockSession) {
            projection.clear(player, restore);
            if (restore) {
                player.sendPacket(new HeldItemChangePacket(player.getHeldSlot()));
                player.sendActionBar(Component.empty());
                CombatDisplay.invalidateHud(player);
            }
        } else if (removed instanceof JavaSession java && restore) {
            java.hud.clear(player);
            CombatDisplay.invalidateHud(player);
        }
    }

    private boolean castSlot(Player player, Slot slot) {
        if (slot.binding() == null || !cast.test(player, slot.binding())) return false;
        player.playSound(CAST);
        return true;
    }

    private void unset(Player player) {
        GuiSound.DENY.play(player);
        sendSystem(player, "action_ring_skill_unset",
                "&eアクションスキルを設定してください。スキルマネージャーを開く",
                ClickEvent.runCommand("/skill gui"));
    }

    private void sendSystem(Player player, String key, String fallback, ClickEvent clickEvent) {
        if (!player.isOnline()) return;
        String lang = language.apply(player);
        Component body;
        if (messages != null) {
            String raw = messages.textOrDefault(lang, key, fallback);
            body = MessageCatalog.legacy(raw);
            if (clickEvent != null) body = body.clickEvent(clickEvent);
            messages.sendSystemBody(player, lang, body);
        } else {
            body = MessageCatalog.legacy(fallback);
            if (clickEvent != null) body = body.clickEvent(clickEvent);
            player.sendMessage(MessageCatalog.withDefaultSystemPrefix(body));
        }
    }

    private boolean bedrockCoolingDown(Player player) {
        Long previous = lastBedrockClick.get(player);
        return previous != null && player.getAliveTicks() - previous < BEDROCK_CLICK_INTERVAL;
    }

    static int cooldownCount(long ticks) {
        return ticks <= 0 ? 0 : (int) Math.min(64, 1 + (ticks - 1) / 20);
    }

    private static boolean sameWeapon(ItemStack before, ItemStack now) {
        String item = before.getTag(ITEM_ID);
        return item == null ? before.equals(now) : item.equals(now.getTag(ITEM_ID))
                && Objects.equals(before.getTag(INSTANCE_ID), now.getTag(INSTANCE_ID));
    }

    private static void acknowledge(Player player, int sequence) {
        player.sendPacket(new AcknowledgeBlockChangePacket(sequence));
    }

    private static Sound sound(String key, float volume, float pitch) {
        return Sound.sound(Key.key(key), Sound.Source.PLAYER, volume, pitch);
    }
}
