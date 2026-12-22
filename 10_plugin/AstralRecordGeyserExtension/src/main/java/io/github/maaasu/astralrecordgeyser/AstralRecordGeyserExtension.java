package io.github.maaasu.astralrecordgeyser;

import org.geysermc.event.PostOrder;
import org.geysermc.event.subscribe.Subscribe;
import org.geysermc.geyser.api.connection.GeyserConnection;
import org.geysermc.geyser.api.entity.custom.CustomEntityDefinition;
import org.geysermc.geyser.api.entity.data.GeyserEntityDataTypes;
import org.geysermc.geyser.api.entity.type.GeyserEntity;
import org.geysermc.geyser.api.event.bedrock.SessionDisconnectEvent;
import org.geysermc.geyser.api.event.bedrock.SessionLoadResourcePacksEvent;
import org.geysermc.geyser.api.event.bedrock.SessionLoginEvent;
import org.geysermc.geyser.api.event.java.ServerSpawnEntityEvent;
import org.geysermc.geyser.api.event.java.ServerTransferEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineCustomItemsEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineCustomSkullsEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineCustomSkullsEvent.SkullTextureType;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineEntitiesEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineEntityPropertiesEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserPostInitializeEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserShutdownEvent;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.util.Identifier;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.Optional;

import java.util.LinkedHashSet;
import java.util.UUID;

/** AstralRecord のヘッド、アイテム、Bedrock 向け専用エンティティを Geyser へ登録します。 */
public final class AstralRecordGeyserExtension implements Extension {
    private static final Identifier TEXT_DISPLAY = Identifier.of("minecraft", "text_display");
    private static final Identifier DROPPED_ITEM = Identifier.of("minecraft", "item");
    private static final Identifier PARROT = Identifier.of("minecraft", "parrot");
    private static final long ARCHMAGE_PHOENIX_MARKER = 0x415250484F454E58L;
    private static final long COMBAT_RESULT_TAG = 0xa57ac2e570000001L;
    private static final CustomEntityDefinition COMBAT_RESULT =
        CustomEntityDefinition.of(Identifier.of("astralrecord", "combat_result"));
    private static final String QUEST_HUD_KEY = "astralrecord_quest_hud";
    private static final ClassValue<Optional<Method>> JSON_UI_SENDERS = new ClassValue<>() {
        @Override
        protected Optional<Method> computeValue(Class<?> connectionType) {
            // 公開APIにはTIP送信がないため、Geyser本体のJSON UI送信口がある場合だけ使用します。
            try {
                return Optional.of(connectionType.getMethod("sendJsonUIData", String.class, String.class));
            } catch (NoSuchMethodException | LinkageError ignored) {
                return Optional.empty();
            }
        }
    };
    private final LatchedTipDelivery questHudDelivery = new LatchedTipDelivery();
    private final DamagePackDistribution damagePacks = new DamagePackDistribution(this);
    private CustomEntityDefinition archmagePhoenixDefinition;
    private CustomEntityDefinition damageNumberDefinition;
    private DamageNumberEntity damageNumberProperties;
    private CustomEntityDefinition actionRingDefinition;
    private ActionRingEntity actionRingProperties;
    private CustomEntityDefinition actionRingPanelDefinition;
    private ActionRingPanelEntity actionRingPanelProperties;
    private CustomEntityDefinition weaponAttackDefinition;
    private WeaponAttackEntity weaponAttackProperties;
    private CustomEntityDefinition skillEffectDefinition;
    private SkillEffectEntity skillEffectProperties;
    private FishingVisualEntity fishingVisuals;
    private CombatRewardPlaqueEntity combatRewardPlaque;
    // Paper のボス用 UUID マーカー。並びは本体・技・モーション。
    private final BossDisplay sunbird = new BossDisplay("sunbird", "parrot",
        0x41535453554e4231L, 0x41535453554e4631L, 0x41535453554e4d31L, 5, 3,
        DamagePack::sunbird, DamagePack::sunbirdMotion);
    private final BossDisplay selenea = new BossDisplay("selenea", "witch",
        0x41535453454c4231L, 0x41535453454c4631L, 0x41535453454c4d31L, 12, 4,
        DamagePack::selenea, DamagePack::selenea);
    // ASTNYXB1 / ASTNYXF1 / ASTNYXM1。技の形状は0～23、姿勢は0～4。技は残りtickや隙間の配置を param で受け取る。
    private final BossDisplay nyxeron = new BossDisplay("nyxeron", "iron_golem",
        0x4153544e59584231L, 0x4153544e59584631L, 0x4153544e59584d31L, 23, 4,
        DamagePack::nyxeron, DamagePack::nyxeron, true);
    // ASTMOSS1 / ASTMOSF1 / ASTMOSM1 (MossZombiePackDisplay)。苔の演出は0～4、攻撃姿勢は0～3。
    private final BossDisplay mossZombie = new BossDisplay("midgard_moss_zombie", "zombie",
        0x4153544D4F535331L, 0x4153544D4F534631L, 0x4153544D4F534D31L, 4, 3,
        DamagePack::mossZombie, DamagePack::mossZombie);
    private WorldDisplayEntity worldDisplays;
    private CustomEntityDefinition receptionDisplayDefinition;
    private ReceptionDisplayEntity receptionDisplays;
    private CustomEntityDefinition dungeonReturnPortalDefinition;
    private DungeonReturnPortalEntity dungeonReturnPortals;
    private CustomEntityDefinition stellaSeedPortalDefinition;
    private StellaSeedPortalEntity stellaSeedPortals;
    private CustomEntityDefinition stellaMapTableDefinition;
    private StellaMapTableEntity stellaMapTables;
    private HeldWeaponModelDisplay heldWeaponModels;

    @Subscribe
    public void onDefineCustomItems(GeyserDefineCustomItemsEvent event) {
        damagePacks.defineItems(event);
    }

    @Subscribe
    public void onDefineEntities(GeyserDefineEntitiesEvent event) {
        var definition = DamageNumberEntity.definition();
        event.register(definition);
        damageNumberDefinition = definition;
        var ringDefinition = ActionRingEntity.definition();
        event.register(ringDefinition);
        actionRingDefinition = ringDefinition;
        var panelDefinition = ActionRingPanelEntity.definition();
        event.register(panelDefinition);
        actionRingPanelDefinition = panelDefinition;
        var attackDefinition = WeaponAttackEntity.definition();
        event.register(attackDefinition);
        weaponAttackDefinition = attackDefinition;
        var effectDefinition = SkillEffectEntity.definition();
        event.register(effectDefinition);
        skillEffectDefinition = effectDefinition;
        event.register(FishingVisualEntity.DEFINITION);
        event.register(COMBAT_RESULT);
        event.register(CombatRewardPlaqueEntity.DEFINITION);
        sunbird.register(event);
        mossZombie.register(event);
        event.register(WorldDisplayEntity.DEFINITION);
        var receptionDefinition = ReceptionDisplayEntity.definition();
        event.register(receptionDefinition);
        receptionDisplayDefinition = receptionDefinition;
        var returnPortalDefinition = DungeonReturnPortalEntity.definition();
        event.register(returnPortalDefinition);
        dungeonReturnPortalDefinition = returnPortalDefinition;
        var stellaPortalDefinition = StellaSeedPortalEntity.definition();
        event.register(stellaPortalDefinition);
        stellaSeedPortalDefinition = stellaPortalDefinition;
        stellaMapTableDefinition = StellaMapTableEntity.definition();
        event.register(stellaMapTableDefinition);
        selenea.register(event);
        nyxeron.register(event);
        var phoenix = CustomEntityDefinition.of(Identifier.of("astralrecord", "archmage_phoenix"));
        event.register(phoenix);
        archmagePhoenixDefinition = phoenix;
    }

    @Subscribe
    public void onDefineEntityProperties(GeyserDefineEntityPropertiesEvent event) {
        if (damageNumberDefinition != null) {
            damageNumberProperties = DamageNumberEntity.registerProperties(event);
        }
        if (actionRingDefinition != null) {
            actionRingProperties = ActionRingEntity.registerProperties(event);
        }
        if (actionRingPanelDefinition != null) {
            actionRingPanelProperties = ActionRingPanelEntity.registerProperties(event);
        }
        if (weaponAttackDefinition != null) {
            weaponAttackProperties = WeaponAttackEntity.registerProperties(event);
        }
        sunbird.registerProperties(event);
        mossZombie.registerProperties(event);
        selenea.registerProperties(event);
        nyxeron.registerProperties(event);
        if (skillEffectDefinition != null) {
            skillEffectProperties = SkillEffectEntity.registerProperties(event, skillEffectDefinition.identifier());
        }
        fishingVisuals = FishingVisualEntity.registerProperties(event);
        combatRewardPlaque = CombatRewardPlaqueEntity.registerProperties(event);
        worldDisplays = WorldDisplayEntity.registerProperties(event);
        if (receptionDisplayDefinition != null) {
            receptionDisplays = ReceptionDisplayEntity.registerProperties(event, receptionDisplayDefinition.identifier());
        }
        if (dungeonReturnPortalDefinition != null) {
            dungeonReturnPortals = DungeonReturnPortalEntity.registerProperties(event, dungeonReturnPortalDefinition.identifier());
        }
        if (stellaSeedPortalDefinition != null) {
            stellaSeedPortals = StellaSeedPortalEntity.registerProperties(event, stellaSeedPortalDefinition.identifier());
        }
        if (stellaMapTableDefinition != null) {
            stellaMapTables = StellaMapTableEntity.registerProperties(event, stellaMapTableDefinition.identifier());
        }
    }

    @Subscribe
    public void onDefineHeldWeaponProperty(GeyserDefineEntityPropertiesEvent event) {
        heldWeaponModels = new HeldWeaponModelDisplay(HeldWeaponModel.registerProperty(event));
    }

    @Subscribe
    public void onPostInitialize(GeyserPostInitializeEvent event) {
        if (!forcesResourcePacks()) {
            logger().error("AstralRecord Bedrock logins require Geyser gameplay.force-resource-packs: true.");
        }
        damagePacks.start();
        if (heldWeaponModels != null) heldWeaponModels.start();
    }

    @Subscribe
    public void onShutdown(GeyserShutdownEvent event) {
        questHudDelivery.clear();
        if (heldWeaponModels != null) heldWeaponModels.shutdown();
    }

    @Subscribe
    public void onLoadResourcePacks(SessionLoadResourcePacksEvent event) {
        damagePacks.register(event, forcesResourcePacks());
    }

    @Subscribe(postOrder = PostOrder.LAST, ignoreCancelled = true)
    public void onSessionLogin(SessionLoginEvent event) {
        var admission = damagePacks.onLogin(event.connection(), forcesResourcePacks());
        if (admission != RequiredPackAdmission.ALLOWED) {
            event.setCancelled(true, admission.disconnectReason());
        }
    }

    @Subscribe
    public void onDisconnect(SessionDisconnectEvent event) {
        String packFailureMessage = RequiredPackAdmission.packFailureMessage(event.disconnectReason());
        if (packFailureMessage != null) event.disconnectReason(packFailureMessage);
        questHudDelivery.forget(event.connection());
        damagePacks.disconnect(event.connection());
        if (heldWeaponModels != null) heldWeaponModels.disconnect(event.connection());
    }

    /**
     * Velocity上のAstralRecordProxyから、接続時に配布した効果音の対応状況を照会します。
     *
     * @param playerId 接続中プレイヤーのJava側UUID
     * @return ログインまで完了した接続のパックに専用効果音がある場合はtrue
     */
    public boolean hasChallengeCountdown(UUID playerId) {
        var connection = geyserApi().connectionByUuid(playerId);
        return connection != null && forcesResourcePacks() && damagePacks.challengeCountdownReady(connection);
    }

    /** @param playerId 接続UUID @return ダンジョンクリア音を使用できる場合 true */
    public boolean hasDungeonClearSound(UUID playerId) {
        var connection = geyserApi().connectionByUuid(playerId);
        return connection != null && forcesResourcePacks() && damagePacks.dungeonClearSoundReady(connection);
    }

    public boolean hasMobOverhead(UUID playerId) {
        var connection = geyserApi().connectionByUuid(playerId);
        return connection != null && forcesResourcePacks() && damagePacks.mobOverheadReady(connection);
    }

    /** 拡張後の卓を描画できる接続だけ、Proxy 経由で模型の操作を許可する。 */
    public boolean hasStellaMapTableV2(UUID playerId) {
        var connection = geyserApi().connectionByUuid(playerId);
        return connection != null && stellaMapTables != null && forcesResourcePacks()
            && damagePacks.stellaMapTableReady(connection, 2);
    }

    public boolean hasStellaMapTableV3(UUID playerId) {
        var connection = geyserApi().connectionByUuid(playerId);
        return connection != null && stellaMapTables != null && forcesResourcePacks()
            && damagePacks.stellaMapTableReady(connection, 3);
    }

    /**
     * 現在の統合版接続がレベルアップ音対応のパックを適用済みか確認します。
     *
     * @param playerId 接続のプレイヤー UUID
     * @return 対応パックの適用を確認済みなら true
     */
    public boolean hasLevelUpSounds(UUID playerId) {
        var connection = geyserApi().connectionByUuid(playerId);
        return connection != null && forcesResourcePacks() && damagePacks.levelUpSoundsReady(connection);
    }

    /** @param playerId 接続UUID @return 専用効果音を使用できる場合true */
    public boolean hasGameplaySounds(UUID playerId) {
        var connection = geyserApi().connectionByUuid(playerId);
        return connection != null && damagePacks.gameplaySoundsReady(connection);
    }

    /**
     * Velocity 上の AstralRecordProxy に通常攻撃の軌跡・着弾の対応状況を返します。
     * @param playerId 接続中プレイヤーのJava側UUID
     * @return 接続時のパックに追加演出が揃い、ログインまで完了していればtrue
     */
    public boolean hasWeaponAttackProjectiles(UUID playerId) {
        var connection = geyserApi().connectionByUuid(playerId);
        return weaponAttackProperties != null && connection != null
            && damagePacks.weaponAttackReady(connection, WeaponAttackEntity.MAX_STYLE);
    }

    /**
     * Velocity 上の AstralRecordProxy に固定UVのプレイヤースキル演出の対応状況を返します。
     * @param playerId 接続中プレイヤーの Java 側 UUID
     * @return ログインを完了した接続に対応パックを配布していれば true
     */
    public boolean hasSkillEffectsV2(UUID playerId) {
        var connection = geyserApi().connectionByUuid(playerId);
        return skillEffectProperties != null && connection != null && damagePacks.skillEffectsV2Ready(connection);
    }

    /**
     * @param playerId 接続中プレイヤーの Java 側 UUID
     * @return セレネアの描画に対応するパックを登録し、ログインまで完了した場合は true
     */
    public boolean hasSelenea(UUID playerId) {
        var connection = geyserApi().connectionByUuid(playerId);
        return connection != null && selenea.ready(damagePacks, connection);
    }

    /** 現在の接続で互換版の釣り表示パックが必須として適用済みの場合だけ通知します。 */
    public boolean hasFishingVisuals(UUID playerId) {
        var connection = geyserApi().connectionByUuid(playerId);
        return fishingVisuals != null && connection != null && forcesResourcePacks()
            && damagePacks.fishingVisualsReady(connection);
    }

    /**
     * @param playerId 接続中プレイヤーの Java 側 UUID
     * @return 天球心臓ニクセロンの描画に対応するパックを登録し、ログインまで完了した場合は true
     */
    public boolean hasNyxeron(UUID playerId) {
        var connection = geyserApi().connectionByUuid(playerId);
        return connection != null && nyxeron.ready(damagePacks, connection);
    }

    /**
     * @param playerId 接続中プレイヤーの Java 側 UUID
     * @return フェニックスを描画できるパックを強制配布し、ログインを完了した場合は true
     */
    public boolean hasArchmagePhoenix(UUID playerId) {
        var connection = geyserApi().connectionByUuid(playerId);
        return archmagePhoenixDefinition != null && connection != null && damagePacks.archmagePhoenixReady(connection);
    }

    /**
     * Velocity 上の AstralRecordProxy から、接続時に配布したツールチップの対応状況を照会します。
     *
     * @param playerId 接続中プレイヤーの Java 側 UUID
     * @return ログインまで完了した接続のパックに対応する字形と枠がある場合は true
     */
    public boolean hasItemTooltips(UUID playerId) {
        return hasVerifiedItemTooltips(playerId);
    }

    /** 強制配布と配布内容が一致する接続でだけ、共通ツールチップの字形を有効にします。 */
    public boolean hasVerifiedItemTooltips(UUID playerId) {
        var connection = geyserApi().connectionByUuid(playerId);
        return connection != null && damagePacks.itemTooltipsReady(connection);
    }

    /** 接続中のクライアントに各スキルのツールチップ字形があるかを返します。 */
    public boolean hasSkillTooltips(UUID playerId) {
        var connection = geyserApi().connectionByUuid(playerId);
        return connection != null && damagePacks.skillTooltipsReady(connection);
    }

    /**
     * @param playerId 接続中プレイヤーの Java 側 UUID
     * @return 報酬プレートに対応するパックでログインを完了していればtrue
     */
    public boolean hasCombatRewardPlaque(UUID playerId) {
        return combatRewardPlaqueVersion(playerId) >= 1;
    }

    /**
     * @param playerId 接続中プレイヤーの Java 側 UUID
     * @return 可変表示時間に対応する報酬プレートのパックでログインを完了していればtrue
     */
    public boolean hasCombatRewardPlaqueTiming(UUID playerId) {
        return combatRewardPlaqueVersion(playerId) >= 2;
    }

    /**
     * @param playerId 接続中プレイヤーの Java 側 UUID
     * @return 枠の可変幅に対応する報酬パックでログインを完了していればtrue
     */
    public boolean hasCombatRewardPlaqueWidth(UUID playerId) {
        return combatRewardPlaqueVersion(playerId) >= 3;
    }

    /**
     * @param playerId 接続中プレイヤーの Java 側 UUID
     * @return 接続に割り当てられた報酬パックの互換版。未対応は0
     */
    private int combatRewardPlaqueVersion(UUID playerId) {
        var connection = geyserApi().connectionByUuid(playerId);
        return combatRewardPlaque == null || connection == null ? 0 : damagePacks.combatRewardPlaqueVersion(connection);
    }

    /**
     * @param playerId 接続中プレイヤーの Java 側 UUID
     * @return 必須パックを確認した接続のアクションリング HUD 互換性識別子。未確認なら null
     */
    public String actionRingHudRevision(UUID playerId) {
        var connection = geyserApi().connectionByUuid(playerId);
        return connection == null ? null : damagePacks.actionRingHudRevision(connection);
    }

    /**
     * @param playerId 接続中プレイヤーの Java 側 UUID
     * @return 現在の接続が必須パックの確認を通過していれば true
     */
    public boolean hasRequiredResourcePack(UUID playerId) {
        return actionRingHudRevision(playerId) != null;
    }

    /**
     * @param playerId 接続中プレイヤーのJava側UUID
     * @return 対応パックを登録済みで、TIPを送信できる接続の場合はtrue
     */
    public boolean hasQuestHudV2(UUID playerId) {
        var connection = geyserApi().connectionByUuid(playerId);
        return connection != null && damagePacks.questHudReady(connection) && forcesResourcePacks()
            && JSON_UI_SENDERS.get(connection.getClass()).isPresent();
    }

    /**
     * クエストHUDの文字列をGeyserのJSON UIデータとして送ります。
     * @param playerId 接続中プレイヤーのJava側UUID
     * @param text 表示文字列。空白一文字で消去
     * @return 対応接続へのTIP送信が成功した場合はtrue
     */
    public boolean sendQuestHudV2(UUID playerId, String text) {
        String payload = QuestHudTipPayload.encode(text);
        if (payload == null) return false;
        var connection = geyserApi().connectionByUuid(playerId);
        if (connection == null) {
            return false;
        }
        var sender = JSON_UI_SENDERS.get(connection.getClass());
        if (sender.isEmpty()) {
            return false;
        }
        boolean verified = damagePacks.questHudReady(connection) && forcesResourcePacks();
        return questHudDelivery.send(connection, " ".equals(payload), verified, () -> {
            try {
                sender.get().invoke(connection, QUEST_HUD_KEY, payload);
                return true;
            } catch (ReflectiveOperationException | LinkageError ignored) {
                // 失敗時はラッチ済み状態を保持し、同じ接続への消去を再試行できるようにする。
                return false;
            }
        });
    }

    /** 公開APIでパック受諾を確認できないため、Geyser本体の強制配布設定を参照する。 */
    private boolean forcesResourcePacks() {
        try {
            Object geyser = geyserApi();
            ClassLoader loader = geyser.getClass().getClassLoader();
            Object config = geyser.getClass().getMethod("config").invoke(geyser);
            Class<?> configType = Class.forName("org.geysermc.geyser.configuration.GeyserConfig", false, loader);
            Object gameplay = configType.getMethod("gameplay").invoke(config);
            Class<?> gameplayType = Class.forName(
                "org.geysermc.geyser.configuration.GeyserConfig$GameplayConfig", false, loader);
            return Boolean.TRUE.equals(gameplayType.getMethod("forceResourcePacks").invoke(gameplay));
        } catch (ReflectiveOperationException | LinkageError ignored) {
            return false;
        }
    }

    @Subscribe
    public void onServerTransfer(ServerTransferEvent event) {
        updateHeldWeaponModel(event.connection(), 0);
    }

    @Subscribe(ignoreCancelled = true)
    public void onServerSpawn(ServerSpawnEntityEvent event) {
        if (worldDisplays != null) {
            worldDisplays.onSpawn(event, damagePacks);
            if (event.isCancelled()) return;
        }
        if (sunbird.onSpawn(event, damagePacks) || mossZombie.onSpawn(event, damagePacks)
            || selenea.onSpawn(event, damagePacks) || nyxeron.onSpawn(event, damagePacks)) return;
        if (archmagePhoenixDefinition != null && event.uuid().getMostSignificantBits() == ARCHMAGE_PHOENIX_MARKER
            && event.entityType().is(PARROT) && damagePacks.archmagePhoenixReady(event.connection())) {
            event.definition(archmagePhoenixDefinition);
            return;
        }
        if (event.entityType().is(DROPPED_ITEM) && ActionRingFrame.isIcon(event.uuid())) {
            GeyserEntity panel = panelFor(event, ActionRingPanelEntity.targetId(event.uuid()));
            if (panel != null && ActionRingPanelEntity.replacesFallback(panel, (int) event.uuid().getLeastSignificantBits())) {
                event.setCancelled(true);
                return;
            }
            event.preSpawnConsumer(entity -> {
                entity.override(GeyserEntityDataTypes.WIDTH, 0f);
                entity.override(GeyserEntityDataTypes.HEIGHT, 0f);
            });
            return;
        }
        if (event.entityType().is(DROPPED_ITEM) && ReceptionDisplayEntity.decode(event.uuid(), event.entityId()) != null) {
            if (receptionDisplays != null && damagePacks.receptionDisplayReady(event.connection())) event.setCancelled(true);
            return;
        }
        if (event.entityType().is(DROPPED_ITEM) && DungeonReturnPortalEntity.decode(event.uuid(), event.entityId()) != null) {
            if (dungeonReturnPortals != null && damagePacks.dungeonReturnPortalReady(event.connection())) event.setCancelled(true);
            return;
        }
        if (event.entityType().is(DROPPED_ITEM) && StellaSeedPortalEntity.decode(event.uuid(), event.entityId()) != null) {
            if (stellaSeedPortals != null && damagePacks.stellaSeedPortalReady(event.connection())) event.setCancelled(true);
            return;
        }
        if (!event.entityType().is(TEXT_DISPLAY)) return;
        if (ReceptionDisplayEntity.isMarker(event.uuid())) {
            var properties = receptionDisplays;
            var frame = ReceptionDisplayEntity.decode(event.uuid(), event.entityId());
            if (frame == null || properties == null || !damagePacks.receptionDisplayReady(event.connection())) {
                event.setCancelled(true);
            } else {
                event.definition(receptionDisplayDefinition);
                event.preSpawnConsumer(entity -> properties.initialize(entity, frame));
            }
            return;
        }
        if (DungeonReturnPortalEntity.isMarker(event.uuid())) {
            var properties = dungeonReturnPortals;
            var frame = DungeonReturnPortalEntity.decode(event.uuid(), event.entityId());
            if (frame == null || properties == null || !damagePacks.dungeonReturnPortalReady(event.connection())) {
                event.setCancelled(true);
            } else {
                event.definition(dungeonReturnPortalDefinition);
                event.preSpawnConsumer(entity -> properties.initialize(entity, frame));
            }
            return;
        }
        if (StellaMapTableEntity.isMarker(event.uuid())) {
            var properties = stellaMapTables;
            var frame = StellaMapTableEntity.decode(event.uuid(), event.entityId());
            if (frame == null || properties == null
                    || !damagePacks.stellaMapTableReady(event.connection(), frame.requiredPackVersion())) {
                event.setCancelled(true);
            } else {
                event.definition(stellaMapTableDefinition);
                event.preSpawnConsumer(entity -> properties.initialize(entity, frame));
            }
            return;
        }
        if (StellaSeedPortalEntity.isUpdate(event.uuid())) {
            event.setCancelled(true);
            var properties = stellaSeedPortals;
            var update = StellaSeedPortalEntity.decodeUpdate(event.uuid());
            if (update != null && properties != null && stellaSeedPortalDefinition != null) {
                GeyserEntity target = event.connection().entities().byJavaId(update.targetEntityId());
                if (target != null && stellaSeedPortalDefinition.equals(target.definition())) {
                    properties.applyScale(target, update.scale());
                }
            }
            return;
        }
        if (StellaSeedPortalEntity.isMarker(event.uuid())) {
            var properties = stellaSeedPortals;
            var frame = StellaSeedPortalEntity.decode(event.uuid(), event.entityId());
            if (frame == null || properties == null || !damagePacks.stellaSeedPortalReady(event.connection())) {
                event.setCancelled(true);
            } else {
                event.definition(stellaSeedPortalDefinition);
                event.preSpawnConsumer(entity -> properties.initialize(entity, frame));
            }
            return;
        }
        if (FishingVisualEntity.onSpawn(event, damagePacks, fishingVisuals)) return;
        if (SkillEffectEntity.isMarker(event.uuid())) {
            var properties = skillEffectProperties;
            var frame = SkillEffectEntity.decode(event.uuid());
            if (frame == null || properties == null || !damagePacks.skillEffectsV2Ready(event.connection())) {
                event.setCancelled(true);
            } else {
                event.definition(skillEffectDefinition);
                event.preSpawnConsumer(entity -> properties.initialize(entity, frame));
            }
            return;
        }
        if (WeaponAttackEntity.isMarker(event.uuid())) {
            var properties = weaponAttackProperties;
            int style = WeaponAttackEntity.styleOf(event.uuid());
            if (style > WeaponAttackEntity.MAX_STYLE || properties == null
                    || !damagePacks.weaponAttackReady(event.connection(), style)) {
                event.setCancelled(true);
            } else {
                event.definition(weaponAttackDefinition);
                event.preSpawnConsumer(entity -> properties.initialize(entity, style));
            }
            return;
        }
        HeldWeaponModel heldWeapon = HeldWeaponModel.decode(event.uuid());
        if (heldWeapon != null) {
            event.setCancelled(true);
            updateHeldWeaponModel(event.connection(), heldWeapon.id());
            return;
        }
        var plaqueLayout = CombatRewardPlaqueEntity.decode(event.uuid(), event.entityId());
        if (plaqueLayout != null) {
            // Let Geyser render the inherited nametag as one plane: its native text
            // and backdrop stay aligned. A separately camera-rotated model cannot
            // match the client nametag's projection and baseline.
            return;
        }
        if (event.uuid().getMostSignificantBits() == COMBAT_RESULT_TAG
            && event.uuid().getLeastSignificantBits() == Integer.toUnsignedLong(event.entityId())) {
            if (damagePacks.combatResultReady(event.connection())) {
                // TextDisplayの本文変換を残したまま、透明な防具立てを紋章へ置き換えます。
                event.definition(COMBAT_RESULT);
                event.preSpawnConsumer(entity -> {
                    entity.override(GeyserEntityDataTypes.SCALE, 1f);
                    entity.override(GeyserEntityDataTypes.WIDTH, 0f);
                    entity.override(GeyserEntityDataTypes.HEIGHT, 0f);
                });
            }
            return;
        }
        if (ActionRingPanelEntity.isUpdate(event.uuid())) {
            event.setCancelled(true);
            GeyserEntity panel = panelFor(event, ActionRingPanelEntity.targetId(event.uuid()));
            if (panel != null) {
                actionRingPanelProperties.apply(panel, event.uuid(), damagePacks.actionRingSprites(event.connection()));
            }
            return;
        }
        if (ActionRingPanelEntity.isFallback(event.uuid())) {
            GeyserEntity panel = panelFor(event, ActionRingPanelEntity.targetId(event.uuid()));
            if (panel != null && ActionRingPanelEntity.replacesFallback(panel, 8)) {
                event.setCancelled(true);
            }
            return;
        }
        ActionRingFrame frame = ActionRingFrame.decode(event.uuid(), event.entityId());
        if (frame != null) {
            onActionRingFrame(event, frame);
            return;
        }
        DamageNumber number = DamageNumber.decode(event.uuid(), event.entityId());
        if (number == null) return;

        var properties = damageNumberProperties;
        boolean usePack = properties != null && damagePacks.readyForDamageNumbers(event.connection(), number.fraction() != 0);
        if (usePack != number.sidecar()) {
            event.setCancelled(true);
        } else if (usePack) {
            event.definition(damageNumberDefinition);
            event.preSpawnConsumer(entity -> properties.initialize(entity, number));
        }
    }

    private void updateHeldWeaponModel(GeyserConnection connection, int requestedModel) {
        if (heldWeaponModels != null) {
            damagePacks.heldWeaponModel(connection, requestedModel)
                .ifPresent(modelId -> heldWeaponModels.update(connection, modelId));
        }
    }

    private GeyserEntity panelFor(ServerSpawnEntityEvent event, int targetId) {
        GeyserEntity ring = event.connection().entities().byJavaId(targetId);
        return ring != null && actionRingPanelProperties != null && actionRingPanelDefinition.equals(ring.definition())
            ? ring : null;
    }

    private void onActionRingFrame(ServerSpawnEntityEvent event, ActionRingFrame frame) {
        var entities = event.connection().entities();
        for (int slot = 0; slot < 8; slot++) {
            var icon = entities.byUuid(frame.iconUuid(slot));
            if (icon != null) {
                float scale = frame.iconScale(slot);
                if (!Float.valueOf(scale).equals(icon.override(GeyserEntityDataTypes.SCALE))) {
                    icon.override(GeyserEntityDataTypes.SCALE, scale);
                }
            }
        }
        if (!frame.update()) {
            if (actionRingPanelProperties != null && !damagePacks.actionRingSprites(event.connection()).isEmpty()) {
                event.definition(actionRingPanelDefinition);
                event.preSpawnConsumer(entity -> actionRingPanelProperties.pose().initialize(entity, frame));
            } else if (actionRingProperties != null && damagePacks.actionRingReady(event.connection())) {
                event.definition(actionRingDefinition);
                event.preSpawnConsumer(entity -> actionRingProperties.initialize(entity, frame));
            } else {
                event.setCancelled(true);
            }
            return;
        }
        event.setCancelled(true);
        var ring = entities.byJavaId(frame.targetId());
        if (ring != null && actionRingPanelProperties != null && actionRingPanelDefinition.equals(ring.definition())) {
            actionRingPanelProperties.pose().apply(ring, frame, true);
        } else if (ring != null && actionRingProperties != null && actionRingDefinition.equals(ring.definition())) {
            actionRingProperties.apply(ring, frame, true);
        }
    }

    /**
     * Geyser起動時に全ヘッドを登録する。API失敗時も組込みヘッドは有効で、失敗を明示する。
     * @param event 起動時限定の登録イベント。戻り後の非同期追加は行わない。
     */
    @Subscribe
    public void onDefineCustomSkulls(GeyserDefineCustomSkullsEvent event) {
        LinkedHashSet<String> textures = new LinkedHashSet<>(BuiltinHeadTextures.ALL);
        for (String texture : textures) event.register(texture, SkullTextureType.PROFILE);
        HeadCatalog catalog;
        try {
            HeadApiConfig config = HeadApiConfig.load(dataFolder());
            if (config.allowInsecureTls) {
                logger().warning("AstralRecord head API TLS certificate and hostname verification are disabled; use only in a trusted local or private network.");
            }
            catalog = HeadApiClient.fetch(config);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            logger().error("AstralRecord head API loading interrupted; only built-in heads were registered. Restart the proxy after recovery.");
            return;
        } catch (IOException | RuntimeException exception) {
            logger().error("AstralRecord head API loading failed (" + exception.getClass().getSimpleName()
                + "); only built-in heads are guaranteed. Check config.yml, API availability, credentials and TLS trust, then restart the proxy.");
            return;
        }
        for (String texture : catalog.textures()) {
            if (textures.add(texture)) event.register(texture, SkullTextureType.PROFILE);
        }
        try (var mojang = new MojangSkinClient()) {
            var playerSkins = PlayerHeadCache.resolve(dataFolder().resolve("player-head-skins.json"),
                catalog.playerUuids(), mojang::fetch, logger()::warning);
            var distinctHashes = new LinkedHashSet<>(playerSkins.values());
            for (String hash : distinctHashes) event.register(hash, SkullTextureType.SKIN_HASH);
            logger().info("Registered AstralRecord heads: textures=" + textures.size()
                + ", player UUIDs resolved=" + playerSkins.size() + "/" + catalog.playerUuids().size()
                + ", distinct player skins=" + distinctHashes.size());
        } catch (RuntimeException exception) {
            logger().error("AstralRecord player head registration failed (" + exception.getClass().getSimpleName()
                + "); built-in and master heads were registered.");
        }
    }
}
