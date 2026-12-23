package dev.astralrecord.server.feature.world.stellaseed;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.economy.currency.EconomySettlement;
import dev.astralrecord.server.feature.economy.currency.GoldCurrency;
import dev.astralrecord.server.feature.inventory.persistence.InventoryItemGrant;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.feature.world.NpcSkin;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.item.ItemAppearance;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.avatar.MannequinMeta;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;

/**
 * ステラシード拠点（測量卓のそば）に配置する専用商人 NPC。
 * 他 NPC（Worlds#place）と同じ Mannequin + Interaction(0.6x1.8) + 影付き透明名札(高さ+2.0) 構造で生成し、
 * マスター定義 40_filebase/40.features.mob/npc/v1.stella_merchant.yml（Mob/stella_merchant）の
 * 名前・スキンを参照する（未配信時は同一スキンをフォールバック使用）。
 */
final class StellaSeedShopNpc {
    static final String NPC_MASTER_ID = "stella_merchant";
    static final long PRICE_PLAIN_DISC = 500L;
    static final long PRICE_SHOP_SEED = 300L;

    private static final String FALLBACK_NAME = "&6ステラ観測商人";
    private static final String FALLBACK_SKIN_TEXTURE =
            "ewogICJ0aW1lc3RhbXAiIDogMTc5Nzk2NDg5ODc5NSwKICAicHJvZmlsZUlkIiA6ICI3Mjc2ZThmYzVkNjE0ODNjYmMwN2IxYjIzNjI3MDA4ZSIsCiAgInByb2ZpbGVOYW1lIiA6ICJXYWJvV2ViaSIsCiAgInNpZ25hdHVyZVJlcXVpcmVkIiA6IHRydWUsCiAgInRleHR1cmVzIiA6IHsKICAgICJTS0lOIiA6IHsKICAgICAgInVybCIgOiAiaHR0cDovL3RleHR1cmVzLm1pbmVjcmFmdC5uZXQvdGV4dHVyZS9mODE3MDNkODRjODE0MDc3ZjI3NDliNDE3NGIzYWM2OTA5NTM1NDc2MzUyNGQyMmNlMDgxZWJlNTdjMmY3NDRkIiwKICAgICAgIm1ldGFkYXRhIiA6IHsKICAgICAgICAibW9kZWwiIDogInNsaW0iCiAgICAgIH0KICAgIH0KICB9Cn0=";
    private static final String FALLBACK_SKIN_SIGNATURE =
            "XZBZVNWDWMgdvqVUqteAw3Lx9f3AM5ZDbbOOIQD9OurzNnVmQCikTwK96p0p/nnWyc7VGZau2q5wQy9Ogw/3HXYA+xfSjv420HbRrCItTuTPpH7WT/zMZTtQ4DRuThhQUhcCHMiEt6i1W7QCJB2uasZ2fgSj7LXcD84HOljO7l3lvn/AscFTrn8PbkvjZEVb3PLZaR2OmU+NyKgsNldSMPbJKyyGihpNvN7cD+W8IaEU6C4iaHfy9vtt7nKLwsIKYuVbsAxyVnk8F0TqM0SMk5k5H2B2iPDSOAKxr7GCusO752wHJPq0V4IieVi/Q2q9WG0y91J8G1J5DMlTL/IsC7cppcG6f4Xg5Ynm7BXZ1Dg6bAIzVWfOzyWKqLY7wqOpTr6vKDr9g/WGMWDoV6pIbES45F4uaarD6ApOti74zR8rXmwPlEgeqxxqgePzlUUumnElBVZHR9eBW+pv9NvgNMEcCZHpsIqxjlXJ3DY9VIRjF/3w8uq9oHWhGWNdaPjirMlPSSWygC+rDiQTHnVdBIBhCkal0cwBviTZwRfmy+Y14i7jxGnwp/k7CFcE3MSpC9RlXXIcpcQOCzxEkmBii4hz4c20g630VdwAQ8zRa5Gq/ZBFFklbw67ZC9EephodG7LrOJ6MtNijMFSVrnKCtMJpfZZt9Wg9PYzkGGHOJ/g=";

    private final Entity body;
    private final Entity hitbox;
    private final Entity label;

    private StellaSeedShopNpc(Entity body, Entity hitbox, Entity label) {
        this.body = body;
        this.hitbox = hitbox;
        this.label = label;
    }

    static StellaSeedShopNpc spawn(Instance instance, Pos pos, UUID ownerUserId, JsonObject master, Set<Entity> registry) {
        String key = "astralrecord:npc:" + NPC_MASTER_ID + ":" + (ownerUserId == null ? UUID.randomUUID() : ownerUserId);
        UUID uuid = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
        LivingEntity npc = new LivingEntity(EntityType.MANNEQUIN, uuid);
        npc.setInvulnerable(true);
        npc.setHasPhysics(false);
        npc.setNoGravity(true);
        npc.setSilent(true);
        if (npc.getEntityMeta() instanceof MannequinMeta mannequin) {
            mannequin.setImmovable(true);
            mannequin.setDescription(null);
            JsonElement skin = master != null && master.has("skin") ? master.get("skin") : fallbackSkinJson();
            NpcSkin.profile(uuid, skin).ifPresent(mannequin::setProfile);
        }
        ServerExceptions.observe("StellaSeedShopNpc#spawnBody", npc.setInstance(instance, pos));

        Entity hitbox = new Entity(EntityType.INTERACTION);
        hitbox.setBoundingBox(0.6, 1.8, 0.6);
        hitbox.setHasPhysics(false);
        hitbox.setNoGravity(true);
        hitbox.editEntityMeta(InteractionMeta.class, meta -> {
            meta.setWidth(0.6f);
            meta.setHeight(1.8f);
            meta.setResponse(true);
        });
        ServerExceptions.observe("StellaSeedShopNpc#spawnHitbox", hitbox.setInstance(instance, pos));

        String rawName = master != null && master.has("name") && master.get("name").isJsonPrimitive()
                ? master.get("name").getAsString()
                : FALLBACK_NAME;
        Component displayName = LegacyComponentSerializer.legacyAmpersand().deserialize(rawName.replace('§', '&'));
        Entity label = new Entity(EntityType.TEXT_DISPLAY);
        label.setNoGravity(true);
        label.setHasPhysics(false);
        label.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(displayName);
            meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.CENTER);
            meta.setLineWidth(240);
            meta.setViewRange(1f);
            meta.setShadow(true);
            meta.setUseDefaultBackground(false);
            meta.setBackgroundColor(0);
            meta.setSeeThrough(false);
        });
        ServerExceptions.observe("StellaSeedShopNpc#spawnLabel", label.setInstance(instance, pos.add(0.0, 2.0, 0.0)));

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
                ItemAppearance.hideVanillaTooltip(ItemStack.of(StellaItemData.Kind.OBSERVATION_DISC.icon)
                        .with(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(
                                List.of((float) StellaItemData.CMD_OBSERVATION_DISC), List.of(), List.of(), List.of()))
                        .with(DataComponents.CUSTOM_NAME, Component.text("無印の観測盤", NamedTextColor.AQUA, TextDecoration.BOLD))
                        .with(DataComponents.LORE, List.of(
                                Component.text("価格: " + PRICE_PLAIN_DISC + " G", gold >= PRICE_PLAIN_DISC ? NamedTextColor.YELLOW : NamedTextColor.RED),
                                Component.empty(),
                                Component.text("効果なし・許容死亡回数 0回（1回死亡で失敗）", NamedTextColor.GRAY),
                                Component.text("星標の中央にセットして挑戦を開く必須キーです。", NamedTextColor.GRAY),
                                Component.empty(),
                                Component.text("左クリックで購入", NamedTextColor.GREEN)))),
                () -> purchasePlainDisc(player, settlement, view, notify));

        // 商品2: ステラの種（ゴールド購入型・控えめランダム）
        menu.button(15,
                ItemAppearance.hideVanillaTooltip(ItemStack.of(StellaItemData.Kind.STELLA_SEED.icon)
                        .with(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(
                                List.of((float) StellaItemData.CMD_STELLA_SEED), List.of(), List.of(), List.of()))
                        .with(DataComponents.CUSTOM_NAME, Component.text("ステラの種（購入型・ランダム）", NamedTextColor.GREEN, TextDecoration.BOLD))
                        .with(DataComponents.LORE, List.of(
                                Component.text("価格: " + PRICE_SHOP_SEED + " G", gold >= PRICE_SHOP_SEED ? NamedTextColor.YELLOW : NamedTextColor.RED),
                                Component.empty(),
                                Component.text("成長度 1 / ランダム能力（控えめ）または無能力", NamedTextColor.GRAY),
                                Component.text("※ドロップ獲得の種より数値は控えめです。", NamedTextColor.DARK_GRAY),
                                Component.empty(),
                                Component.text("左クリックで購入", NamedTextColor.GREEN)))),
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

    static JsonObject loadMaster(MasterData.Source source) {
        if (source == null) return null;
        try {
            JsonElement raw = source.get("Mob/" + NPC_MASTER_ID);
            return raw != null && raw.isJsonObject() ? raw.getAsJsonObject() : null;
        } catch (IOException | RuntimeException failure) {
            ServerExceptions.report("StellaSeedShopNpc#loadMaster", failure);
            return null;
        }
    }

    private static JsonObject fallbackSkinJson() {
        JsonObject skin = new JsonObject();
        skin.addProperty("texture", FALLBACK_SKIN_TEXTURE);
        skin.addProperty("signature", FALLBACK_SKIN_SIGNATURE);
        return skin;
    }
}
