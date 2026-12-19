package dev.astralrecord.server.feature.quest.record;

import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.GuiResourcePackIcons;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.ResolvableProfile;

/** 冒険記録で一覧と詳細に共通する Mob の頭アイコンを構築する。 */
public final class AdventureRecordMobIcon {
    private static final String ROLE_PREFIX = "mob_head_";
    private static final String TOOLTIP_STYLE = "astralrecord:shared_item";

    private static final Map<String, Material> VANILLA_HEADS = Map.of(
            "ZOMBIE", Material.ZOMBIE_HEAD,
            "SKELETON", Material.SKELETON_SKULL,
            "WITHER_SKELETON", Material.WITHER_SKELETON_SKULL,
            "CREEPER", Material.CREEPER_HEAD,
            "ENDER_DRAGON", Material.DRAGON_HEAD,
            "PIGLIN", Material.PIGLIN_HEAD);

    private static final Map<String, String> BOSS_HEAD_ROLES = Map.of(
            "midgard_savanna_sunbird", "mob_head_sunbird",
            "selenea_eclipse_witch", "mob_head_selenea",
            "orrery_heart_nyxeron", "mob_head_nyxeron");

    private AdventureRecordMobIcon() {}

    public static ItemStack create(String mobId, String entityType, String icon, String iconModel, String iconTexture,
                            String variantKind, Component name, List<Component> lore) {
        String normalizedEntity = entityType == null ? "" : entityType.trim().toUpperCase(Locale.ROOT);
        Material configured = parseMaterial(icon);

        if (configured == Material.PLAYER_HEAD && iconTexture != null && !iconTexture.isBlank()) {
            UUID uuid = UUID.nameUUIDFromBytes(iconTexture.getBytes(StandardCharsets.UTF_8));
            GameProfile profile = new GameProfile(uuid, "MobHead",
                    List.of(new GameProfile.Property("textures", iconTexture.trim(), null)));
            return themed(ItemStack.of(Material.PLAYER_HEAD).withCustomName(name).withLore(lore)
                    .with(DataComponents.PROFILE, new ResolvableProfile(profile)));
        }

        if (iconModel != null && iconModel.startsWith(ROLE_PREFIX)
                && GuiResourcePackIcons.modelId(iconModel, Material.PAPER) != null) {
            return themed(GuiResourcePackIcons.apply(iconModel,
                    ItemStack.of(Material.PAPER).withCustomName(name).withLore(lore)));
        }

        if (configured != null && VANILLA_HEADS.containsValue(configured)) {
            return themed(ItemStack.of(configured).withCustomName(name).withLore(lore));
        }

        Material vanillaHead = VANILLA_HEADS.get(normalizedEntity);
        if (vanillaHead != null) {
            return themed(ItemStack.of(vanillaHead).withCustomName(name).withLore(lore));
        }

        String bossRole = mobId == null ? null : BOSS_HEAD_ROLES.get(mobId);
        if (bossRole != null && GuiResourcePackIcons.modelId(bossRole, Material.PAPER) != null) {
            return themed(GuiResourcePackIcons.apply(bossRole,
                    ItemStack.of(Material.PAPER).withCustomName(name).withLore(lore)));
        }

        String variantRole = variantRole(normalizedEntity, variantKind);
        if (variantRole != null && GuiResourcePackIcons.modelId(variantRole, Material.PAPER) != null) {
            return themed(GuiResourcePackIcons.apply(variantRole,
                    ItemStack.of(Material.PAPER).withCustomName(name).withLore(lore)));
        }

        if (!normalizedEntity.isEmpty()) {
            String entityRole = ROLE_PREFIX + normalizedEntity.toLowerCase(Locale.ROOT);
            if (GuiResourcePackIcons.modelId(entityRole, Material.PAPER) != null) {
                return themed(GuiResourcePackIcons.apply(entityRole,
                        ItemStack.of(Material.PAPER).withCustomName(name).withLore(lore)));
            }
        }

        Material fallback = configured == null ? Material.ZOMBIE_HEAD : configured;
        return themed(ItemStack.of(fallback).withCustomName(name).withLore(lore));
    }

    private static String variantRole(String entityType, String variantKind) {
        String kind = variantKind == null ? "" : variantKind.trim().toUpperCase(Locale.ROOT);
        return switch (entityType) {
            case "MOOSHROOM" -> "BROWN".equals(kind) ? ROLE_PREFIX + "mooshroom_brown" : null;
            case "PARROT" -> switch (kind) {
                case "GREEN" -> ROLE_PREFIX + "parrot_green";
                case "GRAY" -> ROLE_PREFIX + "parrot_gray";
                default -> null;
            };
            case "RABBIT" -> "BROWN".equals(kind) ? ROLE_PREFIX + "rabbit_brown" : null;
            default -> null;
        };
    }

    private static Material parseMaterial(String name) {
        if (name == null || name.isBlank()) return null;
        return Material.fromKey(name.trim().toLowerCase(Locale.ROOT));
    }

    private static ItemStack themed(ItemStack item) {
        return ActionMenu.control(item).with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE);
    }
}
