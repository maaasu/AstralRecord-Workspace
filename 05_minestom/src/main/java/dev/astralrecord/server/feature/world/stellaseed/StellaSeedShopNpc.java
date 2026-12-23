package dev.astralrecord.server.feature.world.stellaseed;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.economy.currency.EconomySettlement;
import dev.astralrecord.server.feature.economy.currency.GoldCurrency;
import dev.astralrecord.server.feature.inventory.persistence.InventoryItemGrant;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.feature.world.NpcSkin;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.avatar.MannequinMeta;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;

/**
 * ステラシード拠点（測量卓のそば）に配置する専用商人 NPC。
 * スキンは runtime/stella-seed/shop-npc-skin.json（{"texture": "...", "signature": "..."}）へ配置するだけで
 * 後から差し替えられる。無印の観測盤と、ゴールド購入型のステラの種を販売する。
 */
final class StellaSeedShopNpc {
    static final long PRICE_PLAIN_DISC = 500L;
    static final long PRICE_SHOP_SEED = 300L;
    private static final String SKIN_FILE_NAME = "shop-npc-skin.json";

    private final Entity body;
    private final Entity hitbox;
    private final Entity label;

    private StellaSeedShopNpc(Entity body, Entity hitbox, Entity label) {
        this.body = body;
        this.hitbox = hitbox;
        this.label = label;
    }

    static StellaSeedShopNpc spawn(Instance instance, Pos pos, Path stellaDataFolder, Set<Entity> registry) {
        LivingEntity npc = new LivingEntity(EntityType.MANNEQUIN);
        npc.setNoGravity(true);
        npc.setInvulnerable(true);
        JsonObject skinJson = loadSkinConfig(stellaDataFolder);
        if (skinJson != null) {
            NpcSkin.profile(UUID.nameUUIDFromBytes("stella-seed-shop-npc".getBytes(StandardCharsets.UTF_8)), skinJson)
                    .ifPresent(profile -> npc.editEntityMeta(MannequinMeta.class, meta -> meta.setProfile(profile)));
        }
        ServerExceptions.observe("StellaSeedShopNpc#spawnBody", npc.setInstance(instance, pos));

        Entity hitbox = new Entity(EntityType.INTERACTION);
        hitbox.setNoGravity(true);
        hitbox.editEntityMeta(InteractionMeta.class, meta -> {
            meta.setWidth(0.9f);
            meta.setHeight(2.0f);
            meta.setResponse(true);
        });
        ServerExceptions.observe("StellaSeedShopNpc#spawnHitbox", hitbox.setInstance(instance, pos));

        Entity label = new Entity(EntityType.TEXT_DISPLAY);
        label.setNoGravity(true);
        label.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(Component.text("ステラ観測商人", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.newline())
                    .append(Component.text("クリックして観測盤・種を購入", NamedTextColor.GRAY)));
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setBackgroundColor(0x6604101C);
            meta.setViewRange(1.8f);
        });
        ServerExceptions.observe("StellaSeedShopNpc#spawnLabel", label.setInstance(instance, pos.add(0.0, 2.35, 0.0)));

        registry.add(npc);
        registry.add(hitbox);
        return new StellaSeedShopNpc(npc, hitbox, label);
    }

    void destroy(Set<Entity> registry) {
        registry.remove(body);
        registry.remove(hitbox);
        if (!body.isRemoved()) body.remove();
        if (!hitbox.isRemoved()) hitbox.remove();
        if (!label.isRemoved()) label.remove();
    }

    static void openShop(Player player, EconomySettlement settlement, Consumer<Component> notify) {
        if (settlement == null) {
            notify.accept(Component.text("ショップを準備中です。", NamedTextColor.RED));
            return;
        }
        settlement.read(player,
                view -> renderShop(player, settlement, view, notify),
                failure -> {
                    GuiSound.DENY.play(player);
                    notify.accept(Component.text("所持品を読み込めませんでした: " + failure.getMessage(), NamedTextColor.RED));
                });
    }

    private static void renderShop(
            Player player,
            EconomySettlement settlement,
            View view,
            Consumer<Component> notify) {
        long gold = GoldCurrency.balance(view);
        ActionMenu menu = new ActionMenu(
                InventoryType.CHEST_3_ROW,
                Component.text("ステラ観測商人", NamedTextColor.GOLD, TextDecoration.BOLD));
        ItemStack filler = ActionMenu.control(ItemStack.of(Material.GRAY_STAINED_GLASS_PANE)
                .with(DataComponents.CUSTOM_NAME, Component.text(" ")));
        for (int slot = 0; slot < 27; slot++) menu.setItemStack(slot, filler);

        // 所持ゴールド表示
        menu.setItemStack(4, ActionMenu.control(ItemStack.of(Material.GOLD_INGOT)
                .with(DataComponents.CUSTOM_NAME, Component.text("所持ゴールド: " + gold + " G", NamedTextColor.GOLD, TextDecoration.BOLD))
                .with(DataComponents.LORE, List.of(
                        Component.text("バッグ空き枠: " + InventoryItemGrant.freeBagSlots(view), NamedTextColor.GRAY)))));

        // 商品1: 無印の観測盤
        menu.button(11,
                ItemStack.of(StellaItemData.Kind.OBSERVATION_DISC.icon)
                        .with(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(
                                List.of((float) StellaItemData.CMD_OBSERVATION_DISC), List.of(), List.of(), List.of()))
                        .with(DataComponents.CUSTOM_NAME, Component.text("無印の観測盤", NamedTextColor.AQUA, TextDecoration.BOLD))
                        .with(DataComponents.LORE, List.of(
                                Component.text("価格: " + PRICE_PLAIN_DISC + " G", gold >= PRICE_PLAIN_DISC ? NamedTextColor.YELLOW : NamedTextColor.RED),
                                Component.empty(),
                                Component.text("効果なし・許容死亡回数 0回（1回死亡で失敗）", NamedTextColor.GRAY),
                                Component.text("星標の中央にセットして挑戦を開く必須キーです。", NamedTextColor.GRAY),
                                Component.empty(),
                                Component.text("左クリックで購入", NamedTextColor.GREEN))),
                () -> purchasePlainDisc(player, settlement, view, notify));

        // 商品2: ステラの種（ゴールド購入型・控えめランダム）
        menu.button(15,
                ItemStack.of(StellaItemData.Kind.STELLA_SEED.icon)
                        .with(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(
                                List.of((float) StellaItemData.CMD_STELLA_SEED), List.of(), List.of(), List.of()))
                        .with(DataComponents.CUSTOM_NAME, Component.text("ステラの種（購入型・ランダム）", NamedTextColor.GREEN, TextDecoration.BOLD))
                        .with(DataComponents.LORE, List.of(
                                Component.text("価格: " + PRICE_SHOP_SEED + " G", gold >= PRICE_SHOP_SEED ? NamedTextColor.YELLOW : NamedTextColor.RED),
                                Component.empty(),
                                Component.text("成長度 1 / ランダム能力（控えめ）または無能力", NamedTextColor.GRAY),
                                Component.text("※ドロップ獲得の種より数値は控えめです。", NamedTextColor.DARK_GRAY),
                                Component.empty(),
                                Component.text("左クリックで購入", NamedTextColor.GREEN))),
                () -> purchaseShopSeed(player, settlement, view, notify));

        if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu current
                && current.refreshFrom(menu)) {
            BedrockInventoryBridge.refresh(player, current);
        } else if (BedrockInventoryBridge.open(player, menu) != null) {
            GuiSound.OPEN.play(player);
        }
    }

    private static void purchasePlainDisc(
            Player player,
            EconomySettlement settlement,
            View expected,
            Consumer<Component> notify) {
        StellaItemData.Instance created = StellaItemData.createPlainDisc();
        settlement.local(player, expected,
                (working, op) -> {
                    if (GoldCurrency.balance(working) < PRICE_PLAIN_DISC) {
                        throw new InventoryStore.InvalidMove("ゴールドが不足しています（必要: " + PRICE_PLAIN_DISC + "G）");
                    }
                    View paid = GoldCurrency.change(working, -PRICE_PLAIN_DISC, op);
                    return InventoryItemGrant.grantStellaItem(
                            paid, created.instanceId(), created.kind().itemId,
                            created.toDetailsJson(), created.toSnapshotPayload(), op);
                },
                () -> {
                    GuiSound.CONFIRM.play(player);
                    notify.accept(Component.text("無印の観測盤を " + PRICE_PLAIN_DISC + "G で購入しました。", NamedTextColor.AQUA));
                    openShop(player, settlement, notify);
                },
                failure -> {
                    GuiSound.DENY.play(player);
                    notify.accept(Component.text("購入できませんでした: " + failure.getMessage(), NamedTextColor.RED));
                });
    }

    private static void purchaseShopSeed(
            Player player,
            EconomySettlement settlement,
            View expected,
            Consumer<Component> notify) {
        StellaItemData.Instance created = StellaItemData.rollSeedFromGoldShop(ThreadLocalRandom.current());
        settlement.local(player, expected,
                (working, op) -> {
                    if (GoldCurrency.balance(working) < PRICE_SHOP_SEED) {
                        throw new InventoryStore.InvalidMove("ゴールドが不足しています（必要: " + PRICE_SHOP_SEED + "G）");
                    }
                    View paid = GoldCurrency.change(working, -PRICE_SHOP_SEED, op);
                    return InventoryItemGrant.grantStellaItem(
                            paid, created.instanceId(), created.kind().itemId,
                            created.toDetailsJson(), created.toSnapshotPayload(), op);
                },
                () -> {
                    GuiSound.CONFIRM.play(player);
                    String abilitySummary = created.abilities().isEmpty()
                            ? "能力なし"
                            : created.abilities().getFirst().type().formatBenefit(created.abilities().getFirst().value());
                    notify.accept(Component.text("ステラの種 [成長度 1]（" + abilitySummary + "）を " + PRICE_SHOP_SEED + "G で購入しました。",
                            NamedTextColor.GREEN));
                    openShop(player, settlement, notify);
                },
                failure -> {
                    GuiSound.DENY.play(player);
                    notify.accept(Component.text("購入できませんでした: " + failure.getMessage(), NamedTextColor.RED));
                });
    }

    private static JsonObject loadSkinConfig(Path stellaDataFolder) {
        if (stellaDataFolder == null) return null;
        Path file = stellaDataFolder.resolve(SKIN_FILE_NAME);
        if (!Files.isRegularFile(file)) return null;
        try {
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            var parsed = JsonParser.parseString(raw);
            return parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
        } catch (IOException | RuntimeException failure) {
            ServerExceptions.report("StellaSeedShopNpc#loadSkinConfig", failure);
            return null;
        }
    }
}
