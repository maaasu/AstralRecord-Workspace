package io.github.maaasu.astralRecord;

import io.github.maaasu.astralRecord.feature.masterdata.MasterDataReloadResult;
import io.github.maaasu.astralRecord.feature.worldplacement.repository.WorldPlacementRepository;
import io.github.maaasu.astralRecord.feature.masterdata.MasterDataReloadResult.ActivationTarget;
import io.github.maaasu.astralRecord.feature.builder.gui.BuilderGui;
import io.github.maaasu.astralRecord.feature.builder.event.BuilderGuiEventHandler;
import io.github.maaasu.astralRecord.feature.builder.service.BuilderService;

import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;

import io.github.maaasu.astralRecord.core.CommandRegister;
import io.github.maaasu.astralRecord.feature.defense.DefenseListener;
import io.github.maaasu.astralRecord.feature.defense.DefenseService;
import io.github.maaasu.astralRecord.core.event.EventManager;
import io.github.maaasu.astralRecord.feature.adventurerecord.event.AdventureRecordGuiEventHandler;
import io.github.maaasu.astralRecord.feature.adventurerecord.gui.AdventureRecordGui;
import io.github.maaasu.astralRecord.feature.adventurerecord.repository.AdventureRecordRepository;
import io.github.maaasu.astralRecord.feature.adventurerecord.service.AdventureRecordService;
import io.github.maaasu.astralRecord.feature.adventurerecord.service.AdventureRecordStateService;
import io.github.maaasu.astralRecord.feature.account.repository.AccountRepository;
import io.github.maaasu.astralRecord.feature.account.service.AccountClassProgressSaveTask;
import io.github.maaasu.astralRecord.feature.account.service.AccountModeApplicationService;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset;
import io.github.maaasu.astralRecord.feature.account.repository.ProgressionPresetRepository;
import io.github.maaasu.astralRecord.feature.account.service.ProgressionPresetApplicationService;
import io.github.maaasu.astralRecord.feature.account.service.AccountService;
import io.github.maaasu.astralRecord.feature.boss.event.BossEntryEventHandler;
import io.github.maaasu.astralRecord.feature.boss.event.BossChallengeCancelEventHandler;
import io.github.maaasu.astralRecord.feature.boss.event.BossPlayerEventHandler;
import io.github.maaasu.astralRecord.feature.boss.gui.BossChallengeCancelGui;
import io.github.maaasu.astralRecord.feature.boss.service.BossChallengeService;
import io.github.maaasu.astralRecord.feature.boss.service.BossFieldInstanceService;
import io.github.maaasu.astralRecord.feature.boss.service.BossMechanicService;
import io.github.maaasu.astralRecord.feature.boss.service.SeleneaFieldJumpService;
import io.github.maaasu.astralRecord.feature.combat.event.CombatDamageEventHandler;
import io.github.maaasu.astralRecord.feature.combat.model.AstEntity;
import io.github.maaasu.astralRecord.feature.combat.service.DamageService;
import io.github.maaasu.astralRecord.feature.combat.service.CombatDpsTrackerService;
import io.github.maaasu.astralRecord.feature.combat.service.NormalAttackDegradationService;
import io.github.maaasu.astralRecord.feature.dungeon.event.DungeonWorldEventHandler;
import io.github.maaasu.astralRecord.feature.dungeon.event.DungeonInteractionEventHandler;
import io.github.maaasu.astralRecord.feature.dungeon.repository.DungeonDefinitionRepository;
import io.github.maaasu.astralRecord.feature.dungeon.service.DungeonService;
import io.github.maaasu.astralRecord.feature.discord.service.DiscordSrvChatBridge;
import io.github.maaasu.astralRecord.feature.discord.service.GlobalChatBridge;
import io.github.maaasu.astralRecord.feature.network.NetworkBridgeService;
import io.github.maaasu.astralRecord.feature.whitelist.event.WhitelistConnectionEventHandler;
import io.github.maaasu.astralRecord.feature.whitelist.service.WhitelistService;
import io.github.maaasu.astralRecord.feature.condition.display.ConditionDisplayService;
import io.github.maaasu.astralRecord.feature.condition.event.ConditionPlayerEventHandler;
import io.github.maaasu.astralRecord.feature.condition.service.ConditionService;
import io.github.maaasu.astralRecord.feature.condition.service.ConditionTickService;
import io.github.maaasu.astralRecord.feature.condition.task.ConditionCleanupTask;
import io.github.maaasu.astralRecord.feature.condition.task.ConditionDisplayTask;
import io.github.maaasu.astralRecord.feature.condition.task.ConditionTickTask;
import io.github.maaasu.astralRecord.feature.currency.service.CurrencyService;
import io.github.maaasu.astralRecord.feature.currency.event.CurrencyExchangeGuiEventHandler;
import io.github.maaasu.astralRecord.feature.buff.service.BuffAcquisitionDisplayService;
import io.github.maaasu.astralRecord.feature.gathering.event.GatheringInteractionEventHandler;
import io.github.maaasu.astralRecord.feature.gathering.repository.GatheringDefinitionRepository;
import io.github.maaasu.astralRecord.feature.gathering.service.GatheringService;
import io.github.maaasu.astralRecord.feature.gathering.spawner.event.GatheringSpawnerBlockEventHandler;
import io.github.maaasu.astralRecord.feature.gathering.spawner.repository.GatheringSpawnerDefinitionRepository;
import io.github.maaasu.astralRecord.feature.gathering.spawner.repository.GatheringSpawnerLocationRepository;
import io.github.maaasu.astralRecord.feature.gathering.spawner.service.GatheringSpawnerService;
import io.github.maaasu.astralRecord.feature.guide.repository.GuideRepository;
import io.github.maaasu.astralRecord.feature.guide.repository.GuideProgressRepository;
import io.github.maaasu.astralRecord.feature.guide.repository.GuideCompletionRewardRepository;
import io.github.maaasu.astralRecord.feature.guide.model.GuideConditionType;
import io.github.maaasu.astralRecord.feature.guide.model.GuideEntry;
import io.github.maaasu.astralRecord.feature.guide.service.GuideActionService;
import io.github.maaasu.astralRecord.feature.guide.event.GuideHighlightEventHandler;
import io.github.maaasu.astralRecord.feature.guide.service.GuideService;
import io.github.maaasu.astralRecord.feature.guide.service.GuideCompletionRewardService;
import io.github.maaasu.astralRecord.feature.guide.service.GuideReminderTask;
import io.github.maaasu.astralRecord.feature.guide.view.TutorialGuiMarker;
import io.github.maaasu.astralRecord.shared.gui.event.GuiClickCooldownEventHandler;
import io.github.maaasu.astralRecord.shared.gui.navigation.GuiNavigationEventHandler;
import io.github.maaasu.astralRecord.shared.gui.navigation.GuiNavigationService;
import io.github.maaasu.astralRecord.shared.gui.session.GuiSessionTransitionEventHandler;
import io.github.maaasu.astralRecord.shared.gui.session.GuiSessionTransitionService;
import io.github.maaasu.astralRecord.shared.timing.MovementCancelableWaitService;
import io.github.maaasu.astralRecord.feature.hud.event.AdminMessageBossBarEventHandler;
import io.github.maaasu.astralRecord.feature.hud.service.AdminMessageBossBarService;
import io.github.maaasu.astralRecord.feature.hud.service.PlayerHudService;
import io.github.maaasu.astralRecord.feature.hud.event.SidebarBuffPagingEventHandler;
import io.github.maaasu.astralRecord.feature.item.event.FishingRodInteractionEventHandler;
import io.github.maaasu.astralRecord.feature.fishing.event.FishingEntityEventHandler;
import io.github.maaasu.astralRecord.feature.fishing.service.FishingMasterService;
import io.github.maaasu.astralRecord.feature.item.event.HookshotInteractionEventHandler;
import io.github.maaasu.astralRecord.feature.item.event.ItemInteractionBlockEventHandler;
import io.github.maaasu.astralRecord.feature.item.event.ItemAdminGuiEventHandler;
import io.github.maaasu.astralRecord.feature.item.event.ItemChatShareEventHandler;
import io.github.maaasu.astralRecord.feature.item.event.ItemWeaponAttackEventHandler;
import io.github.maaasu.astralRecord.feature.item.castdisk.CastDiskInteractionEventHandler;
import io.github.maaasu.astralRecord.feature.item.castdisk.CastDiskGui;
import io.github.maaasu.astralRecord.feature.item.castdisk.CastDiskHotbarIconService;
import io.github.maaasu.astralRecord.feature.item.castdisk.CastDiskUseService;
import io.github.maaasu.astralRecord.feature.item.gui.ItemAdminGuiView;
import io.github.maaasu.astralRecord.feature.item.executor.WeaponAttackSkillExecutor;
import io.github.maaasu.astralRecord.feature.item.executor.WeaponAttackPackDisplay;
import io.github.maaasu.astralRecord.feature.item.service.BuiltInWeaponAttackDefinitions;
import io.github.maaasu.astralRecord.feature.item.service.BundleUseEffectService;
import io.github.maaasu.astralRecord.feature.item.service.BundleUseService;
import io.github.maaasu.astralRecord.feature.item.service.EquipmentDurabilityService;
import io.github.maaasu.astralRecord.feature.item.service.EquipmentDurabilityReminderTask;
import io.github.maaasu.astralRecord.feature.item.service.FishingRodUseService;
import io.github.maaasu.astralRecord.feature.item.service.HookshotUseService;
import io.github.maaasu.astralRecord.feature.item.service.ItemDropAnimationService;
import io.github.maaasu.astralRecord.feature.item.service.ItemChatShareService;
import io.github.maaasu.astralRecord.feature.item.service.ItemWeaponAttackService;
import io.github.maaasu.astralRecord.feature.item.service.OrbService;
import io.github.maaasu.astralRecord.feature.item.gui.NexusScriptureGui;
import io.github.maaasu.astralRecord.feature.item.service.NexusScriptureService;
import io.github.maaasu.astralRecord.feature.item.service.PotionUseService;
import io.github.maaasu.astralRecord.feature.inventory.repository.InventoryRepository;
import io.github.maaasu.astralRecord.feature.inventory.repository.EquipmentLoadoutRepository;
import io.github.maaasu.astralRecord.feature.inventory.event.InventoryEquipmentGuiEventHandler;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryAutoSaveTask;
import io.github.maaasu.astralRecord.feature.inventory.service.InventorySaveCoordinator;
import io.github.maaasu.astralRecord.feature.inventory.service.InventorySaveTask;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.inventory.state.InventoryPersistence;
import io.github.maaasu.astralRecord.feature.inventory.state.PlayerInventoryStateRegistry;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.item.service.ItemStackFactory;
import io.github.maaasu.astralRecord.feature.item.view.ItemStackPacketAdapter;
import io.github.maaasu.astralRecord.feature.loginbonus.event.LoginBonusGuiEventHandler;
import io.github.maaasu.astralRecord.feature.loginbonus.repository.LoginBonusClaimRepository;
import io.github.maaasu.astralRecord.feature.loginbonus.service.LoginBonusService;
import io.github.maaasu.astralRecord.feature.loginbonus.view.LoginBonusGui;
import io.github.maaasu.astralRecord.feature.loot.service.LootService;
import io.github.maaasu.astralRecord.feature.mail.event.MailGuiEventHandler;
import io.github.maaasu.astralRecord.feature.mail.gui.MailGuiView;
import io.github.maaasu.astralRecord.feature.mail.repository.MailRepository;
import io.github.maaasu.astralRecord.feature.mail.service.MailService;
import io.github.maaasu.astralRecord.feature.mail.service.MailUnreadReminderTask;
import io.github.maaasu.astralRecord.feature.donation.repository.DonationNotificationRepository;
import io.github.maaasu.astralRecord.feature.donation.service.DonationNotificationService;
import io.github.maaasu.astralRecord.feature.market.event.MarketGuiEventHandler;
import io.github.maaasu.astralRecord.feature.market.repository.MarketRepository;
import io.github.maaasu.astralRecord.feature.market.service.MarketService;
import io.github.maaasu.astralRecord.feature.menu.event.MenuOpenEventHandler;
import io.github.maaasu.astralRecord.feature.menu.service.MenuGuiTransitionService;
import io.github.maaasu.astralRecord.feature.menu.service.MenuToolJoinGrantService;
import io.github.maaasu.astralRecord.feature.menu.service.PlayerGuiRenderContextFactory;
import io.github.maaasu.astralRecord.feature.menu.service.TrashService;
import io.github.maaasu.astralRecord.feature.menu.player.PlayerBrowserGuiEventHandler;
import io.github.maaasu.astralRecord.feature.menu.player.PlayerDetailGui;
import io.github.maaasu.astralRecord.feature.menu.player.PlayerListGui;
import io.github.maaasu.astralRecord.feature.menu.view.MenuView;
import io.github.maaasu.astralRecord.feature.mob.repository.MobRepository;
import io.github.maaasu.astralRecord.feature.mob.event.MobInteractionEventHandler;
import io.github.maaasu.astralRecord.feature.mob.event.MobVanillaDamageBlockEventHandler;
import io.github.maaasu.astralRecord.feature.mob.event.NpcPlacementWorldEventHandler;
import io.github.maaasu.astralRecord.feature.mob.repository.NpcPlacementRepository;
import io.github.maaasu.astralRecord.feature.mob.service.MobAiService;
import io.github.maaasu.astralRecord.feature.mob.service.MobProjectileService;
import io.github.maaasu.astralRecord.feature.mob.skill.MobSkillRegistry;
import io.github.maaasu.astralRecord.feature.mob.skill.field.ReedHoundMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.BrushCrabMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.SunhareMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.WindLizardMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.PlainRamMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.BladeMantisMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.StonebackBisonMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.StormRaptorMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.BarkBeetleMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.MossFoxMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.RootTurtleMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.SnowWolfMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.IceMothMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.RedScorpionMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.SandGeckoMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.MesaVultureMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.EmberSlugMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.LavaCrabMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.AshDrakeMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.CanopyOwlMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.ThornDeerMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.ShadeHedgehogMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.field.FrostBoarMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.clayguard.ClayGuardLeapMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.ryushel.RyushelFlowerLeapMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.eriva.ErivaStarhornGroveCircleMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.rootweaver.RootweaverRootSnareMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.eriva.ErivaThornfangPounceMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.eriva.ErivaBarkRootSweepMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.eriva.ErivaSporeBurstMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.greatroot.GreatrootSkillSupport;
import io.github.maaasu.astralRecord.feature.mob.skill.greatroot.GreatrootBarkguardComboMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.greatroot.GreatrootSporecallerBloomMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.greatroot.GreatrootRootlingBurrowMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.forestspider.ForestSpiderWebShotMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.middleearth.AllThingsElChargeMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.middleearth.AllThingsElIceSphereMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.middleearth.AinuaBiteRushMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.middleearth.AinurindaleFangWaveMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.middleearth.IluvatarFireSphereMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.middleearth.IluvatarFlameChargeMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.middleearth.MiddleEarthPiglinRushMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.middleearth.MossZombieBriarRingMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.middleearth.MossZombieMossQuakeMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.middleearth.MossZombieMossSlamMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.middleearth.MossZombieMotion;
import io.github.maaasu.astralRecord.feature.mob.skill.middleearth.MossZombieRootLaneMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.middleearth.MossZombieSkillSupport;
import io.github.maaasu.astralRecord.feature.mob.skill.middleearth.MossZombieSporePoolMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.mossshell.MossShellShellBashMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.purpletree.PurpleTreeMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.skeletonarcher.SkeletonArcherBowShotMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.savannawitch.SavannaWitchEmberBoltMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.twilightcolossus.TwilightColossusGateSlamSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.twilightcolossus.TwilightColossusRuneBoltSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.vinespider.VineSpiderFanWebMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.witchforest.WitchForestSkillSupport;
import io.github.maaasu.astralRecord.feature.mob.skill.witchforest.WitchForestHexBoltMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.witchforest.WitchForestCurseWebMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.skill.witchforest.WitchForestBrambleLineMobSkillExecutor;
import io.github.maaasu.astralRecord.feature.mob.service.MobSkillService;
import io.github.maaasu.astralRecord.feature.mob.service.MobCombatService;
import io.github.maaasu.astralRecord.feature.mob.service.MobDropPresentationService;
import io.github.maaasu.astralRecord.feature.mob.service.MobDropService;
import io.github.maaasu.astralRecord.feature.mob.service.MobKnockbackService;
import io.github.maaasu.astralRecord.feature.mob.service.MobService;
import io.github.maaasu.astralRecord.feature.mob.service.MobTauntService;
import io.github.maaasu.astralRecord.feature.mob.service.MobVanillaEffectProtectionService;
import io.github.maaasu.astralRecord.feature.mob.service.NpcPlacementService;
import io.github.maaasu.astralRecord.feature.history.model.ActivityPlayerSnapshot;
import io.github.maaasu.astralRecord.feature.history.service.PlayerActivityHistoryService;
import io.github.maaasu.astralRecord.feature.spawner.event.MobSpawnerBlockEventHandler;
import io.github.maaasu.astralRecord.feature.spawner.repository.MobSpawnerDefinitionRepository;
import io.github.maaasu.astralRecord.feature.spawner.repository.MobSpawnerLocationRepository;
import io.github.maaasu.astralRecord.feature.spawner.service.MobSpawnerService;
import io.github.maaasu.astralRecord.feature.mob.model.MobTemplate;
import io.github.maaasu.astralRecord.feature.party.event.PartyGuiEventHandler;
import io.github.maaasu.astralRecord.feature.party.event.PartyQuitEventHandler;
import io.github.maaasu.astralRecord.feature.party.event.PartyRecruitmentGuiEventHandler;
import io.github.maaasu.astralRecord.feature.party.gui.PartyBoardGui;
import io.github.maaasu.astralRecord.feature.party.gui.PartyGui;
import io.github.maaasu.astralRecord.feature.party.gui.PartyMemberActionGui;
import io.github.maaasu.astralRecord.feature.party.gui.PartyRecruitmentMessageAnvilGui;
import io.github.maaasu.astralRecord.feature.party.gui.PartyRecruitmentSettingsGui;
import io.github.maaasu.astralRecord.feature.party.service.PartyService;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.event.PlayerCapacityEventHandler;
import io.github.maaasu.astralRecord.feature.player.event.PlayerJoinEventHandler;
import io.github.maaasu.astralRecord.feature.player.event.ManagedChatEventHandler;
import io.github.maaasu.astralRecord.feature.player.event.PlayerModeEventHandler;
import io.github.maaasu.astralRecord.feature.player.event.PlayerInputEventHandler;
import io.github.maaasu.astralRecord.feature.player.event.PlayerSneakEventHandler;
import io.github.maaasu.astralRecord.feature.player.event.PlayerVanillaDamageBlockEventHandler;
import io.github.maaasu.astralRecord.feature.player.afk.event.AfkPlayerEventHandler;
import io.github.maaasu.astralRecord.feature.player.afk.service.AfkService;
import io.github.maaasu.astralRecord.feature.player.death.PlayerDeathEventHandler;
import io.github.maaasu.astralRecord.feature.player.death.PlayerDeathService;
import io.github.maaasu.astralRecord.feature.player.save.PlayerSaveCoordinator;
import io.github.maaasu.astralRecord.feature.player.service.AirActionService;
import io.github.maaasu.astralRecord.feature.player.service.DodgeService;
import io.github.maaasu.astralRecord.feature.player.service.LevelUpRewardService;
import io.github.maaasu.astralRecord.feature.player.view.LevelUpPresentation;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import io.github.maaasu.astralRecord.feature.player.service.PlayerCapacityService;
import io.github.maaasu.astralRecord.feature.player.service.PlayerRegionService;
import io.github.maaasu.astralRecord.feature.player.service.PlayerService;
import io.github.maaasu.astralRecord.feature.rebirth.event.RebirthGuiEventHandler;
import io.github.maaasu.astralRecord.feature.rebirth.gui.RebirthGui;
import io.github.maaasu.astralRecord.feature.rebirth.service.RebirthService;
import io.github.maaasu.astralRecord.feature.player.service.PlayerSessionTransitionGuard;
import io.github.maaasu.astralRecord.feature.player.service.StoneButtonReachService;
import io.github.maaasu.astralRecord.feature.playerclass.PlayerClassService;
import io.github.maaasu.astralRecord.feature.quest.event.QuestGuiEventHandler;
import io.github.maaasu.astralRecord.feature.quest.gui.QuestGui;
import io.github.maaasu.astralRecord.feature.quest.repository.QuestBoardRepository;
import io.github.maaasu.astralRecord.feature.quest.repository.QuestDefinitionRepository;
import io.github.maaasu.astralRecord.feature.quest.repository.QuestPlayerStateRepository;
import io.github.maaasu.astralRecord.feature.quest.service.QuestService;
import io.github.maaasu.astralRecord.feature.playersetting.cache.PlayerSettingCache;
import io.github.maaasu.astralRecord.feature.playersetting.event.PlayerSettingGuiEventHandler;
import io.github.maaasu.astralRecord.feature.playersetting.event.PlayerSettingJoinEventHandler;
import io.github.maaasu.astralRecord.feature.playersetting.gui.PlayerSettingGui;
import io.github.maaasu.astralRecord.feature.playersetting.repository.PlayerSettingRepository;
import io.github.maaasu.astralRecord.feature.playersetting.service.PlayerSettingDefaults;
import io.github.maaasu.astralRecord.feature.playersetting.service.PlayerSettingEffectService;
import io.github.maaasu.astralRecord.feature.playersetting.service.PlayerSettingGuiSaveService;
import io.github.maaasu.astralRecord.feature.playersetting.service.PlayerSettingService;
import io.github.maaasu.astralRecord.feature.resourcepack.event.ResourcePackJoinEventHandler;
import io.github.maaasu.astralRecord.feature.resourcepack.service.GameplaySound;
import io.github.maaasu.astralRecord.feature.resourcepack.service.ResourcePackService;
import io.github.maaasu.astralRecord.feature.sell.service.SellService;
import io.github.maaasu.astralRecord.feature.skill.active.event.ActiveSkillLifecycleEventHandler;
import io.github.maaasu.astralRecord.feature.skill.active.service.ActiveSkillLifecycleService;
import io.github.maaasu.astralRecord.feature.skill.active.service.ActiveSkillServices;
import io.github.maaasu.astralRecord.feature.skill.active.service.ElementalPrismRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.active.service.SkillCombatService;
import io.github.maaasu.astralRecord.feature.skill.active.service.SkillEffectService;
import io.github.maaasu.astralRecord.feature.skill.active.service.SkillPackDisplay;
import io.github.maaasu.astralRecord.feature.skill.active.service.SkillMovementService;
import io.github.maaasu.astralRecord.feature.skill.active.service.SkillProjectileService;
import io.github.maaasu.astralRecord.feature.skill.active.service.SkillTargetingService;
import io.github.maaasu.astralRecord.feature.skill.active.service.SkillTaskService;
import io.github.maaasu.astralRecord.feature.skill.active.service.SkillMagicCircleRegistry;
import io.github.maaasu.astralRecord.feature.skill.active.service.TemporarySkillEffectService;
import io.github.maaasu.astralRecord.feature.skill.event.AirShiftSkillEventHandler;
import io.github.maaasu.astralRecord.feature.skill.event.ArcaneFlowSkillEventHandler;
import io.github.maaasu.astralRecord.feature.skill.event.JustDodgeSkillEventHandler;
import io.github.maaasu.astralRecord.feature.skill.event.MeditationSkillEventHandler;
import io.github.maaasu.astralRecord.feature.skill.event.SkillActionRingEventHandler;
import io.github.maaasu.astralRecord.feature.skill.event.SkillBindGuiEventHandler;
import io.github.maaasu.astralRecord.feature.skill.event.SkillForgetGuiEventHandler;
import io.github.maaasu.astralRecord.feature.skill.event.SpellStepSkillEventHandler;
import io.github.maaasu.astralRecord.feature.skill.executor.AdministratorJustDodgeSkillExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.AdministratorShieldRechargeSkillExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.HunterSpellStepSkillExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.ArcherAirShiftSkillExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.passive.mage.MageBlinkSkillExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.MageArcaneFlowSkillExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.ArchmagePhoenixResonanceExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.active.wizard.WizardMeteorExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.WizardPrismConditionSkillExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.SwordsmanBastionStrikeExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.SwordmasterSeijakuIssenExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.SwordsmanShieldActivateSkillExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.MeditationSkillExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.PaladinDivineChaserSkillExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.PaladinDefenseConversionSkillExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.PaladinGuardConvertSkillExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.SharpshooterInheritanceMasterySkillExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.WizardLightningStrikeSkillExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.active.hunter.HunterArrowRainExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.active.adventurer.AdventurerBlastArrowExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.active.adventurer.AdventurerQuickShotExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.active.hunter.HunterCrashArrowExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.active.sharpshooter.SharpshooterFireArrowExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.active.sharpshooter.SharpshooterBuildSupport;
import io.github.maaasu.astralRecord.feature.skill.executor.active.sharpshooter.SharpshooterIceArrowExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.active.sharpshooter.SharpshooterPhantomShotExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.active.sharpshooter.SharpshooterSpreadingAmbitionExecutor;
import io.github.maaasu.astralRecord.feature.skill.service.InheritanceBuffService;
import io.github.maaasu.astralRecord.feature.skill.executor.StatusPassiveSkillExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.WizardBurnMeteorStrikeSkillExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.active.ActiveSkillExecutorCatalog;
import io.github.maaasu.astralRecord.feature.skill.executor.active.phantomarcher.PhantomArcherCastLifecycle;
import io.github.maaasu.astralRecord.feature.skill.executor.active.phantomarcher.PhantomArcherPassiveExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.active.phantomarcher.PhantomArcherRuntime;
import io.github.maaasu.astralRecord.feature.skill.executor.active.phantomarcher.PhantomArcherWeaponLifecycleListener;
import io.github.maaasu.astralRecord.feature.skill.executor.active.archmage.ArchmageCelestialCircleRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.executor.active.paladin.PaladinDivineChaserRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.executor.active.paladin.PaladinHolyFieldRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.executor.active.paladin.PaladinHolySmiteRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.executor.active.paladin.PaladinGuardRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.executor.active.paladin.PaladinGuardianProtectRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.service.WizardPrismConditionRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.executor.passive.wizard.WizardLightningStrikeRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.gui.SkillBindGui;
import io.github.maaasu.astralRecord.feature.skill.gui.SkillForgetGui;
import io.github.maaasu.astralRecord.feature.skill.registry.SkillRegistry;
import io.github.maaasu.astralRecord.feature.skill.repository.SkillBindPresetRepository;
import io.github.maaasu.astralRecord.feature.skill.repository.LearnedSkillRepository;
import io.github.maaasu.astralRecord.feature.skill.repository.SkillRepository;
import io.github.maaasu.astralRecord.feature.skill.service.LearnedSkillResolver;
import io.github.maaasu.astralRecord.feature.skill.service.LearnedSkillService;
import io.github.maaasu.astralRecord.feature.skill.service.ArcaneFlowSkillRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.service.ArchmagePhoenixRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.service.MeleeDualCrestRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.service.RangedStarweaveRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.service.RangedStarweaveLifecycleListener;
import io.github.maaasu.astralRecord.feature.skill.service.WizardSpectralOrreryRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.executor.MeleeDualCrestExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.RangedStarweaveFollowupExecutor;
import io.github.maaasu.astralRecord.feature.skill.executor.WizardSpectralOrreryExecutor;
import io.github.maaasu.astralRecord.feature.skill.service.BindCircleRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.service.AirShiftSkillRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.service.MageBlinkSkillRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.service.BastionStrikeSkillRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.service.SeijakuIssenSkillRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.service.JustDodgeSkillRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.service.MeditationSkillRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.service.PassiveSkillService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillActionRingHoldService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillActionRingService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillBindPresetService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillCooldownBossBarService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillOwnershipService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillPermissionService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillService;
import io.github.maaasu.astralRecord.feature.skill.service.WizardBurnMeteorStrikeRuntimeService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillSigilOrbService;
import io.github.maaasu.astralRecord.feature.skill.service.SpellStepSkillRuntimeService;
import io.github.maaasu.astralRecord.feature.skilltree.event.SkillTreeEventHandler;
import io.github.maaasu.astralRecord.feature.skilltree.repository.SkillTreeNodeRepository;
import io.github.maaasu.astralRecord.feature.skilltree.repository.SkillTreePlayerStateRepository;
import io.github.maaasu.astralRecord.feature.skilltree.repository.SkillTreeStructureRepository;
import io.github.maaasu.astralRecord.feature.skilltree.service.SkillTreePointReminderTask;
import io.github.maaasu.astralRecord.feature.skilltree.service.SkillTreeService;
import io.github.maaasu.astralRecord.feature.shop.event.ShopGuiEventHandler;
import io.github.maaasu.astralRecord.feature.shop.gui.ShopGui;
import io.github.maaasu.astralRecord.feature.shop.repository.ShopRecipeRepository;
import io.github.maaasu.astralRecord.feature.shop.repository.ShopRepository;
import io.github.maaasu.astralRecord.feature.shop.service.ShopService;
import io.github.maaasu.astralRecord.feature.status.service.CampfireRecoveryEffects;
import io.github.maaasu.astralRecord.feature.status.service.StatusRegenTask;
import io.github.maaasu.astralRecord.feature.status.service.StatusService;
import io.github.maaasu.astralRecord.feature.storage.service.StorageService;
import io.github.maaasu.astralRecord.feature.status.event.PlayerHeldItemStatusEventHandler;
import io.github.maaasu.astralRecord.feature.textdisplay.event.TextDisplayPlacementWorldEventHandler;
import io.github.maaasu.astralRecord.feature.textdisplay.repository.TextDisplayPlacementRepository;
import io.github.maaasu.astralRecord.feature.textdisplay.service.TextDisplayPlacementService;
import io.github.maaasu.astralRecord.feature.serverrecord.config.ServerRecordConfig;
import io.github.maaasu.astralRecord.feature.serverrecord.event.ServerRecordEventHandler;
import io.github.maaasu.astralRecord.feature.serverrecord.service.ServerRecordDisplayService;
import io.github.maaasu.astralRecord.feature.serverrecord.service.ServerRecordWorldService;
import io.github.maaasu.astralRecord.feature.player.service.PlayerPlayTimeService;
import io.github.maaasu.astralRecord.feature.teleporter.event.TeleporterGuiEventHandler;
import io.github.maaasu.astralRecord.feature.teleporter.event.TeleporterInteractEventHandler;
import io.github.maaasu.astralRecord.feature.teleporter.event.TeleporterPlayerEventHandler;
import io.github.maaasu.astralRecord.feature.teleporter.gui.TeleporterGui;
import io.github.maaasu.astralRecord.feature.teleporter.repository.AccountWaystoneRepository;
import io.github.maaasu.astralRecord.feature.teleporter.repository.WaystoneDefinitionRepository;
import io.github.maaasu.astralRecord.feature.teleporter.service.TeleporterService;
import io.github.maaasu.astralRecord.feature.teleporter.service.WaystoneHitBoxResolver;
import io.github.maaasu.astralRecord.feature.teleporter.view.WaystonePacketView;
import io.github.maaasu.astralRecord.feature.trade.event.TradeGuiEventHandler;
import io.github.maaasu.astralRecord.feature.trade.gui.TradeGui;
import io.github.maaasu.astralRecord.feature.trade.service.TradeService;
import io.github.maaasu.astralRecord.feature.trainingdummy.event.TrainingDummyGuiEventHandler;
import io.github.maaasu.astralRecord.feature.trainingdummy.event.TrainingDummyInputResolver;
import io.github.maaasu.astralRecord.feature.trainingdummy.gui.TrainingDummyGui;
import io.github.maaasu.astralRecord.feature.trainingdummy.repository.TrainingDummyRepository;
import io.github.maaasu.astralRecord.feature.trainingdummy.service.TrainingDummyService;
import io.github.maaasu.astralRecord.shared.gui.gold.GoldAmountSettingGui;
import io.github.maaasu.astralRecord.feature.user.event.UserLoginEventHandler;
import io.github.maaasu.astralRecord.feature.user.repository.UserRepository;
import io.github.maaasu.astralRecord.feature.user.service.UserService;
import io.github.maaasu.astralRecord.feature.world.config.PluginJoinSpawnWorldConfig;
import io.github.maaasu.astralRecord.feature.world.event.AdminWorldTeleportItemEventHandler;
import io.github.maaasu.astralRecord.feature.world.event.BaseWorldGatewayEventHandler;
import io.github.maaasu.astralRecord.feature.world.event.BaseWorldSpawnTeleportEventHandler;
import io.github.maaasu.astralRecord.feature.world.event.ChallengeWaitingHubEventHandler;
import io.github.maaasu.astralRecord.feature.world.event.InstanceTeleportGuiEventHandler;
import io.github.maaasu.astralRecord.feature.world.event.OverworldTeleportGuiEventHandler;
import io.github.maaasu.astralRecord.feature.world.event.OverworldSpawnReturnEventHandler;
import io.github.maaasu.astralRecord.feature.world.event.WorldChangeTitleEventHandler;
import io.github.maaasu.astralRecord.feature.world.event.WorldJoinSpawnEventHandler;
import io.github.maaasu.astralRecord.feature.world.event.WorldNaturalSpawnBlockEventHandler;
import io.github.maaasu.astralRecord.feature.world.gui.AdminWorldTeleportGui;
import io.github.maaasu.astralRecord.feature.world.gui.InstanceTeleportGui;
import io.github.maaasu.astralRecord.feature.world.gui.OverworldTeleportGui;
import io.github.maaasu.astralRecord.feature.world.repository.WorldRepository;
import io.github.maaasu.astralRecord.feature.world.service.AdminWorldTeleportItemService;
import io.github.maaasu.astralRecord.feature.world.service.InstanceTeleportService;
import io.github.maaasu.astralRecord.feature.world.service.OverworldTeleportService;
import io.github.maaasu.astralRecord.feature.world.service.ReturnToBaseService;
import io.github.maaasu.astralRecord.feature.world.service.WorldService;
import io.github.maaasu.astralRecord.feature.world.service.WorldSpawnParticleTask;
import io.github.maaasu.astralRecord.infrastructure.command.CommandManager;
import io.github.maaasu.astralRecord.infrastructure.config.ConfigManager;
import io.github.maaasu.astralRecord.infrastructure.config.ConfigProperties;
import io.github.maaasu.astralRecord.infrastructure.api.ApiHealthChecker;
import io.github.maaasu.astralRecord.infrastructure.api.MasterDataAutoReloadService;
import io.github.maaasu.astralRecord.infrastructure.api.RuntimeFilebaseRepository;
import io.github.maaasu.astralRecord.infrastructure.api.RuntimeFilebaseSnapshot;
import java.util.Map;
import io.github.maaasu.astralRecord.infrastructure.logging.AuditLogger;
import io.github.maaasu.astralRecord.infrastructure.logging.AuditLoggerRegistry;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import io.github.maaasu.astralRecord.infrastructure.util.AsyncTaskUtil;
import io.github.maaasu.astralRecord.shared.display.DisplayTextService;
import io.github.maaasu.astralRecord.shared.challenge.InstanceCreationQueue;
import io.github.maaasu.astralRecord.shared.challenge.InstanceCreationQueueConfig;
import io.github.maaasu.astralRecord.shared.challenge.ChallengeParticipationRegistry;
import io.github.maaasu.astralRecord.shared.challenge.ChallengeLevelConfirmation;
import io.github.maaasu.astralRecord.shared.challenge.ChallengeLevelConfirmationGui;
import io.github.maaasu.astralRecord.shared.challenge.ChallengeWaitingHubArrivalGuard;
import io.github.maaasu.astralRecord.shared.display.OverheadDisplayService;
import io.github.maaasu.astralRecord.shared.display.PlayerTeleportDisplayEventHandler;
import io.github.maaasu.astralRecord.shared.display.ReceptionModelView;
import io.github.maaasu.astralRecord.shared.effect.InvulnerabilityVisualService;
import io.github.maaasu.astralRecord.shared.effect.ParticleDisplayService;
import io.github.maaasu.astralRecord.shared.interaction.PlayerInteractionGatewayEventHandler;
import io.github.maaasu.astralRecord.shared.interaction.VanillaInteractionResolver;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

public final class AstralRecord extends JavaPlugin {
    private enum StartupState { STARTING, READY, FAILED }

    private final AtomicReference<StartupState> startupState = new AtomicReference<>(StartupState.STARTING);

    private static AstralRecord instance;

    // feature services
    private ItemService itemService;
    private io.github.maaasu.astralRecord.feature.pet.service.PetService petService;
    private io.github.maaasu.astralRecord.feature.pet.service.PetRuntimeService petRuntimeService;
    private io.github.maaasu.astralRecord.feature.pet.gui.PetGui petGui;
    private org.bukkit.scheduler.BukkitTask petSaveTask;
    private org.bukkit.scheduler.BukkitTask petRefreshTask;
    private LootService lootService;
    private FishingMasterService fishingMasterService;
    private ItemStackFactory itemStackFactory;
    private AccountService accountService;
    private AccountModeApplicationService accountModeApplicationService;
    private ProgressionPresetApplicationService progressionPresetApplicationService;
    private List<ProgressionPreset> progressionPresets = List.of();
    private UserService userService;
    private PlayerActivityHistoryService playerActivityHistoryService;
    private PlayerCapacityService playerCapacityService;
    private PlayerService playerService;
    private final PlayerSessionTransitionGuard playerSessionTransitionGuard = new PlayerSessionTransitionGuard();
    private PlayerJoinEventHandler playerJoinEventHandler;
    private io.github.maaasu.astralRecord.feature.playeradmin.service.PlayerAdminDrainService playerAdminDrainService;
    private PlayerMessageService playerMessageService;
    private GlobalChatBridge globalChatBridge;
    private NetworkBridgeService networkBridgeService;
    private PlayerRegionService playerRegionService;
    private AfkService afkService;
    private InventoryService inventoryService;
    private InventorySaveCoordinator inventorySaveCoordinator;
    private InventoryPersistence inventoryPersistence;
    private java.util.concurrent.ExecutorService playerStateExecutor;
    private PlayerInventoryStateRegistry inventoryStateRegistry;
    private InventoryAutoSaveTask inventoryAutoSaveTask;
    private CurrencyService currencyService;
    private CurrencyExchangeGuiEventHandler currencyExchangeGuiEventHandler;
    private RebirthService rebirthService;
    private StatusService statusService;
    private StatusRegenTask statusRegenTask;
    private CampfireRecoveryEffects campfireRecoveryEffects;
    private DodgeService dodgeService;
    private AirActionService airActionService;
    private PlayerHudService playerHudService;
    private PlayerDeathService playerDeathService;
    private LevelUpRewardService levelUpRewardService;
    private DefenseService defenseService;
    private InvulnerabilityVisualService invulnerabilityVisualService;
    private ResourcePackService resourcePackService;
    private GuideService guideService;
    private GuideCompletionRewardService guideCompletionRewardService;
    private GuideActionService guideActionService;
    private GuideReminderTask guideReminderTask;
    private TutorialGuiMarker tutorialGuiMarker;
    private PlayerGuiRenderContextFactory playerGuiRenderContextFactory;
    private MenuView menuView;
    private MenuOpenEventHandler menuOpenEventHandler;
    private MenuGuiTransitionService menuGuiTransitionService;
    private GuiSessionTransitionService guiSessionTransitionService;
    private GuiNavigationService guiNavigationService;
    private TrashService trashService;
    private SellService sellService;
    private StorageService storageService;
    private PlayerListGui playerListGui;
    private PlayerDetailGui playerDetailGui;
    private PlayerBrowserGuiEventHandler playerBrowserGuiEventHandler;
    private MobService mobService;
    private TrainingDummyService trainingDummyService;
    private TrainingDummyGui trainingDummyGui;
    private MobSpawnerService mobSpawnerService;
    private GatheringService gatheringService;
    private GatheringSpawnerService gatheringSpawnerService;
    private NpcPlacementService npcPlacementService;
    private MobAiService mobAiService;
    private MobCombatService mobCombatService;
    private MobSkillService mobSkillService;
    private BindCircleRuntimeService bindCircleRuntimeService;
    private ReedHoundMobSkillExecutor reedHoundMobSkillExecutor;
    private BrushCrabMobSkillExecutor brushCrabMobSkillExecutor;
    private SunhareMobSkillExecutor sunhareMobSkillExecutor;
    private WindLizardMobSkillExecutor windLizardMobSkillExecutor;
    private PlainRamMobSkillExecutor plainRamMobSkillExecutor;
    private BladeMantisMobSkillExecutor bladeMantisMobSkillExecutor;
    private StonebackBisonMobSkillExecutor stonebackBisonMobSkillExecutor;
    private StormRaptorMobSkillExecutor stormRaptorMobSkillExecutor;
    private BarkBeetleMobSkillExecutor barkBeetleMobSkillExecutor;
    private MossFoxMobSkillExecutor mossFoxMobSkillExecutor;
    private RootTurtleMobSkillExecutor rootTurtleMobSkillExecutor;
    private SnowWolfMobSkillExecutor snowWolfMobSkillExecutor;
    private IceMothMobSkillExecutor iceMothMobSkillExecutor;
    private RedScorpionMobSkillExecutor redScorpionMobSkillExecutor;
    private SandGeckoMobSkillExecutor sandGeckoMobSkillExecutor;
    private MesaVultureMobSkillExecutor mesaVultureMobSkillExecutor;
    private EmberSlugMobSkillExecutor emberSlugMobSkillExecutor;
    private LavaCrabMobSkillExecutor lavaCrabMobSkillExecutor;
    private AshDrakeMobSkillExecutor ashDrakeMobSkillExecutor;
    private CanopyOwlMobSkillExecutor canopyOwlMobSkillExecutor;
    private ThornDeerMobSkillExecutor thornDeerMobSkillExecutor;
    private ShadeHedgehogMobSkillExecutor shadeHedgehogMobSkillExecutor;
    private FrostBoarMobSkillExecutor frostBoarMobSkillExecutor;
    private ClayGuardLeapMobSkillExecutor clayGuardLeapMobSkillExecutor;
    private RootweaverRootSnareMobSkillExecutor rootweaverRootSnareMobSkillExecutor;
    private WitchForestSkillSupport witchForestSkillSupport;
    private GreatrootSkillSupport greatrootSkillSupport;
    /** 苔むしたゾンビの技と外観表示が共有する攻撃姿勢です。 */
    private final MossZombieMotion mossZombieMotion = new MossZombieMotion();
    private MobTauntService mobTauntService;
    private MobProjectileService mobProjectileService;
    private MobVanillaEffectProtectionService mobVanillaEffectProtectionService;
    private MobDropPresentationService mobDropPresentationService;
    private EventManager eventManager;
    private CommandRegister commandRegister;
    private ParticleDisplayService particleDisplayService;
    private DisplayTextService displayTextService;
    private AdminMessageBossBarService adminMessageBossBarService;
    private TextDisplayPlacementService textDisplayPlacementService;
    private ServerRecordDisplayService serverRecordDisplayService;
    private ServerRecordWorldService serverRecordWorldService;
    private PlayerPlayTimeService playerPlayTimeService;
    private org.bukkit.scheduler.BukkitTask playerPlayTimeSaveTask;
    private TeleporterService teleporterService;
    private TeleporterGui teleporterGui;
    private TeleporterGuiEventHandler teleporterGuiEventHandler;
    private WaystonePacketView waystonePacketView;
    private WaystoneHitBoxResolver waystoneHitBoxResolver;
    private OverheadDisplayService overheadDisplayService;
    private PlayerSettingService playerSettingService;
    private PlayerSettingEffectService playerSettingEffectService;
    private PlayerSettingGui playerSettingGui;
    private PlayerSettingGuiSaveService playerSettingGuiSaveService;
    private ItemStackPacketAdapter itemStackPacketAdapter;
    private SkillService skillService;
    private SkillActionRingService skillActionRingService;
    private SkillActionRingHoldService skillActionRingHoldService;
    private SkillCooldownBossBarService skillCooldownBossBarService;
    private NormalAttackDegradationService normalAttackDegradationService;
    private WeaponAttackSkillExecutor weaponAttackSkillExecutor;
    private PassiveSkillService passiveSkillService;
    private MeditationSkillRuntimeService meditationSkillRuntimeService;
    private JustDodgeSkillRuntimeService justDodgeSkillRuntimeService;
    private AirShiftSkillRuntimeService airShiftSkillRuntimeService;
    private MageBlinkSkillRuntimeService mageBlinkSkillRuntimeService;
    private SpellStepSkillRuntimeService spellStepSkillRuntimeService;
    private ArcaneFlowSkillRuntimeService arcaneFlowSkillRuntimeService;
    private ArchmagePhoenixRuntimeService archmagePhoenixRuntimeService;
    private MeleeDualCrestRuntimeService meleeDualCrestRuntimeService;
    private RangedStarweaveRuntimeService rangedStarweaveRuntimeService;
    private WizardSpectralOrreryRuntimeService wizardSpectralOrreryRuntimeService;
    private WizardPrismConditionRuntimeService wizardPrismConditionRuntimeService;
    private BastionStrikeSkillRuntimeService bastionStrikeSkillRuntimeService;
    private SeijakuIssenSkillRuntimeService seijakuIssenSkillRuntimeService;
    private PaladinDivineChaserRuntimeService paladinDivineChaserRuntimeService;
    private WizardLightningStrikeRuntimeService wizardLightningStrikeRuntimeService;
    private PaladinHolyFieldRuntimeService paladinHolyFieldRuntimeService;
    private ArchmageCelestialCircleRuntimeService archmageCelestialCircleRuntimeService;
    private PaladinHolySmiteRuntimeService paladinHolySmiteRuntimeService;
    private SkillTreeService skillTreeService;
    private SkillTreePointReminderTask skillTreePointReminderTask;
    private SkillBindPresetService skillBindPresetService;
    private LearnedSkillService learnedSkillService;
    private SkillOwnershipService skillOwnershipService;
    private SkillPermissionService skillPermissionService;
    private SkillBindGui skillBindGui;
    private SkillBindGuiEventHandler skillBindGuiEventHandler;
    private ActiveSkillLifecycleService activeSkillLifecycleService;
    private SkillTaskService activeSkillTaskService;
    private SkillMagicCircleRegistry skillMagicCircleRegistry;
    private TemporarySkillEffectService temporarySkillEffectService;
    private SkillPackDisplay skillPackDisplay;
    private DamageService damageService;
    private CombatDpsTrackerService combatDpsTrackerService;
    private ConditionService conditionService;
    private ConditionDisplayService conditionDisplayService;
    private ConditionTickTask conditionTickTask;
    private ConditionDisplayTask conditionDisplayTask;
    private ConditionCleanupTask conditionCleanupTask;
    private BundleUseService bundleUseService;
    private BundleUseEffectService bundleUseEffectService;
    private ItemDropAnimationService itemDropAnimationService;
    private MovementCancelableWaitService movementCancelableWaitService;
    private BuffAcquisitionDisplayService buffAcquisitionDisplayService;
    private PotionUseService potionUseService;
    private PlayerClassService playerClassService;
    private ItemWeaponAttackService itemWeaponAttackService;
    private EquipmentDurabilityService equipmentDurabilityService;
    private EquipmentDurabilityReminderTask equipmentDurabilityReminderTask;
    private FishingRodUseService fishingRodUseService;
    private HookshotUseService hookshotUseService;
    private CastDiskUseService castDiskUseService;
    private OrbService orbService;
    private WorldService worldService;
    private AdminWorldTeleportItemService adminWorldTeleportItemService;
    private AdminWorldTeleportGui adminWorldTeleportGui;
    private BuilderService builderService;
    private BuilderGui builderGui;
    private AdminWorldTeleportItemEventHandler adminWorldTeleportItemEventHandler;
    private OverworldTeleportService overworldTeleportService;
    private OverworldTeleportGui overworldTeleportGui;
    private OverworldTeleportGuiEventHandler overworldTeleportGuiEventHandler;
    private InstanceTeleportGuiEventHandler instanceTeleportGuiEventHandler;
    private ReturnToBaseService returnToBaseService;
    private WorldSpawnParticleTask worldSpawnParticleTask;
    private StoneButtonReachService stoneButtonReachService;
    private PartyService partyService;
    private PartyGui partyGui;
    private PartyMemberActionGui partyMemberActionGui;
    private PartyRecruitmentSettingsGui partyRecruitmentSettingsGui;
    private PartyRecruitmentMessageAnvilGui partyRecruitmentMessageAnvilGui;
    private PartyBoardGui partyBoardGui;
    private LoginBonusService loginBonusService;
    private MailService mailService;
    private MailUnreadReminderTask mailUnreadReminderTask;
    private DonationNotificationService donationNotificationService;
    private io.github.maaasu.astralRecord.feature.vip.service.AccountBenefitsService accountBenefitsService;
    private io.github.maaasu.astralRecord.feature.channelboost.ChannelBoostService channelBoostService;
    private io.github.maaasu.astralRecord.feature.vip.service.OnlinePaidOperationService onlinePaidOperationService;
    private MailGuiEventHandler mailGuiEventHandler;
    private ItemAdminGuiEventHandler itemAdminGuiEventHandler;
    private AdventureRecordService adventureRecordService;
    private AdventureRecordStateService adventureRecordStateService;
    private AdventureRecordGuiEventHandler adventureRecordGuiEventHandler;
    private ShopService shopService;
    private ShopGui shopGui;
    private ShopGuiEventHandler shopGuiEventHandler;
    private QuestService questService;
    private QuestGui questGui;
    private QuestGuiEventHandler questGuiEventHandler;
    private TradeService tradeService;
    private TradeGui tradeGui;
    private GoldAmountSettingGui goldAmountSettingGui;
    private MarketService marketService;
    private MarketGuiEventHandler marketGuiEventHandler;
    private BossFieldInstanceService bossFieldInstanceService;
    private BossChallengeService bossChallengeService;
    private BossMechanicService bossMechanicService;
    private SeleneaFieldJumpService seleneaFieldJumpService;
    private BossChallengeCancelGui bossChallengeCancelGui;
    private DungeonService dungeonService;
    private ChallengeWaitingHubArrivalGuard arrivalGuard;
    private ChallengeLevelConfirmation challengeLevelConfirmation;
    private String joinSpawnWorldId;
    private final AtomicReference<CompletableFuture<MasterDataReloadResult>> masterDataReloadInFlight = new AtomicReference<>();
    private final AtomicLong masterDataReloadGeneration = new AtomicLong();
    private MasterDataAutoReloadService masterDataAutoReloadService;
    private WorldPlacementRepository worldPlacementRepository;
    private final AtomicReference<CompletableFuture<WorldPlacementRepository.Snapshot>> worldPlacementReloadInFlight = new AtomicReference<>();
    private boolean initialMastersPublished;

    /** サービスを生成します。イベント登録と定期処理の開始は有効化後のonEnableで行います。 */
    @Override
    public void onLoad() {
        instance = this;
        adminMessageBossBarService = new AdminMessageBossBarService(this);
        itemService = new ItemService();
        adminWorldTeleportItemService = new AdminWorldTeleportItemService();
        lootService = new LootService();
        fishingMasterService = new FishingMasterService(itemService, lootService);
        itemStackFactory = new ItemStackFactory(lootService, itemService);
        invulnerabilityVisualService = new InvulnerabilityVisualService(this);
        mobService = new MobService(this, new MobRepository());
        mobService.setInvulnerabilityVisualService(invulnerabilityVisualService);
        trainingDummyService = new TrainingDummyService(this, mobService, new TrainingDummyRepository(this));
        trainingDummyGui = new TrainingDummyGui();
        npcPlacementService = new NpcPlacementService(this, mobService, new NpcPlacementRepository(this));
        worldPlacementRepository = new WorldPlacementRepository(this);
        textDisplayPlacementService = new TextDisplayPlacementService(this, new TextDisplayPlacementRepository(this));
        teleporterService = new TeleporterService(this, new WaystoneDefinitionRepository(this), new AccountWaystoneRepository());
        worldService = new WorldService(new WorldRepository());
        serverRecordDisplayService = new ServerRecordDisplayService(this);
        serverRecordWorldService = new ServerRecordWorldService(this, worldService);
        playerRegionService = new PlayerRegionService(this, worldService);
        mobSpawnerService = new MobSpawnerService(
                this,
                mobService,
                playerRegionService,
                new MobSpawnerDefinitionRepository(),
                new MobSpawnerLocationRepository(this),
                worldService
        );
        gatheringService = new GatheringService(
                this,
                new GatheringDefinitionRepository(),
                new MobDropService(lootService),
                itemService,
                null
        );
        gatheringSpawnerService = new GatheringSpawnerService(
                this,
                gatheringService,
                new GatheringSpawnerDefinitionRepository(),
                new GatheringSpawnerLocationRepository(this)
        );
        skillTreeService = new SkillTreeService(
                this,
                worldService,
                null,
                new SkillTreeNodeRepository(),
                new SkillTreeStructureRepository(),
                new SkillTreePlayerStateRepository(this)
        );
        joinSpawnWorldId = PluginJoinSpawnWorldConfig.load(this);
        // CommandManager は Paper Lifecycle API の制約に合わせて
        // onLoad() で初期化し、コマンド登録クラスを先に生成する。
        builderService = new BuilderService(this);
        builderGui = new BuilderGui(builderService);
        commandRegister = new CommandRegister(
                itemService,
                itemStackFactory,
                mobService,
                mobSpawnerService,
                npcPlacementService,
                worldService,
                adminWorldTeleportItemService,
                player -> {
                    if (startupState.get() == StartupState.READY) {
                        adminWorldTeleportItemEventHandler.open(player);
                    }
                },
                skillTreeService,
                gatheringService,
                gatheringSpawnerService,
                textDisplayPlacementService,
                serverRecordDisplayService,
                serverRecordWorldService,
                teleporterService,
                worldPlacementRepository,
                trainingDummyService,
                trainingDummyGui,
                adminMessageBossBarService,
                () -> particleDisplayService,
                builderGui
        );
        CommandManager.getInstance().initialize(this);
    }

    @Override
    public void onEnable() {
        startupState.set(StartupState.STARTING);
        initialMastersPublished = false;
        try {
            getServer().getPluginManager().registerEvents(
                    new io.github.maaasu.astralRecord.feature.player.event.MasterDataStartupEventHandler(
                            () -> startupState.get() == StartupState.READY), this);
            AuditLogger.initDefault();
            AuditLoggerRegistry.init("io.github.maaasu.astralRecord");
            setupInfrastructure();
            getServer().getScheduler().runTaskAsynchronously(this, this::loadStartupMasters);
        } catch (RuntimeException failure) {
            failStartup(LogId.E_900, failure);
        }
    }

    /** 起動用マスタを非同期で取得し、メインスレッドで公開して機能を初期化します。 */
    private void loadStartupMasters() {
        try {
            RuntimeFilebaseSnapshot snapshot = RuntimeFilebaseRepository.getInstance().loadSnapshot();
            List<ProgressionPreset> presets = isProgressionPresetEnabled()
                ? ProgressionPresetRepository.load(snapshot) : List.of();
            getServer().getScheduler().runTask(this, () -> {
                if (!isEnabled() || startupState.get() == StartupState.FAILED) return;
                try {
                    RuntimeFilebaseRepository.getInstance().replaceSnapshot(snapshot);
                    progressionPresets = presets;
                    enableFeatures();
                } catch (RuntimeException failure) {
                    failStartup(LogId.E_902, failure);
                }
            });
        } catch (RuntimeException failure) {
            failStartup(LogId.E_901, failure);
        }
    }

    /**
     * 起動失敗をサーバーログへ記録し、参加拒否を維持したまま正常終了を予約します。
     *
     * @param logId 失敗した起動工程のログID
     * @param failure 起動に失敗した例外
     */
    private void failStartup(LogId logId, RuntimeException failure) {
        if (startupState.getAndSet(StartupState.FAILED) == StartupState.FAILED) {
            return;
        }
        try {
            Logger.logStartupFailure(getLogger(), logId, failure);
        } finally {
            if (isEnabled()) {
                // プラグイン単体を無効化すると参加拒否リスナーも解除される。
                getServer().getScheduler().runTask(this, getServer()::shutdown);
            }
        }
    }

    /** 起動処理が成功した場合にだけ、メインスレッドで自動再読込監視を開始し参加を許可します。 */
    private void finishStartup() {
        if (startupState.get() == StartupState.STARTING) {
            startMasterDataAutoReload();
            startupState.compareAndSet(StartupState.STARTING, StartupState.READY);
        }
    }

    /** 初期マスタの公開完了後にだけ自動再読込監視を開始します。メインスレッド専用です。 */
    private void startMasterDataAutoReload() {
        ConfigProperties config = ConfigProperties.getInstance();
        if (config.isMasterDataAutoReloadEnabled()) {
            masterDataAutoReloadService = new MasterDataAutoReloadService(
                this,
                config.getMasterDataAutoReloadPollIntervalSeconds()
            );
            masterDataAutoReloadService.start();
        }
    }

    /** APIから起動マスタを取得した後、メインスレッドで機能とイベントを開始します。 */
    private void enableFeatures() {
        // 3. feature を初期化
        eventManager = new EventManager(this);
        eventManager.registerHandler(
            new NpcPlacementWorldEventHandler(this, npcPlacementService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new TextDisplayPlacementWorldEventHandler(this, textDisplayPlacementService),
            getServer().getPluginManager()
        );
        setupFeature();
        serverRecordWorldService.start(joinSpawnWorldId);
        ServerRecordConfig serverRecordConfig = ServerRecordConfig.load(ConfigManager.getInstance().getConfig());
        serverRecordDisplayService.start(displayTextService, serverRecordConfig);
        playerPlayTimeSaveTask = getServer().getScheduler().runTaskTimer(this,
                playerPlayTimeService::flushOnlineSessions, 20L, serverRecordConfig.refreshIntervalSeconds() * 20L);
        eventManager.registerHandler(new ServerRecordEventHandler(this, serverRecordWorldService, serverRecordDisplayService),
                getServer().getPluginManager());
        setupNetworkBridge();
        setupDiscordChatBridge();

        // 4. イベントとコマンドを登録
        registerPluginFeatures();
        builderService.schematicImport().start();
        playerActivityHistoryService.start();
        donationNotificationService.start();
        marketGuiEventHandler.startWebPurchasePolling();
        accountBenefitsService.start();
        channelBoostService.start();
        onlinePaidOperationService.start();


    }

    @Override
    public void onDisable() {
        io.github.maaasu.astralRecord.shared.gui.GuiResourcePackTitle.clear();
        GameplaySound.configure(null);
        io.github.maaasu.astralRecord.shared.challenge.ChallengeCountdownPresentation.configure(this, null);
        if (overworldTeleportService != null) overworldTeleportService.stop();
        if (defenseService != null) defenseService.stop();
        RuntimeException shadeHedgehogStopFailure = null;
        try {
            if (shadeHedgehogMobSkillExecutor != null) shadeHedgehogMobSkillExecutor.stop();
        } catch (RuntimeException exception) {
            shadeHedgehogStopFailure = exception;
        }
        if (thornDeerMobSkillExecutor != null) {
            thornDeerMobSkillExecutor.stop();
        }
        if (canopyOwlMobSkillExecutor != null) {
            canopyOwlMobSkillExecutor.stop();
        }
        if (ashDrakeMobSkillExecutor != null) {
            ashDrakeMobSkillExecutor.stop();
        }
        if (lavaCrabMobSkillExecutor != null) {
            lavaCrabMobSkillExecutor.stop();
        }
        if (emberSlugMobSkillExecutor != null) {
            emberSlugMobSkillExecutor.stop();
        }
        if (mesaVultureMobSkillExecutor != null) {
            mesaVultureMobSkillExecutor.stop();
        }
        if (sandGeckoMobSkillExecutor != null) {
            sandGeckoMobSkillExecutor.stop();
        }
        if (redScorpionMobSkillExecutor != null) {
            redScorpionMobSkillExecutor.stop();
        }
        if (iceMothMobSkillExecutor != null) {
            iceMothMobSkillExecutor.stop();
        }
        if (frostBoarMobSkillExecutor != null) {
            frostBoarMobSkillExecutor.stop();
        }
        if (rootTurtleMobSkillExecutor != null) {
            rootTurtleMobSkillExecutor.stop();
        }
        if (snowWolfMobSkillExecutor != null) {
            snowWolfMobSkillExecutor.stop();
        }
        if (builderService != null) {
            builderService.stop();
        }
        if (donationNotificationService != null) {
            accountBenefitsService.stop();
            channelBoostService.stop();
            onlinePaidOperationService.stop();
            donationNotificationService.stop();
            donationNotificationService = null;
        }
        if (playerActivityHistoryService != null) {
            playerActivityHistoryService.stop();
        }
        if (masterDataAutoReloadService != null) {
            masterDataAutoReloadService.stop();
            masterDataAutoReloadService = null;
        }
        if (playerAdminDrainService != null) {
            playerAdminDrainService.stop();
            playerAdminDrainService = null;
        }
        if (networkBridgeService != null) {
            networkBridgeService.stop();
            networkBridgeService = null;
        }
        GlobalChatBridge chatBridge = globalChatBridge;
        globalChatBridge = null;
        if (playerMessageService != null) {
            playerMessageService.setGlobalChatBridge(null);
        }
        WhitelistService.getInstance().setGlobalChatBridge(null);
        if (chatBridge != null) {
            if (!getServer().isStopping()) {
                chatBridge.setMaintenanceMode(false);
            }
            chatBridge.close();
        }
        masterDataReloadGeneration.incrementAndGet();
        CompletableFuture<WorldPlacementRepository.Snapshot> pendingPlacementReload = worldPlacementReloadInFlight.getAndSet(null);
        if (pendingPlacementReload != null && !pendingPlacementReload.isDone()) {
            pendingPlacementReload.completeExceptionally(new IllegalStateException("配置再読込中にプラグインが停止しました"));
        }
        CompletableFuture<MasterDataReloadResult> pendingMasterDataReload = masterDataReloadInFlight.getAndSet(null);
        if (pendingMasterDataReload != null && !pendingMasterDataReload.isDone()) {
            pendingMasterDataReload.completeExceptionally(
                new IllegalStateException("マスターデータ再読込中にプラグインが停止しました")
            );
        }
        if(petSaveTask!=null){petSaveTask.cancel();petSaveTask=null;}
        if(petRefreshTask!=null){petRefreshTask.cancel();petRefreshTask=null;}
        if(petRuntimeService!=null)petRuntimeService.stop();
        if(petService!=null){
            try{petService.stopAndFlush().get(5,java.util.concurrent.TimeUnit.SECONDS);}
            catch(Exception failure){Logger.log(LogId.E_9600,failure,"shutdown");}
        }
        if (inventoryAutoSaveTask != null) {
            inventoryAutoSaveTask.stop();
        }
        if (guideReminderTask != null) {
            guideReminderTask.stop();
        }
        if (mailUnreadReminderTask != null) {
            mailUnreadReminderTask.stop();
        }
        if (skillTreePointReminderTask != null) {
            skillTreePointReminderTask.stop();
        }
        if (tutorialGuiMarker != null) {
            tutorialGuiMarker.stop();
        }
        if (guideActionService != null) {
            guideActionService.stop();
        }
        if (equipmentDurabilityReminderTask != null) {
            equipmentDurabilityReminderTask.stop();
        }
        if (questService != null) {
            questService.stop();
        }
        if (accountService != null) {
            accountService.stop();
        }
        if (marketGuiEventHandler != null) {
            marketGuiEventHandler.shutdown();
        }
        if (tradeService != null) {
            tradeService.cancelAll();
        }
        if (orbService != null) {
            orbService.prepareAllForShutdown();
        }
        if (inventorySaveCoordinator != null) {
            // accepted済み操作・正本照合を先に待つ。main threadへ戻った後に現在装備表示を再構築し、
            // 解決済みaccountだけの停止snapshotを取得する。
            inventorySaveCoordinator.awaitPendingWrites(5000L);
        }
        if (stoneButtonReachService != null) {
            stoneButtonReachService.stop();
        }
        if (playerJoinEventHandler != null) {
            playerJoinEventHandler.stop();
        }
        if (playerService != null) {
            // accepted済みorb operationの後ろへ停止保存を全件登録してからlane受付を閉じる。
            // timeout/失敗時は正本未照合stateを直接保存・clearしない。
            playerService.saveAllOnlinePlayersAndClear();
        }
        if (inventorySaveCoordinator != null) {
            inventorySaveCoordinator.beginClosing();
            try {
                inventorySaveCoordinator.flushLocalCheckpoints().join();
            } catch (RuntimeException failure) {
                Logger.warn(LogId.W_5252, "player-state-checkpoint", failure.getMessage());
            }
            inventorySaveCoordinator.awaitPendingWrites(5000L);
        }
        if (inventoryService != null) {
            inventoryService.awaitPendingWrites(5000L);
        }
        if (playerStateExecutor != null) {
            playerStateExecutor.shutdown();
            try {
                playerStateExecutor.awaitTermination(5L, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        if (airActionService != null) {
            airActionService.stop();
        }
        if (playerHudService != null) {
            playerHudService.stop();
        }
        if (afkService != null) {
            afkService.stop();
        }
        if (skillCooldownBossBarService != null) {
            skillCooldownBossBarService.stop();
        }
        if (normalAttackDegradationService != null) {
            normalAttackDegradationService.stop();
        }
        if (weaponAttackSkillExecutor != null) {
            weaponAttackSkillExecutor.stop();
        }
        PhantomArcherCastLifecycle.clearAll();
        if (adminMessageBossBarService != null) {
            adminMessageBossBarService.stop();
        }
        if (statusRegenTask != null) {
            statusRegenTask.stop();
        }
        if (campfireRecoveryEffects != null) {
            campfireRecoveryEffects.stop();
        }
        if (overheadDisplayService != null) {
            overheadDisplayService.stop();
        }
        if (bossMechanicService != null) {
            bossMechanicService.stop();
        }
        if (seleneaFieldJumpService != null) {
            seleneaFieldJumpService.stop();
        }
        if (challengeLevelConfirmation != null) {
            challengeLevelConfirmation.closeAll();
        }
        if (dungeonService != null) {
            dungeonService.stop();
        }
        if (bossChallengeService != null) {
            bossChallengeService.stop();
        }
        if (playerDeathService != null) {
            playerDeathService.stop();
        }
        if (invulnerabilityVisualService != null) {
            invulnerabilityVisualService.stop();
        }
        if (conditionTickTask != null) {
            conditionTickTask.stop();
        }
        if (conditionDisplayTask != null) {
            conditionDisplayTask.stop();
        }
        if (conditionCleanupTask != null) {
            conditionCleanupTask.stop();
        }
        if (conditionService != null) {
            conditionService.clearAllRuntimeState();
        }
        if (damageService != null) {
            damageService.stop();
        }
        if (playerPlayTimeSaveTask != null) playerPlayTimeSaveTask.cancel();
        if (serverRecordWorldService != null) serverRecordWorldService.stop();
        if (serverRecordDisplayService != null) serverRecordDisplayService.stop();
        if (textDisplayPlacementService != null) {
            textDisplayPlacementService.saveIfDirty();
            textDisplayPlacementService.stop();
        }
        if (teleporterService != null) {
            teleporterService.stop();
        }
        if (displayTextService != null) {
            displayTextService.stop();
        }
        if (mobAiService != null) {
            mobAiService.stop();
        }
        if (mobSkillService != null) {
            mobSkillService.stop();
        }
        if (reedHoundMobSkillExecutor != null) {
            reedHoundMobSkillExecutor.stop();
        }
        if (brushCrabMobSkillExecutor != null) {
            brushCrabMobSkillExecutor.stop();
        }
        if (sunhareMobSkillExecutor != null) {
            sunhareMobSkillExecutor.stop();
        }
        if (windLizardMobSkillExecutor != null) {
            windLizardMobSkillExecutor.stop();
        }
        if (plainRamMobSkillExecutor != null) {
            plainRamMobSkillExecutor.stop();
        }
        if (bladeMantisMobSkillExecutor != null) {
            bladeMantisMobSkillExecutor.stop();
        }
        if (stonebackBisonMobSkillExecutor != null) {
            stonebackBisonMobSkillExecutor.stop();
        }
        if (stormRaptorMobSkillExecutor != null) {
            stormRaptorMobSkillExecutor.stop();
        }
        if (barkBeetleMobSkillExecutor != null) {
            barkBeetleMobSkillExecutor.stop();
        }
        if (mossFoxMobSkillExecutor != null) {
            mossFoxMobSkillExecutor.stop();
        }
        if (rootweaverRootSnareMobSkillExecutor != null) {
            rootweaverRootSnareMobSkillExecutor.stop();
        }
        if (witchForestSkillSupport != null) {
            witchForestSkillSupport.stop();
        }
        if (greatrootSkillSupport != null) {
            greatrootSkillSupport.stop();
        }
        if (clayGuardLeapMobSkillExecutor != null) {
            clayGuardLeapMobSkillExecutor.stop();
        }
        if (mobProjectileService != null) {
            mobProjectileService.stop();
        }
        if (trainingDummyService != null) {
            trainingDummyService.stop();
        }
        if (mobSpawnerService != null) {
            mobSpawnerService.stop();
        }
        if (worldService != null) {
            worldService.stopDaylightCycle();
        }
        if (gatheringSpawnerService != null) {
            gatheringSpawnerService.stop();
        }
        if (gatheringService != null) {
            gatheringService.stop();
        }
        if (npcPlacementService != null) {
            npcPlacementService.saveIfDirty();
        }
        if (worldSpawnParticleTask != null) {
            worldSpawnParticleTask.stop();
        }
        if (partyService != null) {
            partyService.clearAll();
        }
        if (returnToBaseService != null) {
            returnToBaseService.cancelAll();
        }
        if (hookshotUseService != null) {
            hookshotUseService.shutdown();
        }
        if (fishingRodUseService != null) {
            fishingRodUseService.shutdown();
        }
        if (skillPackDisplay != null) {
            skillPackDisplay.stop();
        }
        if (activeSkillTaskService != null) {
            activeSkillTaskService.stop();
        }
        if (bindCircleRuntimeService != null) {
            bindCircleRuntimeService.stop();
        }
        if (temporarySkillEffectService != null) {
            temporarySkillEffectService.clearAll();
        }
        if (mobTauntService != null) {
            mobTauntService.clearAll();
        }
        if (skillActionRingHoldService != null) {
            skillActionRingHoldService.stop();
        }
        if (skillActionRingService != null) {
            skillActionRingService.stop();
        }
        if (passiveSkillService != null) {
            passiveSkillService.stop();
        }
        if (meditationSkillRuntimeService != null) {
            meditationSkillRuntimeService.clearAll();
        }
        if (justDodgeSkillRuntimeService != null) {
            justDodgeSkillRuntimeService.clearAll();
        }
        if (airShiftSkillRuntimeService != null) {
            airShiftSkillRuntimeService.clearAll();
        }
        if (spellStepSkillRuntimeService != null) {
            spellStepSkillRuntimeService.clearAll();
        }
        if (arcaneFlowSkillRuntimeService != null) {
            arcaneFlowSkillRuntimeService.clearAll();
        }
        if (archmagePhoenixRuntimeService != null) {
            archmagePhoenixRuntimeService.clearAll();
        }
        if (meleeDualCrestRuntimeService != null) {
            meleeDualCrestRuntimeService.shutdown();
        }
        if (rangedStarweaveRuntimeService != null) {
            rangedStarweaveRuntimeService.stop();
        }
        if (wizardSpectralOrreryRuntimeService != null) {
            wizardSpectralOrreryRuntimeService.clearAll();
        }
        if (wizardPrismConditionRuntimeService != null) {
            wizardPrismConditionRuntimeService.clearAll();
        }
        if (bastionStrikeSkillRuntimeService != null) {
            bastionStrikeSkillRuntimeService.clearAll();
        }
        if (seijakuIssenSkillRuntimeService != null) {
            seijakuIssenSkillRuntimeService.clearAll();
        }
        if (paladinHolyFieldRuntimeService != null) {
            paladinHolyFieldRuntimeService.clearAll();
        }
        if (archmageCelestialCircleRuntimeService != null) {
            archmageCelestialCircleRuntimeService.clearAll();
        }
        if (skillMagicCircleRegistry != null) {
            skillMagicCircleRegistry.clear();
        }
        if (paladinHolySmiteRuntimeService != null) {
            paladinHolySmiteRuntimeService.clearAll();
        }
        if (skillTreeService != null) {
            skillTreeService.stop();
        }
        if (skillService != null) {
            skillService.stop();
        }
        if (mobService != null) {
            mobService.destroyAll();
        }
        if (playerCapacityService != null) {
            playerCapacityService.restoreConfiguredMaximum(getServer());
        }
        // AuditLogger をシャットダウン
        AuditLogger.shutdownDefault();
        AuditLoggerRegistry.shutdownAll();
        // コマンドマネージャーをシャットダウン
        CommandManager.getInstance().shutdown();
        getServer().getScheduler().cancelTasks(this);
        if (shadeHedgehogStopFailure != null) throw shadeHedgehogStopFailure;
    }

    /**
     * 設定ファイルとAPI通信に必要な基盤サービスを初期化します。
     *
     * @throws RuntimeException 基盤サービスを初期化できなかった場合
     */
    private void setupInfrastructure() {
        ConfigManager.getInstance().initialize();
        playerCapacityService = new PlayerCapacityService();
        if (!ConfigProperties.getInstance().isNetworkEnabled()) {
            playerCapacityService.applyConfiguredMaximum(getServer());
        }
        ApiHealthChecker.checkAsync();
    }

    /**
     * スペルステップが参照するスキル成功通知とドッジ消費を接続します。
     * 本番初期化と機能間テストで同じ配線を使用します。
     */
    static void configureSpellStepIntegration(
        SkillService skillService,
        DodgeService dodgeService,
        SpellStepSkillRuntimeService spellStepSkillRuntimeService,
        GuideService guideService
    ) {
        dodgeService.setEnergyCostResolver(player ->
            spellStepSkillRuntimeService.consumeFreeDodge(player)
                ? 0.0D
                : DodgeService.DEFAULT_ENERGY_COST
        );
        skillService.registerExecutor(new HunterSpellStepSkillExecutor(spellStepSkillRuntimeService));
        skillService.setPlayerCastSuccessListener((player, skillId) -> {
            spellStepSkillRuntimeService.onSkillCast(
                player,
                skillService.registry().getDefinition(skillId)
            );
            guideService.recordCondition(player, GuideConditionType.SKILL_CAST, skillId);
        });
    }

    /**
     * アーケインフローが参照するスキル成功通知と詠唱時間解決を接続します。
     * 本番初期化と機能間テストで同じ配線を使用します。
     */
    static void configureArcaneFlowIntegration(
        SkillService skillService,
        ArcaneFlowSkillRuntimeService arcaneFlowSkillRuntimeService
    ) {
        skillService.registerExecutor(new MageArcaneFlowSkillExecutor(arcaneFlowSkillRuntimeService));
        skillService.setPlayerCastTimeReductionResolver(
            arcaneFlowSkillRuntimeService::castTimeReductionPercent
        );
        skillService.addPlayerCastSuccessListener((player, skillId) ->
            arcaneFlowSkillRuntimeService.onSkillCast(
                player,
                skillService.registry().getDefinition(skillId)
            )
        );
    }

    /**
     * 武器に対応するスキル発動のガイド進捗通知を接続します。
     */
    static void configureWeaponSkillGuideIntegration(
        SkillService skillService,
        InventoryService inventoryService,
        GuideService guideService
    ) {
        skillService.addPlayerCastSuccessListener((player, skillId) -> {
            if (BuiltInWeaponAttackDefinitions.isNormalAttackSkillId(skillId)) {
                return;
            }
            var skillDefinition = skillService.registry().getDefinition(skillId);
            var weapon = inventoryService.getItemModelInHand(player, EquipmentSlot.HAND);
            if (skillDefinition == null || weapon == null) {
                return;
            }
            skillDefinition.getTags().stream()
                .filter(tag -> tag != null && !tag.isBlank())
                .map(String::trim)
                .distinct()
                .forEach(tag -> guideService.recordCondition(
                    player,
                    GuideConditionType.WEAPON_SKILL_CAST,
                    weapon.getId() + ":" + tag
                ));
        });
    }

    /**
     * クラス変更後に旧職の幻影効果を解除し、パッシブ再計算とガイド進捗通知を接続します。
     */
    static void configureClassChangeGuideIntegration(
        PlayerClassService playerClassService,
        PassiveSkillService passiveSkillService,
        GuideService guideService
    ) {
        configureClassChangeGuideIntegration(playerClassService, passiveSkillService, guideService, player -> { });
    }

    /**
     * 職業固有状態を解除してから、パッシブ再評価とガイド進捗通知を実行します。
     * @param playerClassService 職業変更通知元
     * @param passiveSkillService パッシブ状態の再評価先
     * @param guideService ガイド進捗の通知先
     * @param cleanup 職業変更時に一時状態を破棄する処理
     */
    static void configureClassChangeGuideIntegration(
        PlayerClassService playerClassService,
        PassiveSkillService passiveSkillService,
        GuideService guideService,
        java.util.function.Consumer<AstPlayer> cleanup
    ) {
        playerClassService.setClassChangeListener(player -> {
            cleanup.accept(player);
            PhantomArcherCastLifecycle.clearOwner(player.getBukkit().getUniqueId());
            passiveSkillService.reconcileNow(player);
            guideService.recordCondition(player, GuideConditionType.CLASS_CHANGED, player.getClassId());
        });
    }

    /**
     * スキルツリーノード解放のガイド進捗通知を接続します。
     */
    static void configureSkillTreeGuideIntegration(
        SkillTreeService skillTreeService,
        GuideService guideService
    ) {
        guideService.setSkillTreeService(skillTreeService);
        skillTreeService.setNodeUnlockListener(guideService::recordSkillTreeNodeUnlock);
    }

    /**
     * プラグインの feature 群をセットアップします。
     */
    private void setupFeature() {
        // account
        var accountRepository = new AccountRepository();
        accountService = new AccountService(this, accountRepository);

        // user
        var userRepository = new UserRepository();
        userService = new UserService(userRepository, accountService);
        playerActivityHistoryService = new PlayerActivityHistoryService(this);
        partyService = new PartyService(this, userService);
        partyGui = new PartyGui(partyService);
        partyRecruitmentSettingsGui = new PartyRecruitmentSettingsGui(partyService);
        partyRecruitmentMessageAnvilGui = new PartyRecruitmentMessageAnvilGui();

        // inventory
        var inventoryRepository = new InventoryRepository();
        var equipmentLoadoutRepository = new EquipmentLoadoutRepository();
        inventoryStateRegistry = new PlayerInventoryStateRegistry();
        playerStateExecutor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
        inventoryPersistence = new InventoryPersistence(
            inventoryRepository,
            equipmentLoadoutRepository,
            itemService,
            new io.github.maaasu.astralRecord.feature.mutation.repository.PlayerStateRepository()
        );
        inventorySaveCoordinator = new InventorySaveCoordinator(
            inventoryPersistence,
            inventoryStateRegistry,
            playerStateExecutor
        );
        inventoryService = new InventoryService(
            inventoryRepository,
            equipmentLoadoutRepository,
            itemService,
            itemStackFactory,
            inventoryStateRegistry,
            inventoryPersistence,
            inventorySaveCoordinator
        );
        playerPlayTimeService = new PlayerPlayTimeService(inventoryService);
        inventoryPersistence.registerStateParticipant(playerPlayTimeService::snapshotPlayerState);
        accountModeApplicationService = new AccountModeApplicationService(accountService, inventoryService);
        accountModeApplicationService.setPlayTimeService(playerPlayTimeService);
        accountService.setLocalPlayerSaveRequester(inventoryService::queueLocalPlayerSave);
        inventoryPersistence.registerStateParticipant(accountService::snapshotPlayerState);
        inventoryPersistence.registerStateParticipant(teleporterService::snapshotPlayerState);
        skillTreeService.setInventoryService(inventoryService);
        skillTreeService.setLocalStatePersistence(inventoryService);
        currencyService = new CurrencyService(inventoryService, itemService);
        currencyExchangeGuiEventHandler = new CurrencyExchangeGuiEventHandler(currencyService);
        rebirthService = new RebirthService(this, accountService, inventoryService, itemService);
        playerSettingService = new PlayerSettingService(
            new PlayerSettingRepository(),
            new PlayerSettingDefaults(),
            new PlayerSettingCache(),
            playerStateExecutor
        );
        playerSettingEffectService = new PlayerSettingEffectService(playerSettingService);
        playerSettingService.setLocalPlayerSaveRequester(inventoryService::queueLocalPlayerSave);
        inventoryPersistence.registerStateParticipant(playerSettingService::snapshotPlayerState);
        skillTreeService.setPlayerSettingService(playerSettingService);
        // class
        playerClassService = new PlayerClassService(accountService);
        playerClassService.setInventoryService(inventoryService);
        afkService = new AfkService(playerClassService);
        playerClassService.setAfkStateProvider(afkService::isAfk);
        itemStackFactory.setPlayerClassService(playerClassService);
        playerClassService.setSkillTreeService(skillTreeService);
        skillTreeService.setPlayerClassService(playerClassService);
        partyBoardGui = new PartyBoardGui(partyService, playerClassService);

        playerMessageService = new PlayerMessageService();
        inventoryAutoSaveTask = new InventoryAutoSaveTask(
            inventoryService,
            inventorySaveCoordinator,
            inventoryStateRegistry,
            playerSettingService,
            playerMessageService
        );
        adventureRecordStateService = new AdventureRecordStateService(inventoryService);
        inventoryPersistence.registerStateParticipant(adventureRecordStateService::snapshotPlayerState);
        adventureRecordService = new AdventureRecordService(
            this,
            new AdventureRecordRepository(),
            mobService,
            playerSettingService,
            lootService,
            itemService,
            adventureRecordStateService
        );
        resourcePackService = new ResourcePackService(this, ConfigProperties.getInstance());
        particleDisplayService = new ParticleDisplayService(playerSettingService,
            viewer -> resourcePackService.isBedrock(viewer.getName()));
        skillTreeService.setParticleDisplayService(particleDisplayService);
        hookshotUseService = new HookshotUseService(this, inventoryService, itemService, particleDisplayService);
        mobSpawnerService.setParticleDisplayService(particleDisplayService);
        gatheringSpawnerService.setParticleDisplayService(particleDisplayService);
        GameplaySound.configure(resourcePackService);
        io.github.maaasu.astralRecord.shared.challenge.ChallengeCountdownPresentation.configure(this, resourcePackService);
        io.github.maaasu.astralRecord.shared.gui.GuiResourcePackTitle.configure(this, resourcePackService);
        displayTextService = new DisplayTextService(playerSettingService, resourcePackService);
        textDisplayPlacementService.setDisplayTextService(displayTextService);
        waystonePacketView = new WaystonePacketView(this, teleporterService, particleDisplayService);
        teleporterGui = new TeleporterGui(teleporterService);
        teleporterGuiEventHandler = new TeleporterGuiEventHandler(teleporterGui, teleporterService, inventoryService);
        waystoneHitBoxResolver = new WaystoneHitBoxResolver(teleporterService);
        teleporterService.setRuntimeServices(inventoryService, worldService, waystonePacketView, teleporterGui, teleporterGuiEventHandler, particleDisplayService);
        waystonePacketView.start();
        overworldTeleportService = new OverworldTeleportService(this, worldService, inventoryService, itemService);
        overworldTeleportGui = new OverworldTeleportGui(overworldTeleportService);
        overworldTeleportGuiEventHandler = new OverworldTeleportGuiEventHandler(overworldTeleportGui, overworldTeleportService);
        adminWorldTeleportGui = new AdminWorldTeleportGui(
            getServer().getWorldContainer().toPath(),
            getDataFolder().toPath().resolve("worlds")
        );
        adminWorldTeleportItemEventHandler = new AdminWorldTeleportItemEventHandler(
            this,
            worldService,
            adminWorldTeleportItemService,
            adminWorldTeleportGui
        );
        movementCancelableWaitService = new MovementCancelableWaitService(this);
        bundleUseEffectService = new BundleUseEffectService();
        itemDropAnimationService = new ItemDropAnimationService(this, itemStackFactory, particleDisplayService);
        bundleUseService = new BundleUseService(
            movementCancelableWaitService,
            itemService,
            lootService,
            inventoryService,
            itemStackFactory,
            itemDropAnimationService,
            bundleUseEffectService,
            particleDisplayService
        );
        bundleUseService.setBundleOpenedListener((player, bundleId) ->
            guideService.recordCondition(player, GuideConditionType.BUNDLE_OPENED, bundleId)
        );

        // status
        statusService = new StatusService(itemService, inventoryService);
        statusService.setPlayerClassService(playerClassService);
        statusService.setSkillTreeService(skillTreeService);
        fishingRodUseService = new FishingRodUseService(
            this,
            inventoryService,
            itemService,
            statusService,
            resourcePackService
        );
        inventoryService.setHotbarSlotLock(fishingRodUseService::isHoldingLandedFish);
        buffAcquisitionDisplayService = new BuffAcquisitionDisplayService(displayTextService);
        potionUseService = new PotionUseService(
            movementCancelableWaitService,
            inventoryService,
            statusService,
            buffAcquisitionDisplayService,
            particleDisplayService
        );
        campfireRecoveryEffects = new CampfireRecoveryEffects(
            this, resourcePackService, particleDisplayService, playerSettingService
        );
        statusRegenTask = new StatusRegenTask(statusService, campfireRecoveryEffects::show);
        overheadDisplayService = new OverheadDisplayService(
                displayTextService,
                statusService,
                mobService,
                playerClassService,
                skillTreeService::isSkillTreeWorld
        );
        overheadDisplayService.setAfkStateProvider(afkService::isAfk);

        // combat
        mobDropPresentationService = new MobDropPresentationService(
                this,
                itemService,
                inventoryService,
                itemStackFactory,
                itemDropAnimationService,
                playerSettingService,
                displayTextService
        );
        mobDropPresentationService.setAfkService(afkService);
        gatheringService.setDropPresentationService(mobDropPresentationService);
        fishingMasterService.setDropPresentationService(mobDropPresentationService);
        gatheringService.setAfkService(afkService);
        var mobKnockbackService = new MobKnockbackService(mobService, () -> getServer().getCurrentTick());
        mobVanillaEffectProtectionService = new MobVanillaEffectProtectionService();
        playerDeathService = new PlayerDeathService(
            this,
            accountService,
            statusService,
            mobService,
            worldService,
            displayTextService,
            joinSpawnWorldId
        );
        playerDeathService.setInvulnerabilityVisualService(invulnerabilityVisualService);
        levelUpRewardService = new LevelUpRewardService(
            rebirthService, playerClassService, skillTreeService, statusService, playerDeathService,
            new LevelUpPresentation(this, particleDisplayService)
        );
        mobCombatService = new MobCombatService(
                mobService,
                new MobDropService(lootService),
                mobDropPresentationService,
                partyService,
                adventureRecordService,
                levelUpRewardService,
                statusService,
                particleDisplayService
        );
        mobCombatService.setAfkService(afkService);
        mobCombatService.setPlayerDeathService(playerDeathService);
        damageService = new DamageService(
            statusService,
            mobService,
            mobCombatService,
            mobKnockbackService,
            displayTextService,
            playerSettingService,
            particleDisplayService,
            playerDeathService,
            this
        );
        statusService.setHpRecoveryListener(damageService::presentPlayerHealthRecovery);
        mobService.setHealthRecoveryListener(damageService::presentMobHealthRecovery);
        mobCombatService.setDamageService(damageService);
        petService=new io.github.maaasu.astralRecord.feature.pet.service.PetService(
            this,playerStateExecutor,inventoryService,inventorySaveCoordinator,itemService,itemStackFactory);
        petService.setProgressAuthorityProvider(skillTreeService::snapshotRuntimeAccountAuthority);
        petRuntimeService=new io.github.maaasu.astralRecord.feature.pet.service.PetRuntimeService(
            this,petService,statusService,statusService.getBuffService(),damageService,playerDeathService);
        petRuntimeService.setWorldServices(mobService,displayTextService);
        inventoryService.setPetService(petService);
        petService.setPauseListener(petRuntimeService::dismiss);
        petService.setActivityEligibility(petRuntimeService::hasActivePet);
        petService.setProgressListener(owner->{
            if(AstPlayerCache.get(owner.getBukkit())!=owner)return;
            petRuntimeService.refresh(owner);
            menuView.refreshPetEquipmentSlot(owner.getBukkit());
            if(petGui!=null)petGui.refreshCurrent(owner.getBukkit());
        });
        petService.setRefreshListener(owner->{
            if(AstPlayerCache.get(owner.getBukkit())!=owner)return;
            petRuntimeService.refresh(owner);
            inventoryService.applyInventoriesToGuiOnJoin(owner);
            menuView.refreshPetEquipmentSlot(owner.getBukkit());
            if(petGui!=null)petGui.refreshCurrent(owner.getBukkit());
        });
        petGui=new io.github.maaasu.astralRecord.feature.pet.gui.PetGui(this,petService,inventoryService,itemService,itemStackFactory,mobService);
        damageService.setPetRuntimeService(petRuntimeService);
        mobCombatService.setPetRuntimeService(petRuntimeService);
        combatDpsTrackerService = new CombatDpsTrackerService();
        damageService.setCombatDpsTrackerService(combatDpsTrackerService);
        conditionDisplayService = new ConditionDisplayService(particleDisplayService, mobVanillaEffectProtectionService);
        conditionService = new ConditionService(conditionDisplayService, playerDeathService);
        conditionService.setStatusService(statusService);
        petRuntimeService.setConditionService(conditionService);
        statusService.setConditionService(conditionService);
        var conditionTickService = new ConditionTickService(conditionService, damageService);
        conditionTickTask = new ConditionTickTask(conditionService, conditionTickService);
        conditionDisplayTask = new ConditionDisplayTask(conditionService, conditionDisplayService);
        conditionCleanupTask = new ConditionCleanupTask(conditionService);
        damageService.setConditionService(conditionService);
        mobService.setConditionService(conditionService);

        var playerControlsService = new io.github.maaasu.astralRecord.feature.player.service.PlayerControlsService(accountRepository);
        inventoryPersistence.registerStateParticipant(playerControlsService::snapshotPlayerState);
        inventoryAutoSaveTask.setControlsCapture(playerControlsService::capture);
        var playerSaveCoordinator = new PlayerSaveCoordinator(
            java.util.List.of(
                playerControlsService,
                new AccountClassProgressSaveTask(accountService),
                new InventorySaveTask(inventoryService, inventoryStateRegistry, inventoryPersistence)
            )
        );
        // player
        playerService = new PlayerService(
            userService,
            accountService,
            inventoryService,
            inventorySaveCoordinator,
            inventoryPersistence,
            inventoryStateRegistry,
            statusService,
            playerSaveCoordinator,
            playerRegionService
        );
        playerService.setPetServices(petService,petRuntimeService);
        playerService.setPlayTimeService(playerPlayTimeService);
        playerService.setControlsService(playerControlsService);
        bossFieldInstanceService = new BossFieldInstanceService(this, worldService);
        String bossHubWorldId = getConfig().getString(
            "boss.hubWorldId",
            getConfig().getString("plugin.boss.hubWorldId", "skyhaven_isle")
        );
        InstanceCreationQueueConfig instanceCreationQueueConfig =
                InstanceCreationQueueConfig.from(getConfig());
        ChallengeParticipationRegistry challengeParticipationRegistry = new ChallengeParticipationRegistry();
        arrivalGuard = new ChallengeWaitingHubArrivalGuard();
        var challengeLevelGui = new ChallengeLevelConfirmationGui(this);
        challengeLevelConfirmation = new ChallengeLevelConfirmation(challengeLevelGui);
        getServer().getPluginManager().registerEvents(challengeLevelGui, this);
        var receptionModelView = new ReceptionModelView(resourcePackService);
        getServer().getPluginManager().registerEvents(receptionModelView, this);
        bossChallengeService = new BossChallengeService(
            this,
            mobService,
            worldService,
            partyService,
            playerMessageService,
            bossFieldInstanceService,
            receptionModelView,
            displayTextService,
            playerDeathService,
            bossHubWorldId,
            new InstanceCreationQueue(instanceCreationQueueConfig.boss()),
            challengeParticipationRegistry,
            arrivalGuard
        );
        bossChallengeService.setInvulnerabilityVisualService(invulnerabilityVisualService);
        bossChallengeService.setStatusService(statusService);
        bossChallengeService.setHistoryService(playerActivityHistoryService);
        damageService.setBossChallengeService(bossChallengeService);
        dungeonService = new DungeonService(
            this,
            new DungeonDefinitionRepository(),
            worldService,
            partyService,
            mobService,
            playerMessageService,
            particleDisplayService,
            displayTextService,
            receptionModelView,
            playerDeathService,
            new MobDropService(lootService),
            inventoryService,
            itemService,
            itemStackFactory,
            lootService,
            new AdventureRecordRepository(),
            adventureRecordStateService,
            bossHubWorldId,
            new InstanceCreationQueue(instanceCreationQueueConfig.dungeon()),
            challengeParticipationRegistry,
            arrivalGuard
        );
        dungeonService.setInvulnerabilityVisualService(invulnerabilityVisualService);
        dungeonService.setStatusService(statusService);
        dungeonService.setResourcePackService(resourcePackService);
        dungeonService.setAfkService(afkService);
        dungeonService.setClearListener((player, dungeonId) ->
            guideService.recordCondition(player, GuideConditionType.DUNGEON_CLEARED, dungeonId)
        );
        dungeonService.setCartographTeleportListener((player, dungeonId) ->
            guideService.recordCondition(player, GuideConditionType.CARTOGRAPH_ROOM_TELEPORTED, dungeonId)
        );
        dungeonService.setHistoryService(playerActivityHistoryService);
        instanceTeleportGuiEventHandler = new InstanceTeleportGuiEventHandler(
            new InstanceTeleportGui(),
            new InstanceTeleportService(this, worldService, mobService, dungeonService),
            inventoryService
        );
        partyService.setChallengePartyMutationGuard(playerId ->
            bossChallengeService.isPartyMutationBlocked(playerId)
                || dungeonService.isPartyMutationBlocked(playerId)
        );
        partyService.addMembershipChangeListener(bossChallengeService::handlePartyMembershipChanged);
        partyService.addMembershipChangeListener(dungeonService::handlePartyMembershipChanged);
        damageService.setDungeonService(dungeonService);
        damageService.setMobPlayerDamageListener((mob, victim, damage, lethal) -> {
            try {
                playerActivityHistoryService.recordMobDamage(
                    mob.template().id(), mob.template().displayName(), ActivityPlayerSnapshot.from(victim),
                    damage, lethal, Instant.now()
                );
            } catch (RuntimeException ignored) {
                // 管理用履歴の失敗は combat の正本更新へ影響させない。
            }
        });
        damageService.setMobDeathListener(dungeonService::handleMobDefeated);
        returnToBaseService = new ReturnToBaseService(
            this,
            movementCancelableWaitService,
            worldService,
            inventoryService,
            particleDisplayService,
            dungeonService,
            bossChallengeService,
            joinSpawnWorldId
        );
        bossMechanicService = new BossMechanicService(
            this,
            mobService,
            damageService,
            dungeonService,
            bossChallengeService,
            partyService,
            conditionService,
            particleDisplayService,
            resourcePackService
        );
        bossMechanicService.setMossZombieMotion(mossZombieMotion);
        bossMechanicService.setSeleneaFieldResolver(boss -> {
            var world = boss.spawnLocation().getWorld();
            var master = world == null ? null : worldService.findByBukkitWorld(world);
            return master != null && SeleneaFieldJumpService.FIELD_WORLD_ID.equals(master.id());
        });
        seleneaFieldJumpService = new SeleneaFieldJumpService(this, worldService, playerDeathService);
        getServer().getPluginManager().registerEvents(seleneaFieldJumpService, this);
        bossChallengeCancelGui = new BossChallengeCancelGui();
        damageService.setBossMechanicService(bossMechanicService);
        playerHudService = new PlayerHudService(
            statusService,
            playerClassService,
            accountService,
            currencyService,
            playerSettingService,
            conditionService,
            bossChallengeService,
            worldService,
            skillTreeService,
            resourcePackService
        );
        playerHudService.setCombatDpsTrackerService(combatDpsTrackerService);
        playerHudService.setDungeonService(dungeonService);
        skillTreeService.setPlayerHudService(playerHudService);
        hookshotUseService.setPlayerHudService(playerHudService);

        // dodge
        dodgeService = new DodgeService(
            this,
            statusService,
            inventoryService,
            playerHudService,
            particleDisplayService,
            conditionService
        );
        conditionService.addAppliedListener(dodgeService::onConditionApplied);
        airActionService = new AirActionService(this, playerHudService, particleDisplayService);

        guideService = new GuideService(
            this,
            new GuideRepository(),
            new GuideProgressRepository(),
            itemService,
            playerClassService,
            worldService,
            playerMessageService,
            inventoryService
        );
        guideService.setAdventureRecordService(adventureRecordService);
        inventoryPersistence.registerStateParticipant(guideService::snapshotPlayerState);
        petService.setHatchSuccessListener(player ->
            guideService.recordCondition(player, GuideConditionType.PET_HATCHED, null)
        );
        petRuntimeService.setFollowStartedListener(player ->
            guideService.recordCondition(player, GuideConditionType.PET_FOLLOW_STARTED, null)
        );
        teleporterService.setTeleportSuccessListener((player, waystoneId) ->
            guideService.recordCondition(player, GuideConditionType.WAYSTONE_TELEPORTED, waystoneId)
        );
        guideActionService = new GuideActionService(this, mobService, npcPlacementService, playerMessageService, particleDisplayService);
        guideService.setTutorialCompletedListener(player -> guideActionService.onTutorialCompleted(player.getBukkit()));
        guideService.setTutorialStepChangedListener(guideActionService::refreshTutorialDisplay);
        tutorialGuiMarker = new TutorialGuiMarker(this, guideService);
        guideReminderTask = new GuideReminderTask(playerMessageService, guideService, playerSettingService);
        skillTreePointReminderTask = new SkillTreePointReminderTask(playerMessageService, skillTreeService);
        guideService.setGuideDisplayPolicy(
            player -> playerSettingService.isGuideDisplayEnabled(player.getUser().getUuid()),
            player -> !player.isBedrock() && resourcePackService.hasJavaGuideHud(player.getBukkit().getUniqueId())
        );
        playerHudService.setGuideHud(guideService, guideActionService::tutorialHudInstruction);

        // menu
        guiSessionTransitionService = new GuiSessionTransitionService();
        guiNavigationService = new GuiNavigationService(this);
        menuView = new MenuView(this, guideService);
        menuGuiTransitionService =
            new MenuGuiTransitionService(this, menuView, inventoryService);
        trashService = new TrashService(this, menuView, inventoryService, menuGuiTransitionService);
        sellService = new SellService(this, menuView, inventoryService, menuGuiTransitionService);
        storageService = new StorageService(
            menuView,
            inventoryService,
            itemService,
            inventorySaveCoordinator,
            menuGuiTransitionService,
            playerMessageService
        );
        orbService = new OrbService(
            this,
            inventoryService,
            inventoryStateRegistry,
            itemService,
            itemStackFactory
        );
        orbService.setStatusService(statusService);
        orbService.setUseSuccessListener(guideService::recordEquipmentOrbUse);
        var nexusScriptureGui = new NexusScriptureGui(this, inventoryService, itemService, itemStackFactory,
            new NexusScriptureService(this, inventoryService, inventorySaveCoordinator, itemService));
        orbService.setNexusScriptureGui(nexusScriptureGui);
        getServer().getPluginManager().registerEvents(nexusScriptureGui, this);
        equipmentDurabilityService = new EquipmentDurabilityService(inventoryService, itemService);
        equipmentDurabilityService.setStatusService(statusService);
        equipmentDurabilityService.setEquipmentBrokenListener((player, itemId) ->
            guideService.recordCondition(player, GuideConditionType.EQUIPMENT_BROKEN, itemId)
        );
        equipmentDurabilityReminderTask = new EquipmentDurabilityReminderTask(
            equipmentDurabilityService,
            playerMessageService
        );
        damageService.setEquipmentDurabilityService(equipmentDurabilityService);
        gatheringService.setEquipmentDurabilityService(equipmentDurabilityService);
        playerListGui = new PlayerListGui(worldService);
        playerDetailGui = new PlayerDetailGui(worldService);
        playerSettingGuiSaveService = new PlayerSettingGuiSaveService(
            this, playerSettingService, resourcePackService::hasBedrockQuestHud);
        playerSettingGui = new PlayerSettingGui(playerSettingService, playerSettingGuiSaveService);
        adventureRecordGuiEventHandler = new AdventureRecordGuiEventHandler(
            new AdventureRecordGui(itemService, lootService),
            adventureRecordService,
            inventoryService
        );
        loginBonusService = new LoginBonusService(
            this,
            new LoginBonusGui(),
            inventoryService,
            itemService,
            new LoginBonusClaimRepository()
        );
        loginBonusService.setClaimSuccessListener(player ->
            guideService.recordCondition(player, GuideConditionType.LOGIN_BONUS_CLAIMED, null)
        );
        inventoryPersistence.registerStateParticipant(loginBonusService::snapshotPlayerState);
        partyMemberActionGui = new PartyMemberActionGui();
        mailService = new MailService(this, new MailRepository(), itemService, inventoryService);
        mailUnreadReminderTask = new MailUnreadReminderTask(playerMessageService, mailService);
        guideCompletionRewardService = new GuideCompletionRewardService(
            this, guideService, inventorySaveCoordinator,
            new GuideCompletionRewardRepository(), mailService::invalidateUnreadCount
        );
        guideService.setGuideRewardListener(guideCompletionRewardService::deliverPending);
        playerGuiRenderContextFactory = new PlayerGuiRenderContextFactory(
            currencyService, statusService, skillTreeService,
            mailService, guideService
        );
        donationNotificationService = new DonationNotificationService(this, new DonationNotificationRepository());
        accountBenefitsService = new io.github.maaasu.astralRecord.feature.vip.service.AccountBenefitsService(
            this, inventoryService, inventorySaveCoordinator);
        channelBoostService = new io.github.maaasu.astralRecord.feature.channelboost.ChannelBoostService(this);
        onlinePaidOperationService = new io.github.maaasu.astralRecord.feature.vip.service.OnlinePaidOperationService(
            this, inventoryService, inventorySaveCoordinator);
        mailService.setMailReceivedListener((player, mailId) ->
            guideService.recordCondition(player, GuideConditionType.MAIL_RECEIVED, mailId)
        );
        shopService = new ShopService(
            new ShopRepository(),
            new ShopRecipeRepository(),
            itemService,
            inventoryService,
            currencyService
        );
        shopService.setPurchaseListener((player, entryId) ->
            guideService.recordCondition(player, GuideConditionType.SHOP_PURCHASED, entryId)
        );
        shopService.setPurchaseSavedListener((player, entryId) -> {
            if (marketService != null) {
                marketService.clearCache();
            }
            if (ItemService.PASSIVE_SKILL_SLOT_UNLOCK_TOKEN_ITEM_ID.equals(entryId)
                && passiveSkillService != null) {
                passiveSkillService.markDirty(player);
            }
        });
        itemAdminGuiEventHandler = new ItemAdminGuiEventHandler(
            new ItemAdminGuiView(this, itemStackFactory),
            itemService,
            inventoryService
        );
        shopGui = new ShopGui(this, shopService, itemStackFactory);
        shopGuiEventHandler = new ShopGuiEventHandler(shopGui, shopService, inventoryService);
        questService = new QuestService(
            this,
            new QuestDefinitionRepository(),
            new QuestBoardRepository(),
            new QuestPlayerStateRepository(),
            itemService,
            inventoryService,
            accountService,
            playerClassService,
            statusService,
            particleDisplayService
        );
        guideService.setFifthChapterServices(questService, inventorySaveCoordinator);
        questService.setQuestAcceptedListener((player, questId) ->
            guideService.recordCondition(player, GuideConditionType.QUEST_ACCEPTED, questId)
        );
        questService.setQuestCompletedListener((player, questId) ->
            guideService.recordCondition(player, GuideConditionType.QUEST_COMPLETED, questId)
        );
        questService.setSkillTreeService(skillTreeService);
        questService.setRebirthService(rebirthService);
        questService.setLevelUpRewardService(levelUpRewardService);
        inventoryPersistence.registerStateParticipant(questService::snapshotPlayerState);
        gatheringService.setProgressionServices(levelUpRewardService, particleDisplayService);
        playerHudService.setQuestService(questService);
        questGui = new QuestGui(this, questService);
        questGuiEventHandler = new QuestGuiEventHandler(questGui, questService, inventoryService);
        mobCombatService.setQuestService(questService);
        mobCombatService.setMobDefeatedLevelListener((player, defeated) ->
            guideService.recordCondition(
                player, GuideConditionType.MOB_DEFEATED, defeated.mobId(), defeated.level()
            )
        );
        gatheringService.setQuestService(questService);
        gatheringService.setGatheringCompleteListener((player, spawnerOrGatheringId) ->
            guideService.recordCondition(player, GuideConditionType.GATHERING_COMPLETED, spawnerOrGatheringId)
        );
        tradeGui = new TradeGui();
        goldAmountSettingGui = new GoldAmountSettingGui();
        tradeService = new TradeService(
            this,
            tradeGui,
            goldAmountSettingGui,
            inventoryService,
            currencyService,
            playerMessageService,
            itemService,
            inventorySaveCoordinator
        );
        tradeService.setHistoryService(playerActivityHistoryService);
        marketService = new MarketService(new MarketRepository());
        marketGuiEventHandler = new MarketGuiEventHandler(
            this,
            itemService,
            itemStackFactory,
            marketService,
            inventoryService,
            inventorySaveCoordinator,
            currencyService,
            playerMessageService,
            goldAmountSettingGui,
            playerStateExecutor
        );

        // skill
        skillService = new SkillService(new SkillRepository(), new SkillRegistry(), this);
        skillBindPresetService = new SkillBindPresetService(this, new SkillBindPresetRepository());
        skillCooldownBossBarService = new SkillCooldownBossBarService(skillService);
        skillService.setConditionService(conditionService);
        skillService.setPlayerHudService(playerHudService);
        skillPackDisplay = new SkillPackDisplay(this, resourcePackService, playerSettingService);
        skillService.setSkillPackDisplay(skillPackDisplay);
        meditationSkillRuntimeService = new MeditationSkillRuntimeService(statusService, particleDisplayService, skillPackDisplay);
        justDodgeSkillRuntimeService = new JustDodgeSkillRuntimeService(statusService, particleDisplayService, skillPackDisplay);
        airShiftSkillRuntimeService = new AirShiftSkillRuntimeService(
            statusService,
            justDodgeSkillRuntimeService,
            particleDisplayService,
            skillPackDisplay
        );
        spellStepSkillRuntimeService = new SpellStepSkillRuntimeService(skillPackDisplay);
        arcaneFlowSkillRuntimeService = new ArcaneFlowSkillRuntimeService(particleDisplayService, skillPackDisplay);
        archmagePhoenixRuntimeService = new ArchmagePhoenixRuntimeService(
                particleDisplayService, skillPackDisplay, this, resourcePackService);
        skillService.registerExecutor(new ArchmagePhoenixResonanceExecutor(archmagePhoenixRuntimeService));
        statusService.setPhoenixPresentPredicate(archmagePhoenixRuntimeService::hasLivingPhoenix);
        playerHudService.setArchmagePhoenixRuntimeService(archmagePhoenixRuntimeService);
        damageService.setArchmagePhoenixRuntimeService(archmagePhoenixRuntimeService);
        dodgeService.setSuccessfulDodgeListener(justDodgeSkillRuntimeService::onDodge);
        configureSpellStepIntegration(
            skillService,
            dodgeService,
            spellStepSkillRuntimeService,
            guideService
        );
        configureArcaneFlowIntegration(skillService, arcaneFlowSkillRuntimeService);
        skillMagicCircleRegistry = new SkillMagicCircleRegistry();
        skillService.setPreviewCircleCount(skillMagicCircleRegistry::count);
        wizardPrismConditionRuntimeService = new WizardPrismConditionRuntimeService(
            this, statusService, particleDisplayService, skillMagicCircleRegistry,
            skillPackDisplay
        );
        conditionService.setAppliedListener(wizardPrismConditionRuntimeService::onConditionApplied);
        skillService.registerExecutor(new WizardPrismConditionSkillExecutor(wizardPrismConditionRuntimeService));
        normalAttackDegradationService = new NormalAttackDegradationService(statusService);
        paladinHolySmiteRuntimeService = new PaladinHolySmiteRuntimeService();
        paladinHolyFieldRuntimeService = new PaladinHolyFieldRuntimeService(
            statusService, partyService
        );
        archmageCelestialCircleRuntimeService = new ArchmageCelestialCircleRuntimeService(
            statusService, skillMagicCircleRegistry
        );
        var paladinGuardRuntimeService = new PaladinGuardRuntimeService();
        var paladinGuardianProtectRuntimeService = new PaladinGuardianProtectRuntimeService();
        skillService.setPaladinGuardRuntimeService(paladinGuardRuntimeService);
        playerHudService.setPaladinGuardRuntimeService(paladinGuardRuntimeService);
        damageService.setPaladinGuardRuntimeService(paladinGuardRuntimeService);
        damageService.setPaladinGuardianProtectRuntimeService(paladinGuardianProtectRuntimeService);
        skillService.addPlayerCastSuccessListener(normalAttackDegradationService::onSkillCast);
        damageService.setJustDodgeSkillRuntimeService(justDodgeSkillRuntimeService);
        skillService.registerExecutor(new MeditationSkillExecutor(meditationSkillRuntimeService));
        skillService.registerExecutor(new AdministratorJustDodgeSkillExecutor(justDodgeSkillRuntimeService));
        skillService.registerExecutor(new ArcherAirShiftSkillExecutor(airShiftSkillRuntimeService));
        skillService.registerExecutor(new AdministratorShieldRechargeSkillExecutor(statusService, particleDisplayService, skillPackDisplay));
        skillService.registerExecutor(new SwordsmanShieldActivateSkillExecutor());
        skillService.registerExecutor(new StatusPassiveSkillExecutor());
        skillService.registerExecutor(new PhantomArcherPassiveExecutor(PhantomArcherPassiveExecutor.ATTUNEMENT_ID));
        skillService.registerExecutor(new PhantomArcherPassiveExecutor(PhantomArcherPassiveExecutor.CURSE_ID));
        skillService.registerExecutor(new PhantomArcherPassiveExecutor(PhantomArcherPassiveExecutor.WRAITH_ID));
        skillService.registerExecutor(new WizardBurnMeteorStrikeSkillExecutor());
        skillService.registerExecutor(new PaladinDivineChaserSkillExecutor());
        skillService.registerExecutor(new PaladinDefenseConversionSkillExecutor());
        skillService.registerExecutor(new PaladinGuardConvertSkillExecutor(paladinGuardRuntimeService));
        skillService.registerExecutor(new SharpshooterInheritanceMasterySkillExecutor());
        skillService.registerExecutor(new WizardLightningStrikeSkillExecutor());
        weaponAttackSkillExecutor = new WeaponAttackSkillExecutor(
            particleDisplayService,
            damageService,
            conditionService,
            normalAttackDegradationService,
            paladinHolyFieldRuntimeService,
            new WeaponAttackPackDisplay(this, resourcePackService, playerSettingService, particleDisplayService)
        );
        skillService.registerExecutor(weaponAttackSkillExecutor);
        mobProjectileService = new MobProjectileService(mobService, particleDisplayService);
        temporarySkillEffectService = new TemporarySkillEffectService();
        var mobSkillRegistry = new MobSkillRegistry();
        reedHoundMobSkillExecutor = new ReedHoundMobSkillExecutor(
                mobService, damageService, conditionService, particleDisplayService);
        brushCrabMobSkillExecutor = new BrushCrabMobSkillExecutor(
                mobService, damageService, conditionService, particleDisplayService);
        sunhareMobSkillExecutor = new SunhareMobSkillExecutor(
                mobService, damageService, conditionService, particleDisplayService);
        windLizardMobSkillExecutor = new WindLizardMobSkillExecutor(
                mobService, damageService, conditionService, particleDisplayService);
        mobSkillRegistry.register(reedHoundMobSkillExecutor);
        mobSkillRegistry.register(brushCrabMobSkillExecutor);
        mobSkillRegistry.register(sunhareMobSkillExecutor);
        mobSkillRegistry.register(windLizardMobSkillExecutor);
        plainRamMobSkillExecutor = new PlainRamMobSkillExecutor(
                mobService, damageService, conditionService, particleDisplayService);
        bladeMantisMobSkillExecutor = new BladeMantisMobSkillExecutor(
                mobService, damageService, conditionService, particleDisplayService);
        mobSkillRegistry.register(plainRamMobSkillExecutor);
        mobSkillRegistry.register(bladeMantisMobSkillExecutor);
        stonebackBisonMobSkillExecutor = new StonebackBisonMobSkillExecutor(
                mobService, damageService, conditionService, particleDisplayService);
        stormRaptorMobSkillExecutor = new StormRaptorMobSkillExecutor(
                mobService, damageService, conditionService, particleDisplayService);
        mobSkillRegistry.register(stonebackBisonMobSkillExecutor);
        mobSkillRegistry.register(stormRaptorMobSkillExecutor);
        barkBeetleMobSkillExecutor = new BarkBeetleMobSkillExecutor(
                mobService, damageService, conditionService, particleDisplayService);
        mossFoxMobSkillExecutor = new MossFoxMobSkillExecutor(
                mobService, damageService, conditionService, particleDisplayService);
        mobSkillRegistry.register(barkBeetleMobSkillExecutor);
        mobSkillRegistry.register(mossFoxMobSkillExecutor);
        rootTurtleMobSkillExecutor = new RootTurtleMobSkillExecutor(
                mobService, damageService, conditionService, statusService, particleDisplayService);
        snowWolfMobSkillExecutor = new SnowWolfMobSkillExecutor(
                mobService, damageService, conditionService, particleDisplayService);
        mobSkillRegistry.register(rootTurtleMobSkillExecutor);
        mobSkillRegistry.register(snowWolfMobSkillExecutor);
        iceMothMobSkillExecutor = new IceMothMobSkillExecutor(
                mobService, damageService, conditionService, particleDisplayService);
        frostBoarMobSkillExecutor = new FrostBoarMobSkillExecutor(
                mobService, damageService, conditionService, particleDisplayService);
        mobSkillRegistry.register(iceMothMobSkillExecutor);
        mobSkillRegistry.register(frostBoarMobSkillExecutor);
        shadeHedgehogMobSkillExecutor = new ShadeHedgehogMobSkillExecutor(mobService, damageService, conditionService, particleDisplayService);
        mobSkillRegistry.register(shadeHedgehogMobSkillExecutor);
        thornDeerMobSkillExecutor = new ThornDeerMobSkillExecutor(mobService, damageService, conditionService, particleDisplayService);
        mobSkillRegistry.register(thornDeerMobSkillExecutor);
        canopyOwlMobSkillExecutor = new CanopyOwlMobSkillExecutor(mobService, damageService, conditionService, particleDisplayService);
        mobSkillRegistry.register(canopyOwlMobSkillExecutor);
        ashDrakeMobSkillExecutor = new AshDrakeMobSkillExecutor(mobService, damageService, conditionService, particleDisplayService);
        mobSkillRegistry.register(ashDrakeMobSkillExecutor);
        lavaCrabMobSkillExecutor = new LavaCrabMobSkillExecutor(mobService, damageService, conditionService, particleDisplayService);
        mobSkillRegistry.register(lavaCrabMobSkillExecutor);
        emberSlugMobSkillExecutor = new EmberSlugMobSkillExecutor(mobService, damageService, conditionService, particleDisplayService);
        mobSkillRegistry.register(emberSlugMobSkillExecutor);
        mesaVultureMobSkillExecutor = new MesaVultureMobSkillExecutor(mobService, damageService, conditionService, particleDisplayService);
        mobSkillRegistry.register(mesaVultureMobSkillExecutor);
        sandGeckoMobSkillExecutor = new SandGeckoMobSkillExecutor(mobService, damageService, conditionService, particleDisplayService);
        mobSkillRegistry.register(sandGeckoMobSkillExecutor);
        redScorpionMobSkillExecutor = new RedScorpionMobSkillExecutor(mobService, damageService, conditionService, particleDisplayService);
        mobSkillRegistry.register(redScorpionMobSkillExecutor);
        mobSkillRegistry.register(new SkeletonArcherBowShotMobSkillExecutor(damageService, mobProjectileService));
        mobSkillRegistry.register(new ForestSpiderWebShotMobSkillExecutor(damageService, conditionService, mobProjectileService));
        mobSkillRegistry.register(new ErivaStarhornGroveCircleMobSkillExecutor(mobService, damageService, particleDisplayService));
        rootweaverRootSnareMobSkillExecutor = new RootweaverRootSnareMobSkillExecutor(
            mobService, damageService, conditionService, particleDisplayService
        );
        mobSkillRegistry.register(rootweaverRootSnareMobSkillExecutor);
        mobSkillRegistry.register(new ErivaThornfangPounceMobSkillExecutor(
                mobService, damageService, conditionService, particleDisplayService));
        mobSkillRegistry.register(new ErivaBarkRootSweepMobSkillExecutor(
                mobService, damageService, conditionService, particleDisplayService));
        mobSkillRegistry.register(new ErivaSporeBurstMobSkillExecutor(
                mobService, damageService, conditionService, particleDisplayService));
        greatrootSkillSupport = new GreatrootSkillSupport(
                mobService, damageService, conditionService, particleDisplayService);
        mobSkillRegistry.register(new GreatrootBarkguardComboMobSkillExecutor(greatrootSkillSupport));
        mobSkillRegistry.register(new GreatrootSporecallerBloomMobSkillExecutor(greatrootSkillSupport));
        mobSkillRegistry.register(new GreatrootRootlingBurrowMobSkillExecutor(greatrootSkillSupport));
        witchForestSkillSupport = new WitchForestSkillSupport(
                mobService, damageService, conditionService, particleDisplayService);
        mobSkillRegistry.register(new WitchForestHexBoltMobSkillExecutor(
                witchForestSkillSupport, damageService, conditionService, mobProjectileService));
        mobSkillRegistry.register(new WitchForestCurseWebMobSkillExecutor(
                witchForestSkillSupport, damageService, conditionService, particleDisplayService));
        mobSkillRegistry.register(new WitchForestBrambleLineMobSkillExecutor(
                witchForestSkillSupport, damageService, particleDisplayService));
        mobSkillRegistry.register(new VineSpiderFanWebMobSkillExecutor(damageService, conditionService, mobProjectileService));
        mobSkillRegistry.register(new MossShellShellBashMobSkillExecutor(damageService));
        clayGuardLeapMobSkillExecutor = new ClayGuardLeapMobSkillExecutor(
            mobService, damageService, particleDisplayService
        );
        mobSkillRegistry.register(clayGuardLeapMobSkillExecutor);
        mobSkillRegistry.register(new RyushelFlowerLeapMobSkillExecutor(
            mobService, damageService, temporarySkillEffectService, particleDisplayService
        ));
        mobSkillRegistry.register(new MiddleEarthPiglinRushMobSkillExecutor(mobService, damageService));
        mobSkillRegistry.register(new AllThingsElIceSphereMobSkillExecutor(damageService, conditionService, mobProjectileService));
        mobSkillRegistry.register(new SavannaWitchEmberBoltMobSkillExecutor(damageService, conditionService, mobProjectileService));
        mobSkillRegistry.register(new AllThingsElChargeMobSkillExecutor(mobService, damageService, particleDisplayService));
        var mossZombieSkillSupport = new MossZombieSkillSupport(
            mobService, damageService, conditionService, particleDisplayService, mossZombieMotion,
            dungeonService::activeMobRoomArea);
        mobSkillRegistry.register(new MossZombieMossSlamMobSkillExecutor(mossZombieSkillSupport));
        mobSkillRegistry.register(new MossZombieSporePoolMobSkillExecutor(mossZombieSkillSupport));
        mobSkillRegistry.register(new MossZombieMossQuakeMobSkillExecutor(mossZombieSkillSupport));
        mobSkillRegistry.register(new MossZombieRootLaneMobSkillExecutor(mossZombieSkillSupport));
        mobSkillRegistry.register(new MossZombieBriarRingMobSkillExecutor(mossZombieSkillSupport));
        mobSkillRegistry.register(new AinuaBiteRushMobSkillExecutor(mobService, damageService));
        mobSkillRegistry.register(new AinurindaleFangWaveMobSkillExecutor(mobService, damageService, particleDisplayService));
        mobSkillRegistry.register(new IluvatarFireSphereMobSkillExecutor(damageService, conditionService, mobProjectileService));
        mobSkillRegistry.register(new IluvatarFlameChargeMobSkillExecutor(mobService, damageService, particleDisplayService));
        mobSkillRegistry.register(new TwilightColossusGateSlamSkillExecutor(damageService, particleDisplayService));
        mobSkillRegistry.register(new TwilightColossusRuneBoltSkillExecutor(damageService, particleDisplayService));
        PurpleTreeMobSkillExecutor.createAll(mobService, damageService, particleDisplayService, statusService)
                .forEach(mobSkillRegistry::register);
        mobSkillService = new MobSkillService(mobService, mobSkillRegistry);
        mobSkillService.setDamageService(damageService);
        mobSkillService.setConditionService(conditionService);
        bindCircleRuntimeService = new BindCircleRuntimeService(mobService, mobSkillService);
        bossMechanicService.setBindCircleRuntimeService(bindCircleRuntimeService);
        mobTauntService = new MobTauntService();
        mobService.setDestroyListener(mobInstanceId -> {
            skillService.clearCasterState(mobInstanceId);
            mobSkillService.clearCasterState(mobInstanceId);
            reedHoundMobSkillExecutor.clearCasterState(mobInstanceId);
            brushCrabMobSkillExecutor.clearCasterState(mobInstanceId);
            sunhareMobSkillExecutor.clearCasterState(mobInstanceId);
            windLizardMobSkillExecutor.clearCasterState(mobInstanceId);
            plainRamMobSkillExecutor.clearCasterState(mobInstanceId);
            bladeMantisMobSkillExecutor.clearCasterState(mobInstanceId);
            stonebackBisonMobSkillExecutor.clearCasterState(mobInstanceId);
            stormRaptorMobSkillExecutor.clearCasterState(mobInstanceId);
            barkBeetleMobSkillExecutor.clearCasterState(mobInstanceId);
            mossFoxMobSkillExecutor.clearCasterState(mobInstanceId);
            rootTurtleMobSkillExecutor.handleMobDestroyed(mobInstanceId);
            snowWolfMobSkillExecutor.handleMobDestroyed(mobInstanceId);
            iceMothMobSkillExecutor.handleMobDestroyed(mobInstanceId);
            frostBoarMobSkillExecutor.handleMobDestroyed(mobInstanceId);
            RuntimeException shadeHedgehogDestroyFailure = null;
            try {
                shadeHedgehogMobSkillExecutor.handleMobDestroyed(mobInstanceId);
            } catch (RuntimeException exception) {
                shadeHedgehogDestroyFailure = exception;
            }
            thornDeerMobSkillExecutor.handleMobDestroyed(mobInstanceId);
            canopyOwlMobSkillExecutor.handleMobDestroyed(mobInstanceId);
            ashDrakeMobSkillExecutor.handleMobDestroyed(mobInstanceId);
            lavaCrabMobSkillExecutor.handleMobDestroyed(mobInstanceId);
            emberSlugMobSkillExecutor.handleMobDestroyed(mobInstanceId);
            mesaVultureMobSkillExecutor.handleMobDestroyed(mobInstanceId);
            sandGeckoMobSkillExecutor.handleMobDestroyed(mobInstanceId);
            redScorpionMobSkillExecutor.handleMobDestroyed(mobInstanceId);
            bindCircleRuntimeService.releaseForUltimate(mobInstanceId);
            mobProjectileService.clearCasterState(mobInstanceId);
            clayGuardLeapMobSkillExecutor.handleMobDestroyed(mobInstanceId);
            rootweaverRootSnareMobSkillExecutor.handleMobDestroyed(mobInstanceId);
            witchForestSkillSupport.clearCasterState(mobInstanceId);
            greatrootSkillSupport.clearCasterState(mobInstanceId);
            mobTauntService.clearMob(mobInstanceId);
            bossMechanicService.handleMobDestroyed(mobInstanceId);
            temporarySkillEffectService.clear(mobInstanceId);
            if (shadeHedgehogDestroyFailure != null) throw shadeHedgehogDestroyFailure;
        });
        var activeSkillTargetingService = new SkillTargetingService(mobService);
        var activeSkillEffectService = new SkillEffectService(particleDisplayService, skillPackDisplay);
        activeSkillTaskService = new SkillTaskService(this);
        statusService.setChallengeBuffResetListener(player -> {
            UUID playerId = player.getBukkit().getUniqueId();
            clearSkillbookCombatState(playerId);
            skillService.clearAllCooldowns(playerId);
            temporarySkillEffectService.clear(playerId);
            meditationSkillRuntimeService.interrupt(playerId);
            if (seijakuIssenSkillRuntimeService != null) {
                seijakuIssenSkillRuntimeService.interrupt(playerId);
            }
        });
        mobKnockbackService.setAdditionalKnockbackMultiplier(
            temporarySkillEffectService::knockbackMultiplier
        );
        activeSkillLifecycleService = new ActiveSkillLifecycleService(
            skillService,
            activeSkillTaskService,
            temporarySkillEffectService,
            mobTauntService
        );
        playerDeathService.setDeathStartedListener(playerId -> {
            var player = getServer().getPlayer(playerId);
            if (player != null && skillActionRingService != null) {
                skillActionRingService.closeOpenJavaRing(player);
            }
            seleneaFieldJumpService.clearPlayer(playerId);
            clearSkillbookCombatState(playerId);
            activeSkillLifecycleService.clearAll(playerId);
            PhantomArcherCastLifecycle.clearOwner(playerId);
            archmagePhoenixRuntimeService.onPlayerDeath(playerId);
        });
        SkillCombatService activeSkillCombatService = new SkillCombatService(
            damageService, conditionService, mobKnockbackService, statusService, mobTauntService
        );
        var activeSkillServices = new ActiveSkillServices(
            activeSkillTargetingService,
            activeSkillCombatService,
            activeSkillEffectService,
            new SkillProjectileService(
                activeSkillTargetingService,
                activeSkillEffectService,
                activeSkillTaskService
            ),
            new SkillMovementService(conditionService),
            temporarySkillEffectService,
            activeSkillTaskService,
            new ElementalPrismRuntimeService(),
            skillMagicCircleRegistry
        );
        archmagePhoenixRuntimeService.configureCombat(statusService, activeSkillServices,
            skillMagicCircleRegistry,
            () -> skillService.registry().getDefinition(WizardMeteorExecutor.ID));
        skillService.registerExecutor(new MageBlinkSkillExecutor(activeSkillServices.movement(), skillPackDisplay));
        paladinDivineChaserRuntimeService = new PaladinDivineChaserRuntimeService(
            skillService,
            activeSkillServices.combat(),
            activeSkillServices.effects(),
            activeSkillServices.projectiles(),
            statusService,
            skillPackDisplay
        );
        activeSkillCombatService.setSkillHitListener(paladinDivineChaserRuntimeService::onSkillHit);
        wizardLightningStrikeRuntimeService = new WizardLightningStrikeRuntimeService(
            skillService, activeSkillCombatService, activeSkillServices.effects(), statusService,
            skillPackDisplay
        );
        conditionService.addAppliedListener(wizardLightningStrikeRuntimeService::onConditionApplied);
        bastionStrikeSkillRuntimeService = new BastionStrikeSkillRuntimeService(
            skillService,
            activeSkillServices.targeting(),
            activeSkillServices.combat(),
            activeSkillServices.effects(),
            activeSkillServices.tasks(),
            skillPackDisplay
        );
        damageService.setBastionStrikeSkillRuntimeService(bastionStrikeSkillRuntimeService);
        skillService.registerExecutor(new SwordsmanBastionStrikeExecutor(bastionStrikeSkillRuntimeService));
        seijakuIssenSkillRuntimeService = new SeijakuIssenSkillRuntimeService(
            this,
            skillService,
            activeSkillServices.combat(),
            activeSkillServices.targeting(),
            activeSkillServices.effects(),
            activeSkillServices.tasks(),
            playerHudService,
            skillPackDisplay
        );
        activeSkillLifecycleService.setAdditionalCleanup(playerId -> {
            seijakuIssenSkillRuntimeService.interrupt(playerId);
            clearSkillbookCombatState(playerId);
        });
        playerHudService.setSwordSpiritRenderer(seijakuIssenSkillRuntimeService::spiritActionBar);
        damageService.setSeijakuIssenSkillRuntimeService(seijakuIssenSkillRuntimeService);
        skillService.registerExecutor(new SwordmasterSeijakuIssenExecutor(seijakuIssenSkillRuntimeService));
        ActiveSkillExecutorCatalog.create(
            activeSkillServices,
            archmageCelestialCircleRuntimeService,
            paladinHolyFieldRuntimeService,
            paladinHolySmiteRuntimeService,
            statusService,
            partyService,
            paladinGuardianProtectRuntimeService,
            playerDeathService,
            bossChallengeService,
            dungeonService,
            invulnerabilityVisualService,
            skillService,
            bindCircleRuntimeService,
            seijakuIssenSkillRuntimeService,
            this
        )
            .forEach(skillService::registerExecutor);
        damageService.setTemporarySkillEffectService(temporarySkillEffectService);
        bossMechanicService.setTemporarySkillEffectService(temporarySkillEffectService);
        skillService.registerBuiltInDefinitions(BuiltInWeaponAttackDefinitions.definitions());
        learnedSkillService = new LearnedSkillService(this, new LearnedSkillRepository(), inventoryService);
        guideService.setSecondChapterSkillServices(learnedSkillService, skillBindPresetService);
        skillOwnershipService = new SkillOwnershipService(learnedSkillService);
        inventoryService.setCastDiskHotbarIconService(new CastDiskHotbarIconService(
            skillBindPresetService,
            learnedSkillService,
            skillService
        ));
        skillBindPresetService.setLocalStatePersistence(inventoryService);
        inventoryPersistence.registerStateParticipant(learnedSkillService::snapshotPlayerState);
        inventoryPersistence.registerStateParticipant(skillBindPresetService::snapshotPlayerState);
        inventoryPersistence.registerStateParticipant(skillTreeService::snapshotPlayerState);
        skillPermissionService = new SkillPermissionService(playerClassService, skillTreeService, inventoryService);
        playerDetailGui.setSkillServices(
            skillService,
            skillBindPresetService,
            learnedSkillService,
            skillPermissionService
        );
        skillService.setOwnershipService(skillOwnershipService);
        skillService.setPermissionService(skillPermissionService);
        var learnedSkillResolver = new LearnedSkillResolver(itemService);
        skillService.setLearnedSkillResolver(learnedSkillResolver);
        passiveSkillService = new PassiveSkillService(
            this,
            skillService,
            skillBindPresetService,
            skillOwnershipService,
            skillPermissionService,
            learnedSkillResolver
        );
        passiveSkillService.setStatusService(statusService);
        mageBlinkSkillRuntimeService = new MageBlinkSkillRuntimeService(
            skillService,
            passiveSkillService,
            skillBindPresetService,
            skillOwnershipService
        );
        var wizardBurnMeteorStrikeRuntimeService = new WizardBurnMeteorStrikeRuntimeService(
            skillService, passiveSkillService, statusService, activeSkillServices);
        conditionService.addAppliedListener(wizardBurnMeteorStrikeRuntimeService::onConditionApplied);
        weaponAttackSkillExecutor.setPassiveSkillService(passiveSkillService);
        var inheritanceBuffService = new InheritanceBuffService(
            skillService, passiveSkillService, statusService, activeSkillTaskService);
        weaponAttackSkillExecutor.setInheritanceBuffService(inheritanceBuffService);
        meleeDualCrestRuntimeService = new MeleeDualCrestRuntimeService(
            activeSkillServices, statusService, damageService, skillPackDisplay);
        meleeDualCrestRuntimeService.setPassiveSkillService(passiveSkillService);
        skillService.registerExecutor(new MeleeDualCrestExecutor(meleeDualCrestRuntimeService));
        damageService.setMeleeDualCrestRuntimeService(meleeDualCrestRuntimeService);
        rangedStarweaveRuntimeService = new RangedStarweaveRuntimeService(
            activeSkillServices, inheritanceBuffService, passiveSkillService,
            inventoryService, skillPermissionService, damageService, particleDisplayService,
            skillPackDisplay
        );
        skillService.registerExecutor(new RangedStarweaveFollowupExecutor(rangedStarweaveRuntimeService));
        weaponAttackSkillExecutor.setRangedStarweaveRuntimeService(rangedStarweaveRuntimeService);
        wizardSpectralOrreryRuntimeService = new WizardSpectralOrreryRuntimeService(
            activeSkillServices, statusService, damageService, skillPackDisplay);
        wizardSpectralOrreryRuntimeService.setPassiveSkillService(passiveSkillService);
        skillService.registerExecutor(new WizardSpectralOrreryExecutor(wizardSpectralOrreryRuntimeService));
        damageService.setWizardSpectralOrreryRuntimeService(wizardSpectralOrreryRuntimeService);
        for (var executor : skillService.registry().executors()) {
            if (executor instanceof SharpshooterBuildSupport sharpshooter) {
                sharpshooter.setInheritanceBuffService(inheritanceBuffService);
            }
        }
        var arrowRainExecutor = skillService.registry().getExecutor(
            HunterArrowRainExecutor.ID);
        if (arrowRainExecutor instanceof HunterArrowRainExecutor arrowRain) {
            arrowRain.setInheritanceBuffService(inheritanceBuffService);
        }
        var blastArrowExecutor = skillService.registry().getExecutor(
            AdventurerBlastArrowExecutor.ID);
        if (blastArrowExecutor instanceof AdventurerBlastArrowExecutor blastArrow) {
            blastArrow.setInheritanceBuffService(inheritanceBuffService);
        }
        var quickShotExecutor = skillService.registry().getExecutor(
            AdventurerQuickShotExecutor.ID);
        if (quickShotExecutor instanceof AdventurerQuickShotExecutor quickShot) {
            quickShot.setInheritanceBuffService(inheritanceBuffService);
        }
        var crashArrowExecutor = skillService.registry().getExecutor(
            HunterCrashArrowExecutor.ID);
        if (crashArrowExecutor instanceof HunterCrashArrowExecutor crashArrow) {
            crashArrow.setInheritanceBuffService(inheritanceBuffService);
        }
        var fireArrowExecutor = skillService.registry().getExecutor(
            SharpshooterFireArrowExecutor.ID);
        if (fireArrowExecutor instanceof SharpshooterFireArrowExecutor fireArrow) {
            fireArrow.setInheritanceBuffService(inheritanceBuffService);
        }
        var iceArrowExecutor = skillService.registry().getExecutor(
            SharpshooterIceArrowExecutor.ID);
        if (iceArrowExecutor instanceof SharpshooterIceArrowExecutor iceArrow) {
            iceArrow.setInheritanceBuffService(inheritanceBuffService);
        }
        var spreadingAmbitionExecutor = skillService.registry().getExecutor(
            SharpshooterSpreadingAmbitionExecutor.ID);
        if (spreadingAmbitionExecutor instanceof SharpshooterSpreadingAmbitionExecutor spreadingAmbition) {
            spreadingAmbition.setInheritanceBuffService(inheritanceBuffService);
        }
        var phantomShotExecutor = skillService.registry().getExecutor(
            SharpshooterPhantomShotExecutor.ID);
        if (phantomShotExecutor instanceof SharpshooterPhantomShotExecutor phantomShot) {
            phantomShot.setInheritanceBuffService(inheritanceBuffService);
            phantomShot.setStatusService(statusService);
        }
        paladinDivineChaserRuntimeService.setPassiveSkillService(passiveSkillService);
        wizardLightningStrikeRuntimeService.setPassiveSkillService(passiveSkillService);
        statusService.setPassiveSkillService(passiveSkillService);
        damageService.setPassiveSkillService(passiveSkillService);
        SkillSigilOrbService skillSigilOrbService = new SkillSigilOrbService(
            this,
            inventoryService,
            itemService,
            itemStackFactory,
            skillService,
            learnedSkillService,
            passiveSkillService
        );
        skillSigilOrbService.setSkillPermissionService(skillPermissionService);
        skillSigilOrbService.setUseSuccessListener(
            (player, orbItemId) -> guideService.recordCondition(player, GuideConditionType.ORB_USED, orbItemId)
        );
        orbService.setSkillSigilOrbService(skillSigilOrbService);
        skillService.setPlayerSkillUseListener(
            (player, skillId) -> meditationSkillRuntimeService.interrupt(player.getBukkit().getUniqueId())
        );
        configureWeaponSkillGuideIntegration(skillService, inventoryService, guideService);
        configureClassChangeGuideIntegration(playerClassService, passiveSkillService, guideService,
            player -> seijakuIssenSkillRuntimeService.interrupt(player.getBukkit().getUniqueId()));
        damageService.setPlayerDamageListener(
            player -> meditationSkillRuntimeService.interrupt(player.getBukkit().getUniqueId())
        );
        skillTreeService.setStatusService(statusService);
        configureSkillTreeGuideIntegration(skillTreeService, guideService);
        skillTreeService.setSkillService(skillService);
        skillTreeService.setItemService(itemService);
        skillTreeService.setPassiveSkillService(passiveSkillService);
        skillActionRingService = new SkillActionRingService(
            this, skillBindPresetService, skillService, skillOwnershipService, skillPermissionService, resourcePackService,
            playerHudService
        );
        skillActionRingService.setStatusService(statusService);
        skillActionRingService.setOpenListener(player ->
            guideService.recordCondition(player, GuideConditionType.ACTION_RING_OPENED, null)
        );
        skillBindGui = new SkillBindGui(this, itemService, itemStackFactory, skillService);
        playerDetailGui.setSkillInformationViewServices(skillBindGui, passiveSkillService);
        itemWeaponAttackService = new ItemWeaponAttackService(
            inventoryService,
            skillService,
            normalAttackDegradationService
        );
        skillBindGui.setNormalAttackPreview(itemWeaponAttackService::previewNormalAttack);
        itemWeaponAttackService.setEquipmentDurabilityService(equipmentDurabilityService);
        itemWeaponAttackService.setSeijakuIssenSkillRuntimeService(seijakuIssenSkillRuntimeService);
        PhantomArcherRuntime.configure(passiveSkillService, skillService, itemWeaponAttackService,
            activeSkillServices.effects(), activeSkillTaskService, particleDisplayService, skillPackDisplay);
        getServer().getPluginManager().registerEvents(new PhantomArcherWeaponLifecycleListener(), this);
        getServer().getPluginManager().registerEvents(new RangedStarweaveLifecycleListener(rangedStarweaveRuntimeService), this);
        skillActionRingService.setItemWeaponAttackService(itemWeaponAttackService);
        var skillCooldownHudService = new io.github.maaasu.astralRecord.feature.skill.service.SkillCooldownHudService(
                skillBindPresetService, skillService, skillOwnershipService, skillPermissionService, itemWeaponAttackService);
        playerHudService.setSkillCooldownProvider(skillCooldownHudService::snapshot);
        playerHudService.setActionRingCooldownProvider(skillActionRingService::cooldownHudSnapshot);
        skillActionRingHoldService = new SkillActionRingHoldService(
            this,
            skillActionRingService,
            playerSettingService
        );
        skillActionRingService.setCloseListener(skillActionRingHoldService::cancel);
        progressionPresetApplicationService = new ProgressionPresetApplicationService(accountService, playerClassService,
            skillTreeService, inventoryService, skillBindPresetService, itemService, learnedSkillService, skillService,
            statusService, skillActionRingService, guideService);
        castDiskUseService = new CastDiskUseService(
            this,
            inventoryService,
            itemService,
            skillActionRingService,
            dodgeService,
            new CastDiskGui(skillBindPresetService, skillOwnershipService, skillService)
        );
        conditionService.addAppliedListener(castDiskUseService::onConditionApplied);

        // item, loot, skill, class 等のマスターデータを非同期ロード
        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            try {
                lootService.loadAll();
                itemService.loadAll();
                fishingMasterService.loadAll();
                petService.reloadMaster();
                var skillDefinitions = skillService.loadDefinitions();
                var skillTreeSnapshot = skillTreeService.loadMasterDataSnapshot();
                playerClassService.loadAll();
                guideService.loadAll();
                shopService.warmCaches();
                getServer().getScheduler().runTask(this, () -> {
                    if (startupState.get() == StartupState.FAILED) return;
                    try {
                        skillService.replaceDefinitions(skillDefinitions);
                        skillTreeService.replaceMasterDataSnapshot(skillTreeSnapshot);
                        inventoryService.reconcileUnavailableItemMasterEntries();
                        initialMastersPublished = true;
                        if (worldPlacementRepository.isApiMode()) {
                            reloadWorldPlacements();
                        } else {
                            finishStartup();
                        }
                    } catch (RuntimeException failure) {
                        failStartup(LogId.E_902, failure);
                    }
                });
            } catch (RuntimeException failure) {
                failStartup(LogId.E_902, failure);
            }
        });

        // mob
        mobService.loadAll();
        trainingDummyService.loadAll();
        npcPlacementService.loadAll();
        textDisplayPlacementService.loadAll();
        mobSpawnerService.loadAll();
        gatheringService.loadAll();
        gatheringSpawnerService.loadAll();
        questService.loadAll();
        teleporterService.loadAll();
        // world
        worldService.loadAll();
        dungeonService.loadAll();
        dungeonService.start();
        defenseService = new DefenseService(this, mobService, worldService, playerDeathService, statusService,
            afkService, invulnerabilityVisualService, challengeParticipationRegistry, mobTauntService,
            playerSessionTransitionGuard);
        playerSessionTransitionGuard.setAdditionalTransitionGuard((id, transition) ->
            transition == PlayerSessionTransitionGuard.Transition.PLAYER_STATE_RECOVERY
                || !defenseService.isTransitionBlocked(id));
        mobCombatService.setDefenseService(defenseService);
        damageService.setDefenseService(defenseService);
        playerDeathService.setAdditionalDeathHandler(defenseService::handleParticipantDeath);
        playerDeathService.setImmediateRecoveryListener(defenseService::waivePendingDeathForRevival);
        getServer().getPluginManager().registerEvents(new DefenseListener(defenseService), this);
        mobAiService = new MobAiService(
            mobService,
            mobCombatService,
            mobSkillService,
            playerDeathService,
            particleDisplayService,
            conditionService,
            mobTauntService,
            bindCircleRuntimeService
        );
        mobAiService.start();
        petRuntimeService.start();
        getServer().getPluginManager().registerEvents(petGui,this);
        petSaveTask=getServer().getScheduler().runTaskTimerAsynchronously(this,petService::tickSave,40L,40L);
        petRefreshTask=getServer().getScheduler().runTaskTimer(this,()->AstPlayerCache.getAll().forEach(petRuntimeService::refresh),40L,40L);
        trainingDummyService.start();
        worldSpawnParticleTask = new WorldSpawnParticleTask(this, worldService, particleDisplayService, displayTextService);
        stoneButtonReachService = new StoneButtonReachService(this, worldService);

        // item: ProtocolLib パケットアダプター（icon 差し替え）登録
        itemStackPacketAdapter = new ItemStackPacketAdapter(
            this,
            playerSettingService,
            skillActionRingService,
            skillPermissionService,
            itemService,
            inventoryService,
            resourcePackService,
            dungeonService.cartographHeldMap()
        );
        itemStackPacketAdapter.register();

    }

    /**
     * DiscordSRVが利用できる場合に全体チャット中継を初期化します。
     */
    private void setupDiscordChatBridge() {
        WhitelistService whitelistService = WhitelistService.getInstance();
        if (!ConfigProperties.getInstance().isDiscordEnabled()) {
            globalChatBridge = null;
            playerMessageService.setGlobalChatBridge(null);
            whitelistService.setGlobalChatBridge(null);
            return;
        }
        try {
            globalChatBridge = DiscordSrvChatBridge.create(this, playerMessageService);
            playerMessageService.setGlobalChatBridge(globalChatBridge);
            whitelistService.setGlobalChatBridge(globalChatBridge);
        } catch (LinkageError | RuntimeException exception) {
            globalChatBridge = null;
            playerMessageService.setGlobalChatBridge(null);
            whitelistService.setGlobalChatBridge(null);
            Logger.log(LogId.W_7102, exception, exception.getClass().getSimpleName());
        }
    }

    /** Velocity ProxyとのRPGネットワーク連携を初期化します。 */
    private void setupNetworkBridge() {
        networkBridgeService = new NetworkBridgeService(
            this,
            playerClassService,
            afkService,
            questService,
            playerSessionTransitionGuard
        );
        networkBridgeService.setInvulnerabilityVisualService(invulnerabilityVisualService);
        networkBridgeService.setResourcePackService(resourcePackService);
        playerHudService.setBedrockQuestHudSender(networkBridgeService::sendBedrockQuestHud);
        accountModeApplicationService.setModeAppliedListener(player -> {
            playerClassService.updatePlayerListName(player);
            networkBridgeService.refreshPlayerMetadata(player);
        });
        networkBridgeService.start();
        playerMessageService.setNetworkChatBridge(networkBridgeService);
    }

    /**
     * onEnableから、Pluginが有効な状態でイベントやコマンドなどの機能を登録します。
     */
    private void registerPluginFeatures() {
        // 統合版の一時表示中は、装備操作が実アイテムへ適用される前にクリックを止めます。
        var skillActionRingEventHandler = new SkillActionRingEventHandler(
            skillActionRingService,
            inventoryService,
            playerSettingService,
            skillActionRingHoldService
        );
        eventManager.registerHandler(skillActionRingEventHandler, getServer().getPluginManager());

        // onLoadではまだPluginが無効のため、リスナー登録はonEnableの登録境界で行う。
        getServer().getPluginManager().registerEvents(invulnerabilityVisualService, this);
        eventManager.registerHandler(
            commandRegister.getAccountCloneCommand(),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            commandRegister.getAccountDeleteCommand(),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            commandRegister.getAccountSwitchCommand(),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new GuiClickCooldownEventHandler(inventoryService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new ItemChatShareEventHandler(new ItemChatShareService()),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new GuiSessionTransitionEventHandler(this, guiSessionTransitionService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new GuiNavigationEventHandler(guiNavigationService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new UserLoginEventHandler(userService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new WhitelistConnectionEventHandler(WhitelistService.getInstance()),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new PlayerCapacityEventHandler(
                userService,
                playerCapacityService,
                ConfigProperties.getInstance().isNetworkEnabled()
            ),
            getServer().getPluginManager()
        );
        var menuToolJoinGrantService = new MenuToolJoinGrantService(
            itemService,
            inventoryService,
            action -> getServer().getScheduler().runTask(this, action)
        );
        playerJoinEventHandler = new PlayerJoinEventHandler(
            this,
            playerService,
            skillTreeService,
            questService,
            skillBindPresetService,
            learnedSkillService,
            loginBonusService,
            mailService,
            guideService,
            menuToolJoinGrantService
        );
        var playerStateIncidents = new io.github.maaasu.astralRecord.feature.player.service.PlayerStateIncidentService(
            this, inventoryPersistence::isPlayerStateBlocked, accountId -> {
                if (inventoryPersistence.isPlayerStateBlocked(accountId)) {
                    playerJoinEventHandler.recoverPlayerState(accountId, recovered -> {
                        if (recovered) Logger.info(LogId.I_7212, accountId);
                        else Logger.error(LogId.E_7213, null, accountId);
                    });
                }
            });
        inventoryPersistence.setFailureListener(playerStateIncidents::onFailure);
        playerService.setLogoutStateSavedListener(skillTreeService::finishRuntimeLogout);
        playerJoinEventHandler.setAccountLoadingListener(playerStateIncidents::onAccountLoading);
        inventorySaveCoordinator.setMutationObserver(playerStateIncidents::recordOperation);
        playerJoinEventHandler.setPlayerStateRecoveryAccountDiscarder(accountId -> {
            accountService.discardAccountState(accountId);
            playerSettingService.discardAccountState(accountId);
            adventureRecordStateService.discardAccountState(accountId);
            guideService.discardAccountState(accountId);
            guideCompletionRewardService.discardAccountState(accountId);
            mailService.discardMenuState(accountId);
            loginBonusService.discardAccountState(accountId);
            teleporterService.discardAccountState(accountId);
            questService.discardAccountState(accountId);
            learnedSkillService.discardAccountState(accountId);
            skillBindPresetService.discardAccountState(accountId);
            skillTreeService.discardAccountState(accountId);
        });
        playerJoinEventHandler.setPlayerStateRecoveryRuntimeClearer(player -> {
            loginBonusService.discardPlayerRuntime(player.getUniqueId());
            getServer().getPluginManager().callEvent(
                new io.github.maaasu.astralRecord.feature.player.event.PlayerRuntimeDiscardEvent(player));
        });
        getServer().getPluginManager().registerEvents(playerStateIncidents, this);
        playerJoinEventHandler.setPlayerLoadedListener(player -> {
            playerStateIncidents.onLoaded(player);
            donationNotificationService.pollOnLogin(player);
            accountBenefitsService.onLogin(player);
            var address = player.getBukkit().getAddress();
            if (address != null && address.getAddress() != null) {
                try {
                    playerActivityHistoryService.recordIpObservation(
                        ActivityPlayerSnapshot.from(player), address.getAddress().getHostAddress(), Instant.now()
                    );
                } catch (RuntimeException ignored) {
                    // 管理用履歴の失敗は参加処理を中断しない。
                }
            }
            passiveSkillService.reconcileNow(player);
            if (networkBridgeService != null) {
                networkBridgeService.onPlayerLoaded(player);
            }
        });
        playerJoinEventHandler.setPlayerQuitListener(player -> {
            UUID playerId = player.getBukkit().getUniqueId();
            skillActionRingService.forgetBedrockHotbar(player.getBukkit());
            guideCompletionRewardService.discardAccountState(player.getAccount().getUuid());
            mailService.discardMenuState(player.getAccount().getUuid());
            try {
                clearSkillbookCombatState(playerId);
                meleeDualCrestRuntimeService.forgetPlayer(playerId);
                rangedStarweaveRuntimeService.forgetOwner(playerId);
                wizardSpectralOrreryRuntimeService.clearPlayer(player);
                // 他のパッシブの終了が失敗しても、次アカウントへ不死鳥状態を持ち越さない。
                archmagePhoenixRuntimeService.clearPlayer(player);
                passiveSkillService.onPlayerQuit(player);
                activeSkillLifecycleService.clearAll(playerId);
                PhantomArcherCastLifecycle.clearOwner(playerId);
                meditationSkillRuntimeService.interrupt(playerId);
                justDodgeSkillRuntimeService.clearPlayer(playerId);
                spellStepSkillRuntimeService.clearPlayer(playerId);
                arcaneFlowSkillRuntimeService.clearPlayer(playerId);
                wizardPrismConditionRuntimeService.clearPlayer(playerId);
                bastionStrikeSkillRuntimeService.clearPlayer(playerId);
                seijakuIssenSkillRuntimeService.clearPlayer(playerId);
                paladinHolyFieldRuntimeService.end(playerId);
                archmageCelestialCircleRuntimeService.end(playerId);
                normalAttackDegradationService.clearPlayer(playerId);
                conditionService.clearAll(AstEntity.player(player));
                skillActionRingHoldService.cancel(player.getBukkit());
                skillActionRingService.close(player.getBukkit());
                skillTreeService.restorePlayerVisibility(player.getBukkit());
                skillTreeService.clearPlayerPresentation(player.getBukkit());
                statusService.clearShieldRuntimeState(player);
            } finally {
                // 先行する解除処理が失敗しても、UUID 単位のエアシフト設定は必ず破棄する。
                airShiftSkillRuntimeService.clearPlayer(playerId);
            }
        });
        eventManager.registerHandler(playerJoinEventHandler, getServer().getPluginManager());
        eventManager.registerHandler(
            new GuideHighlightEventHandler(guideActionService),
            getServer().getPluginManager()
        );
        playerAdminDrainService = new io.github.maaasu.astralRecord.feature.playeradmin.service.PlayerAdminDrainService(
            this, playerService, inventorySaveCoordinator, playerJoinEventHandler, skillTreeService,
            ConfigProperties.getInstance().getApiServerId(), skillTreeService.getRuntimeServerSessionId(),
            itemService::getApiItemCatalogHash, playerClassService::getClassCatalogHash
        );
        playerAdminDrainService.start();
        getServer().getPluginManager().registerEvents(
            new io.github.maaasu.astralRecord.feature.playeradmin.event.PlayerAdminFreezeEventHandler(
                playerAdminDrainService::isBlocked), this);
        eventManager.registerHandler(
            new AfkPlayerEventHandler(afkService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new AdminMessageBossBarEventHandler(adminMessageBossBarService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new ManagedChatEventHandler(this),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new LoginBonusGuiEventHandler(loginBonusService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new WorldJoinSpawnEventHandler(this, joinSpawnWorldId, worldService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new WorldChangeTitleEventHandler(worldService, playerRegionService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new PlayerTeleportDisplayEventHandler(overheadDisplayService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new WorldNaturalSpawnBlockEventHandler(
                    this, worldService, mobService,
                    entity -> archmagePhoenixRuntimeService.ownsSummon(entity) || petRuntimeService.ownsSummon(entity)),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            overworldTeleportGuiEventHandler,
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            instanceTeleportGuiEventHandler,
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            adminWorldTeleportItemEventHandler,
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new BuilderGuiEventHandler(builderService, builderGui),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new BaseWorldGatewayEventHandler(this, worldService, overworldTeleportGuiEventHandler, playerDeathService),
            getServer().getPluginManager()
        );
        var baseWorldSpawnTeleportEventHandler = new BaseWorldSpawnTeleportEventHandler(
            worldService,
            overworldTeleportService,
            overworldTeleportGuiEventHandler
        );
        var overworldSpawnReturnEventHandler = new OverworldSpawnReturnEventHandler(
            worldService,
            returnToBaseService,
            arrivalGuard
        );
        var bossEntryEventHandler = new BossEntryEventHandler(bossChallengeService);
        var dungeonInteractionEventHandler = new DungeonInteractionEventHandler(dungeonService, inventoryService);
        var challengeWaitingHubEventHandler = new ChallengeWaitingHubEventHandler(
            worldService,
            bossChallengeService,
            dungeonService,
            arrivalGuard
        );
        eventManager.registerHandler(
            new BossPlayerEventHandler(bossChallengeService, bossMechanicService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new DungeonWorldEventHandler(dungeonService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(challengeWaitingHubEventHandler, getServer().getPluginManager());
        eventManager.registerHandler(dungeonInteractionEventHandler, getServer().getPluginManager());
        var bossChallengeCancelEventHandler = new BossChallengeCancelEventHandler(
            bossChallengeService,
            bossChallengeCancelGui
        );
        eventManager.registerHandler(bossChallengeCancelEventHandler, getServer().getPluginManager());
        eventManager.registerHandler(
            new ResourcePackJoinEventHandler(resourcePackService),
            getServer().getPluginManager()
        );
        var itemInteractionBlockEventHandler = new ItemInteractionBlockEventHandler(
            inventoryService,
            bundleUseService,
            potionUseService
        );
        var hookshotInteractionEventHandler = new HookshotInteractionEventHandler(hookshotUseService);
        var fishingRodInteractionEventHandler = new FishingRodInteractionEventHandler(fishingRodUseService);
        eventManager.registerHandler(itemInteractionBlockEventHandler, getServer().getPluginManager());
        eventManager.registerHandler(hookshotInteractionEventHandler, getServer().getPluginManager());
        eventManager.registerHandler(fishingRodInteractionEventHandler, getServer().getPluginManager());
        eventManager.registerHandler(new FishingEntityEventHandler(), getServer().getPluginManager());
        playerHudService.setSidebarInputBlocked(player -> playerJoinEventHandler.isLoading(player)
            || playerAdminDrainService.isBlocked(player.getUniqueId())
            || playerSessionTransitionGuard.current(player.getUniqueId()) != null
            || skillActionRingService.isOpen(player));
        eventManager.registerHandler(new SidebarBuffPagingEventHandler(playerHudService), getServer().getPluginManager());
        menuOpenEventHandler = new MenuOpenEventHandler(
            this,
            menuView,
            inventoryService,
            currencyService,
            currencyExchangeGuiEventHandler,
            statusService,
            playerGuiRenderContextFactory,
            menuGuiTransitionService,
            trashService,
            sellService,
            storageService,
            returnToBaseService
        );
        guideService.setSeventhChapterReconciledListener(menuOpenEventHandler::refreshGuideProgress);
        eventManager.registerHandler(menuOpenEventHandler, getServer().getPluginManager());
        eventManager.registerHandler(currencyExchangeGuiEventHandler, getServer().getPluginManager());
        mailGuiEventHandler = new MailGuiEventHandler(new MailGuiView(this, itemService), mailService, inventoryService);
        eventManager.registerHandler(
            mailGuiEventHandler,
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            itemAdminGuiEventHandler,
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            shopGuiEventHandler,
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            questGuiEventHandler,
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new TradeGuiEventHandler(
                tradeGui,
                goldAmountSettingGui,
                tradeService,
                inventoryService,
                playerMessageService
            ),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(marketGuiEventHandler, getServer().getPluginManager());
        playerBrowserGuiEventHandler = new PlayerBrowserGuiEventHandler(
            this,
            playerListGui,
            playerDetailGui,
            partyService,
            statusService,
            inventoryService,
            tradeService,
            currencyService,
            playerClassService
        );
        eventManager.registerHandler(
            playerBrowserGuiEventHandler,
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new InventoryEquipmentGuiEventHandler(
                menuView,
                inventoryService,
                currencyService,
                statusService,
                passiveSkillService,
                orbService,
                menuGuiTransitionService,
                menuOpenEventHandler,
                guideService::recordTutorialHeldWeapon
            ),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new PlayerHeldItemStatusEventHandler(this, statusService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new PlayerSettingJoinEventHandler(
                this,
                playerSettingService,
                playerSettingEffectService,
                itemStackPacketAdapter
            ),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new PlayerSettingGuiEventHandler(
                playerSettingGui,
                playerSettingService,
                playerSettingGuiSaveService,
                inventoryService
            ),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            adventureRecordGuiEventHandler,
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            teleporterGuiEventHandler,
            getServer().getPluginManager()
        );
        var teleporterInteractEventHandler = new TeleporterInteractEventHandler(
            teleporterService,
            waystoneHitBoxResolver
        );
        eventManager.registerHandler(
            new TeleporterPlayerEventHandler(this, teleporterService),
            getServer().getPluginManager()
        );
        skillBindGuiEventHandler = new SkillBindGuiEventHandler(
            this,
            skillBindGui,
            skillService,
            skillBindPresetService,
            skillOwnershipService,
            skillPermissionService,
            learnedSkillService,
            passiveSkillService,
            inventoryService
        );
        skillBindGuiEventHandler.setSkillBoundListener((player, skillId) -> {
            guideService.recordConditionSilently(player, GuideConditionType.SKILL_BOUND, skillId);
            guideService.reconcileSecondChapterSkillProgress(player, true);
        });
        eventManager.registerHandler(
            skillBindGuiEventHandler,
            getServer().getPluginManager()
        );
        var skillForgetGui = new SkillForgetGui(this);
        var skillForgetGuiEventHandler = new SkillForgetGuiEventHandler(
            skillForgetGui,
            skillService,
            skillOwnershipService,
            learnedSkillService,
            passiveSkillService,
            inventoryService,
            itemService,
            shopService
        );
        skillForgetGuiEventHandler.setPermissionService(skillPermissionService);
        eventManager.registerHandler(
            skillForgetGuiEventHandler,
            getServer().getPluginManager()
        );
        var rebirthGuiEventHandler = new RebirthGuiEventHandler(
            this,
            new RebirthGui(rebirthService),
            rebirthService,
            skillTreeService
        );
        eventManager.registerHandler(rebirthGuiEventHandler, getServer().getPluginManager());
        eventManager.registerHandler(skillActionRingHoldService, getServer().getPluginManager());
        eventManager.registerHandler(
            new ActiveSkillLifecycleEventHandler(activeSkillLifecycleService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new MeditationSkillEventHandler(meditationSkillRuntimeService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new JustDodgeSkillEventHandler(justDodgeSkillRuntimeService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new AirShiftSkillEventHandler(airShiftSkillRuntimeService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new SpellStepSkillEventHandler(spellStepSkillRuntimeService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new ArcaneFlowSkillEventHandler(arcaneFlowSkillRuntimeService),
            getServer().getPluginManager()
        );
        var playerModeEventHandler = new PlayerModeEventHandler(
            accountModeApplicationService, skillActionRingEventHandler::isBedrockShortcutInput
        );
        eventManager.registerHandler(playerModeEventHandler, getServer().getPluginManager());
        eventManager.registerHandler(
            new PlayerInputEventHandler(airActionService),
            getServer().getPluginManager()
        );
        var playerSneakEventHandler = new PlayerSneakEventHandler(
            airActionService,
            dodgeService,
            airShiftSkillRuntimeService,
            mageBlinkSkillRuntimeService
        );
        var castDiskInteractionEventHandler = new CastDiskInteractionEventHandler(castDiskUseService);
        eventManager.registerHandler(castDiskInteractionEventHandler, getServer().getPluginManager());
        eventManager.registerHandler(
            new PlayerVanillaDamageBlockEventHandler(worldService, bossChallengeService, dungeonService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new PlayerDeathEventHandler(playerDeathService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new ConditionPlayerEventHandler(conditionService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new CombatDamageEventHandler(damageService, skillActionRingService),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new MobVanillaDamageBlockEventHandler(mobService, mobVanillaEffectProtectionService),
            getServer().getPluginManager()
        );
        var mobSpawnerBlockEventHandler = new MobSpawnerBlockEventHandler(mobSpawnerService);
        var gatheringSpawnerBlockEventHandler = new GatheringSpawnerBlockEventHandler(gatheringSpawnerService);
        var gatheringInteractionEventHandler = new GatheringInteractionEventHandler(gatheringService);
        var skillTreeEventHandler = new SkillTreeEventHandler(skillTreeService);
        eventManager.registerHandler(skillTreeEventHandler, getServer().getPluginManager());
        var mobInteractionEventHandler = new MobInteractionEventHandler(
            mobService,
            statusService,
            shopGuiEventHandler,
            menuView,
            playerClassService,
            storageService,
            questGuiEventHandler,
            currencyExchangeGuiEventHandler,
            loginBonusService,
            skillForgetGuiEventHandler,
            marketGuiEventHandler,
            partyBoardGui,
            rebirthGuiEventHandler
        );
        eventManager.registerHandler(
            new TrainingDummyGuiEventHandler(trainingDummyGui, trainingDummyService),
            getServer().getPluginManager()
        );
        var itemWeaponAttackEventHandler = new ItemWeaponAttackEventHandler(
            itemWeaponAttackService,
            skillActionRingService,
            skillTreeService,
            conditionService
        );
        eventManager.registerHandler(
            new PlayerInteractionGatewayEventHandler(
                this,
                java.util.List.of(
                    stoneButtonReachService,
                    bossChallengeCancelEventHandler,
                    bossEntryEventHandler,
                    dungeonInteractionEventHandler,
                    challengeWaitingHubEventHandler,
                    baseWorldSpawnTeleportEventHandler,
                    overworldSpawnReturnEventHandler,
                    hookshotInteractionEventHandler,
                    castDiskInteractionEventHandler,
                    fishingRodInteractionEventHandler,
                    adminWorldTeleportItemEventHandler,
                    itemInteractionBlockEventHandler,
                    menuOpenEventHandler,
                    teleporterInteractEventHandler,
                    skillActionRingEventHandler,
                    playerModeEventHandler,
                    playerSneakEventHandler,
                    mobSpawnerBlockEventHandler,
                    gatheringSpawnerBlockEventHandler,
                    gatheringInteractionEventHandler,
                    skillTreeEventHandler,
                    mobInteractionEventHandler,
                    new TrainingDummyInputResolver(mobService, trainingDummyService, trainingDummyGui),
                    itemWeaponAttackEventHandler
                ),
                playerJoinEventHandler::isLoading,
                skillActionRingService::isOpen,
                skillActionRingService::close,
                new VanillaInteractionResolver(skillActionRingEventHandler::isBedrockShortcutInput),
                player -> inventoryService.isOffhandUseBlocked(AstPlayerCache.get(player))
            ),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new PartyGuiEventHandler(
                partyGui,
                partyMemberActionGui,
                partyRecruitmentSettingsGui,
                partyService,
                playerBrowserGuiEventHandler,
                inventoryService
            ),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new PartyRecruitmentGuiEventHandler(
                partyService,
                partyGui,
                partyRecruitmentSettingsGui,
                partyRecruitmentMessageAnvilGui,
                partyBoardGui,
                inventoryService
            ),
            getServer().getPluginManager()
        );
        eventManager.registerHandler(
            new PartyQuitEventHandler(partyService),
            getServer().getPluginManager()
        );
        worldService.startDaylightCycle(this);
        playerHudService.start(this);
        afkService.start(this);
        skillCooldownBossBarService.start(this);
        normalAttackDegradationService.start(this);
        statusRegenTask.start(this);
        displayTextService.start(this);
        overheadDisplayService.start(this);
        invulnerabilityVisualService.start();
        playerDeathService.start();
        defenseService.start();
        conditionTickTask.start(this);
        conditionDisplayTask.start(this);
        conditionCleanupTask.start(this);
        worldSpawnParticleTask.start();
        stoneButtonReachService.start();
        mobSpawnerService.start();
        gatheringService.start();
        gatheringSpawnerService.start();
        questService.start();
        bossChallengeService.start();
        bossMechanicService.start();
        seleneaFieldJumpService.start();
        passiveSkillService.start();
        skillTreeService.start();
        // インベントリオートセーブ（60 秒）を開始
        inventoryAutoSaveTask.start(this, InventoryAutoSaveTask.DEFAULT_INTERVAL_TICKS);
        guideReminderTask.start(this, GuideReminderTask.DEFAULT_INTERVAL_TICKS);
        mailUnreadReminderTask.start(this, MailUnreadReminderTask.DEFAULT_INTERVAL_TICKS);
        skillTreePointReminderTask.start(this, SkillTreePointReminderTask.DEFAULT_INTERVAL_TICKS);
        guideActionService.startTutorial();
        tutorialGuiMarker.start();
        equipmentDurabilityReminderTask.start(this, EquipmentDurabilityReminderTask.DEFAULT_INTERVAL_TICKS);
    }
    /**
     * AstralRecord のインスタンスを取得します。
     * 他クラスからプラグインインスタンスを取得する必要がある場合に使用します。
     */
    public static AstralRecord getInstance() {
        return instance;
    }

    /**
     * {@link ItemStackFactory} のインスタンスを取得します。
     *
     * @return ItemStackFactory
     */
    public ItemStackFactory getItemStackFactory() {
        return itemStackFactory;
    }

    /** ペット個体のキャッシュと保存サービスを返します。未構築ならnullです。 */
    public io.github.maaasu.astralRecord.feature.pet.service.PetService getPetService(){return petService;}
    /** ペット管理・施設GUIを返します。未構築ならnullです。 */
    public io.github.maaasu.astralRecord.feature.pet.gui.PetGui getPetGui(){return petGui;}

    public ItemService getItemService() {
        return itemService;
    }

    public InventoryService getInventoryService() {
        return inventoryService;
    }

    /**
     * プレイヤーメッセージ送信サービスを取得する。
     *
     * @return プレイヤーメッセージ送信サービス
     */
    public PlayerMessageService getPlayerMessageService() {
        return playerMessageService;
    }

    /**
     * オンラインプレイヤーの参加・退出・再ロードを管理するサービスを取得します。
     *
     * @return プレイヤーサービス。プラグイン有効化完了後に利用可能
     */
    public PlayerService getPlayerService() {
        return playerService;
    }

    /**
     * プレイヤーの参加データ再ロードを管理するイベントハンドラーを取得します。
     *
     * @return プレイヤー参加イベントハンドラー
     */
    public PlayerJoinEventHandler getPlayerJoinEventHandler() {
        return playerJoinEventHandler;
    }

    /**
     * 通貨サービスを取得します。
     *
     * @return 通貨サービス
     */
    public CurrencyService getCurrencyService() {
        return currencyService;
    }

    /**
     * ログインボーナスサービスを取得します。
     *
     * @return ログインボーナスサービス
     */
    public LoginBonusService getLoginBonusService() {
        return loginBonusService;
    }

    /**
     * メニュー GUI 表示ビューを取得します。
     *
     * @return メニュー GUI 表示ビュー
     */
    public MenuView getMenuView() {
        return menuView;
    }

    /**
     * プレイヤー依存 GUI の描画コンテキスト生成ファクトリを取得します。
     *
     * @return GUI 描画コンテキスト生成ファクトリ
     */
    public PlayerGuiRenderContextFactory getPlayerGuiRenderContextFactory() {
        return playerGuiRenderContextFactory;
    }

    public MenuOpenEventHandler getMenuOpenEventHandler() {
        return menuOpenEventHandler;
    }

    public GuideService getGuideService() {
        return guideService;
    }

    /**
     * ガイド詳細画面の案内アクションサービスを取得します。
     *
     * @return ガイド案内アクションサービス
     */
    public GuideActionService getGuideActionService() {
        return guideActionService;
    }

    /** Javaのスキルリング表示中は他の中央タイトルが取り消されるため、章の中央案内を保留します。 */
    public boolean isGuideTitleOccupied(org.bukkit.entity.Player player) {
        var type = player.getOpenInventory().getType();
        return (type != org.bukkit.event.inventory.InventoryType.CRAFTING && type != org.bukkit.event.inventory.InventoryType.CREATIVE)
            || (skillActionRingService != null && skillActionRingService.isOpen(player));
    }

    public TrashService getTrashService() {
        return trashService;
    }

    public SellService getSellService() {
        return sellService;
    }

    public EquipmentDurabilityService getEquipmentDurabilityService() {
        return equipmentDurabilityService;
    }

    public StorageService getStorageService() {
        return storageService;
    }

    public PlayerListGui getPlayerListGui() {
        return playerListGui;
    }

    public PlayerDetailGui getPlayerDetailGui() {
        return playerDetailGui;
    }

    public PlayerBrowserGuiEventHandler getPlayerBrowserGuiEventHandler() {
        return playerBrowserGuiEventHandler;
    }

    /**
     * GUI セッション履歴サービスを取得します。
     *
     * @return GUI セッション履歴サービス
     */
    public GuiNavigationService getGuiNavigationService() {
        return guiNavigationService;
    }

    public UserService getUserService() {
        return userService;
    }

    public AccountService getAccountService() {
        return accountService;
    }

    public RebirthService getRebirthService() {
        return rebirthService;
    }

    /**
     * 確定済みの経験値報酬で生じたレベルアップを反映するサービスを返します。
     *
     * @return 初期化済みのレベルアップ処理
     */
    public LevelUpRewardService getLevelUpRewardService() {
        return levelUpRewardService;
    }

    public AccountModeApplicationService getAccountModeApplicationService() {
        return accountModeApplicationService;
    }

    /** @return 開発環境で戦闘検証用の進行プリセットが有効な場合は true */
    public boolean isProgressionPresetEnabled() {
        return getConfig().getBoolean("progressionPresets.enabled")
            && getConfig().getBoolean("plugin.debugMode")
            && "dev".equals(getConfig().getString("worldPlacements.environment"));
    }

    /** @return 公開済みの進行プリセット一覧 */
    public List<ProgressionPreset> getProgressionPresets() {
        return progressionPresets;
    }

    /** @return 選択中アカウントへの進行プリセット適用サービス */
    public ProgressionPresetApplicationService getProgressionPresetApplicationService() {
        return progressionPresetApplicationService;
    }

    public StatusService getStatusService() {
        return statusService;
    }

    /**
     * TextDisplay 基盤サービスを返します。
     *
     * @return TextDisplay 基盤サービス
     */
    public DisplayTextService getDisplayTextService() {
        return displayTextService;
    }

    public OverheadDisplayService getOverheadDisplayService() {
        return overheadDisplayService;
    }

    public MobService getMobService() {
        return mobService;
    }

    /**
     * Mob のバニラ由来可視状態保護サービスを取得します。
     *
     * @return Mob バニラ可視状態保護サービス
     */
    public MobVanillaEffectProtectionService getMobVanillaEffectProtectionService() {
        return mobVanillaEffectProtectionService;
    }

    /**
     * Mob スポナーサービスを取得します。
     *
     * @return Mob スポナーサービス
     */
    public MobSpawnerService getMobSpawnerService() {
        return mobSpawnerService;
    }

    public PlayerSettingService getPlayerSettingService() {
        return playerSettingService;
    }

    /**
     * プレイヤー設定由来の Bukkit 効果同期サービスを取得します。
     *
     * @return プレイヤー設定効果サービス
     */
    public PlayerSettingEffectService getPlayerSettingEffectService() {
        return playerSettingEffectService;
    }

    public PlayerSettingGui getPlayerSettingGui() {
        return playerSettingGui;
    }

    /**
     * クエスト追跡HUDだけにプレイヤーの新しい表示設定を反映します。メインスレッド専用です。
     *
     * @param player 設定が更新されたプレイヤー
     */
    /** Repaints the screen controls without replacing unrelated HUD channels. */
    public void refreshScreenHud(AstPlayer player) {
        if (guideActionService != null) guideActionService.refreshTutorialDisplay(player);
        playerHudService.refreshScreenHud(player);
    }

    public void refreshQuestHud(AstPlayer player) {
        playerHudService.refreshQuestHud(player);
    }

    /**
     * プレイヤー向け ItemStack パケット表示アダプタを取得します。
     *
     * @return 登録済み ItemStack パケット表示アダプタ
     */
    public ItemStackPacketAdapter getItemStackPacketAdapter() {
        return itemStackPacketAdapter;
    }

    /**
     * スキルサービスを取得します。
     *
     * @return スキルサービス
     */
    public SkillService getSkillService() {
        return skillService;
    }

    /**
     * スキルツリーサービスを返します。
     *
     * @return スキルツリーサービス
     */
    public SkillTreeService getSkillTreeService() {
        return skillTreeService;
    }

    /** アカウント単位のVIPとインスタンス優先回数を管理するサービスを返します。 */
    public io.github.maaasu.astralRecord.feature.vip.service.AccountBenefitsService getAccountBenefitsService() {
        return accountBenefitsService;
    }

    /** 現在チャンネルのAPI確定済みブースト状態を返します。 */
    public io.github.maaasu.astralRecord.feature.channelboost.ChannelBoostService getChannelBoostService() {
        return channelBoostService;
    }

    /**
     * スキルバインド GUI イベントハンドラを返します。
     *
     * @return スキルバインド GUI イベントハンドラ
     */
    public SkillBindGuiEventHandler getSkillBindGuiEventHandler() {
        return skillBindGuiEventHandler;
    }

    /**
     * 戦闘ダメージサービスを取得します。
     *
     * @return 戦闘ダメージサービス
     */
    public DamageService getDamageService() {
        return damageService;
    }

    /**
     * 職業サービスを取得します。
     *
     * @return 職業サービス
     */
    public PlayerClassService getPlayerClassService() {
        return playerClassService;
    }

    /** Velocity Proxy連携サービスを返します。 */
    public NetworkBridgeService getNetworkBridgeService() {
        return networkBridgeService;
    }

    /**
     * チャンネル移動とアカウント切替で共有するセッション遷移ゲートを返します。
     *
     * @return Plugin プロセス内で共有するセッション遷移ゲート
     */
    public PlayerSessionTransitionGuard getPlayerSessionTransitionGuard() {
        return playerSessionTransitionGuard;
    }

    /**
     * WorldMasterData サービスを取得します。
     *
     * @return WorldMasterData サービス
     */
    public WorldService getWorldService() {
        return worldService;
    }

    /** @return 開始時世代の釣り定義と釣果付与を管理するサービス */
    public FishingMasterService getFishingMasterService() {
        return fishingMasterService;
    }

    /**
     * 配置 API の全種別を非同期取得し、同一 revision をメインスレッドで一括公開します。
     * マスターデータ自動再読込とは独立し、失敗時は公開済み配置を維持します。
     *
     * @return 公開済みスナップショットを返す future。local モードでは例外完了
     */
    public @org.jetbrains.annotations.NotNull CompletableFuture<WorldPlacementRepository.Snapshot> reloadWorldPlacements() {
        if (worldPlacementRepository == null || !worldPlacementRepository.isApiMode()) {
            return CompletableFuture.failedFuture(new IllegalStateException("World placements are in local mode"));
        }
        CompletableFuture<WorldPlacementRepository.Snapshot> completion = new CompletableFuture<>();
        while (true) {
            CompletableFuture<WorldPlacementRepository.Snapshot> current = worldPlacementReloadInFlight.get();
            if (current != null && !current.isDone()) {
                return current;
            }
            if (worldPlacementReloadInFlight.compareAndSet(current, completion)) {
                break;
            }
        }
        AsyncTaskUtil.supplyAsync(this, worldPlacementRepository::fetchSnapshot).whenComplete((snapshot, failure) -> {
            if (failure != null) {
                Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                Logger.log(LogId.E_6411, cause, cause.getMessage());
                completion.completeExceptionally(cause);
                worldPlacementReloadInFlight.compareAndSet(completion, null);
                return;
            }
            try {
                AsyncTaskUtil.runSync(this, () -> {
                    if (!isEnabled() || worldPlacementReloadInFlight.get() != completion) {
                        completion.completeExceptionally(new IllegalStateException("World placement reload was cancelled"));
                        return;
                    }
                    var previousSpawner = mobSpawnerService.snapshotPublishedState();
                    var previousNpc = npcPlacementService.snapshotPublishedPlacements();
                    var previousWaystone = teleporterService.snapshotPublishedDefinitions();
                    try {
                        mobSpawnerService.replacePlacementSnapshot(snapshot.spawners());
                        npcPlacementService.replacePlacementSnapshot(snapshot.npcs());
                        teleporterService.replaceDefinitionSnapshot(snapshot.waystones());
                        npcPlacementService.activatePlacementSnapshot();
                        teleporterService.syncAllViews();
                        if (initialMastersPublished) {
                            finishStartup();
                        }
                        Logger.log(LogId.I_6410, snapshot.revision(),
                            snapshot.spawners().size(), snapshot.npcs().size(), snapshot.waystones().size());
                        completion.complete(snapshot);
                    } catch (RuntimeException publicationFailure) {
                        try {
                            mobSpawnerService.restorePublishedState(previousSpawner);
                            npcPlacementService.replacePlacementSnapshot(previousNpc);
                            teleporterService.replaceDefinitionSnapshot(previousWaystone);
                            npcPlacementService.activatePlacementSnapshot();
                            teleporterService.syncAllViews();
                        } catch (RuntimeException rollbackFailure) {
                            publicationFailure.addSuppressed(rollbackFailure);
                        }
                        Logger.log(LogId.E_6411, publicationFailure, publicationFailure.getMessage());
                        completion.completeExceptionally(publicationFailure);
                    } finally {
                        worldPlacementReloadInFlight.compareAndSet(completion, null);
                    }
                });
            } catch (RuntimeException schedulingFailure) {
                Logger.log(LogId.E_6411, schedulingFailure, schedulingFailure.getMessage());
                completion.completeExceptionally(schedulingFailure);
                worldPlacementReloadInFlight.compareAndSet(completion, null);
            }
        });
        return completion;
    }

    /**
     * 配置 API の保存確認後に呼び出し、保存前に始まった取得を待ってから最新状態を再読込します。
     *
     * @return 最新の公開済みスナップショットを返す future。停止中や再読込失敗時は例外完了
     */
    public @org.jetbrains.annotations.NotNull CompletableFuture<WorldPlacementRepository.Snapshot> reloadWorldPlacementsAfterWrite() {
        var pending = worldPlacementReloadInFlight.get();
        var ready = pending == null ? CompletableFuture.completedFuture(null) : pending.handle((snapshot, failure) -> null);
        return ready.thenCompose(ignored -> isEnabled() ? reloadWorldPlacements()
            : CompletableFuture.failedFuture(new IllegalStateException("Plugin is disabled")));
    }

    /**
     * API由来のマスターデータ再読込を開始します。
     *
     * <p>RepositoryのAPI I/O は非同期 task で実行し、Bukkit API と実行時キャッシュへの公開だけを
     * メインスレッドへ戻します。同時に実行できる再読込は 1 件だけです。</p>
     *
     * 個別の実行時反映失敗は警告ログと完了結果へ記録し、残りの反映を継続します。
     *
     * @return 開始結果と、公開件数・反映失敗対象を返す完了 future
     */
    public @org.jetbrains.annotations.NotNull MasterDataReloadStart reloadMasterData() {
        if (startupState.get() != StartupState.READY) {
            return new MasterDataReloadStart(false, CompletableFuture.failedFuture(
                    new IllegalStateException("Startup masters are not ready")));
        }
        CompletableFuture<MasterDataReloadResult> completion = new CompletableFuture<>();
        while (true) {
            CompletableFuture<MasterDataReloadResult> current = masterDataReloadInFlight.get();
            if (current != null && !current.isDone()) {
                return new MasterDataReloadStart(false, current);
            }
            if (current != null && !masterDataReloadInFlight.compareAndSet(current, null)) {
                continue;
            }
            if (masterDataReloadInFlight.compareAndSet(null, completion)) {
                break;
            }
        }

        long generation = masterDataReloadGeneration.incrementAndGet();
        try {
            AsyncTaskUtil.supplyAsync(this, this::prepareMasterDataReload)
                .whenComplete((plan, throwable) -> {
                    if (throwable != null) {
                        if (isCurrentMasterDataReload(completion, generation)) {
                            completion.completeExceptionally(throwable);
                            masterDataReloadInFlight.compareAndSet(completion, null);
                        } else {
                            completion.completeExceptionally(
                                new IllegalStateException("古いマスターデータ再読込の完了結果です", throwable)
                            );
                        }
                        return;
                    }
                    try {
                        AsyncTaskUtil.runSync(this, () -> publishMasterDataReload(completion, generation, plan));
                    } catch (RuntimeException schedulingFailure) {
                        if (isCurrentMasterDataReload(completion, generation)) {
                            completion.completeExceptionally(schedulingFailure);
                            masterDataReloadInFlight.compareAndSet(completion, null);
                        } else {
                            completion.completeExceptionally(
                                new IllegalStateException("古いマスターデータ再読込の完了結果です", schedulingFailure)
                            );
                        }
                    }
                });
        } catch (RuntimeException schedulingFailure) {
            masterDataReloadInFlight.compareAndSet(completion, null);
            completion.completeExceptionally(schedulingFailure);
        }
        return new MasterDataReloadStart(true, completion);
    }

    private @org.jetbrains.annotations.NotNull MasterDataReloadPlan prepareMasterDataReload() {
        RuntimeFilebaseRepository repository = RuntimeFilebaseRepository.getInstance();
        RuntimeFilebaseSnapshot snapshot = repository.loadSnapshot();
        return repository.withSnapshot(snapshot, () -> loadMasterDataReloadPlan(snapshot));
    }

    /**
     * マスタのスナップショットと公開・有効化処理を準備します。
     * アイテム公開時は、表示用および次回付与用のバフ定義キャッシュも破棄します。
     *
     * @param runtimeFilebaseSnapshot APIから取得した準備中のマスタスナップショット
     * @return メインスレッドで公開する再読込計画
     */
    private @org.jetbrains.annotations.NotNull MasterDataReloadPlan loadMasterDataReloadPlan(
        @org.jetbrains.annotations.NotNull RuntimeFilebaseSnapshot runtimeFilebaseSnapshot
    ) {
        var lootSnapshot = lootService.loadSnapshot();
        int loaded = lootSnapshot.size();
        List<Runnable> publications = new ArrayList<>();
        List<MasterDataActivation> activations = new ArrayList<>();
        publications.add(() -> lootService.replaceSnapshot(lootSnapshot));

        var itemSnapshot = itemService.loadMasterDataSnapshot();
        var fishingSnapshot = fishingMasterService.loadSnapshot(itemSnapshot.items(), lootSnapshot);
        loaded += fishingSnapshot.size();
        publications.add(() -> fishingMasterService.replaceSnapshot(fishingSnapshot));
        loaded += itemSnapshot.size();
        publications.add(() -> {
            itemService.replaceMasterDataSnapshot(itemSnapshot);
            statusService.getBuffService().clearMasterDataCache();
            itemStackFactory.clearCache();
        });

        var petSnapshot=petService.loadMasterSnapshot();
        loaded+=petSnapshot.speciesIds().size();
        publications.add(()->petService.publishMasterSnapshot(petSnapshot));
        activations.add(new MasterDataActivation(ActivationTarget.PET,()->AstPlayerCache.getAll().forEach(petRuntimeService::refresh)));

        var skillDefinitions = skillService.loadDefinitions();
        loaded += skillDefinitions.size();
        publications.add(() -> skillService.replaceDefinitions(skillDefinitions));

        var skillTreeSnapshot = skillTreeService.loadMasterDataSnapshot();
        loaded += skillTreeSnapshot.nodes().size();

        var classSnapshot = playerClassService.loadSnapshot();
        loaded += classSnapshot.size();
        publications.add(() -> {
            playerClassService.replaceSnapshot(classSnapshot);
            AstPlayerCache.getAll().forEach(statusService::refreshStatus);
        });
        publications.add(() -> skillTreeService.replaceMasterDataSnapshot(skillTreeSnapshot));
        var guideSnapshot = guideService.loadEntrySnapshot();
        loaded += guideSnapshot.size();
        publications.add(() -> guideService.replaceEntrySnapshot(guideSnapshot));
        var previousHuntGuide = guideService.getById(GuideEntry.SECOND_CHAPTER_ID);
        var previousWeaponGuide = guideService.getById(GuideEntry.THIRD_CHAPTER_ID);
        var previousSkillTreeGuide = guideService.getById(GuideEntry.FOURTH_CHAPTER_ID);
        var previousCraftingGuide = guideService.getById(GuideEntry.FIFTH_CHAPTER_ID);
        var previousClassChangeGuide = guideService.getById(GuideEntry.SIXTH_CHAPTER_ID);
        var previousDungeonGuide = guideService.getById(GuideEntry.SEVENTH_CHAPTER_ID);
        var dungeonGuide = guideSnapshot.stream()
            .filter(guide -> GuideEntry.SEVENTH_CHAPTER_ID.equals(guide.id()))
            .findFirst().orElse(null);
        if (!java.util.Objects.equals(previousDungeonGuide, dungeonGuide) || guideSnapshot.stream().anyMatch(guide ->
            (GuideEntry.SECOND_CHAPTER_ID.equals(guide.id()) && !guide.equals(previousHuntGuide))
                || (GuideEntry.THIRD_CHAPTER_ID.equals(guide.id()) && !guide.equals(previousWeaponGuide))
                || (GuideEntry.FOURTH_CHAPTER_ID.equals(guide.id()) && !guide.equals(previousSkillTreeGuide))
                || (GuideEntry.FIFTH_CHAPTER_ID.equals(guide.id()) && !guide.equals(previousCraftingGuide))
                || (GuideEntry.SIXTH_CHAPTER_ID.equals(guide.id()) && !guide.equals(previousClassChangeGuide)))) {
            activations.add(new MasterDataActivation(ActivationTarget.GUIDE, () -> AstPlayerCache.getAll().stream()
                .filter(player -> player.getBukkit().isOnline())
                .forEach(player -> {
                    reconcileReloadedQuestGuideProgress(player);
                    guideService.reconcileSecondChapterSkillProgress(player, false);
                    guideService.reconcileThirdChapterEquipmentProgress(player);
                    guideService.reconcileFourthChapterSkillProgress(player, false);
                    guideService.reconcileFifthChapterProgress(player);
                    guideService.reconcileSixthChapterProgress(player);
                    guideService.reconcileSeventhChapterProgress(player);
                    refreshQuestHud(player);
                })));
        }

        var mobSnapshot = mobService.loadTemplateSnapshot();
        loaded += mobSnapshot.size();

        var npcSnapshot = npcPlacementService.loadPlacementSnapshot();
        loaded += npcSnapshot.size();
        if (!worldPlacementRepository.isApiMode()) {
            publications.add(() -> npcPlacementService.replacePlacementSnapshot(npcSnapshot));
        }
        activations.add(new MasterDataActivation(ActivationTarget.NPC, npcPlacementService::activatePlacementSnapshot));

        var mobSpawnerSnapshot = mobSpawnerService.loadMasterDataSnapshot();
        loaded += mobSpawnerSnapshot.definitions().size();

        var gatheringSnapshot = gatheringService.loadDefinitionSnapshot();
        loaded += gatheringSnapshot.size();
        publications.add(() -> gatheringService.replaceDefinitionSnapshot(gatheringSnapshot));
        activations.add(new MasterDataActivation(ActivationTarget.GATHERING, gatheringService::activateDefinitionSnapshot));

        var gatheringSpawnerSnapshot = gatheringSpawnerService.loadMasterDataSnapshot();
        loaded += gatheringSpawnerSnapshot.definitions().size();
        publications.add(() -> gatheringSpawnerService.replaceMasterDataSnapshot(gatheringSpawnerSnapshot));

        var questSnapshot = questService.loadMasterDataSnapshot();
        loaded += questSnapshot.quests().size();
        publications.add(() -> questService.replaceMasterDataSnapshot(questSnapshot));

        var teleporterSnapshot = teleporterService.loadDefinitionSnapshot();
        loaded += teleporterSnapshot.size();
        if (!worldPlacementRepository.isApiMode()) {
            publications.add(() -> teleporterService.replaceDefinitionSnapshot(teleporterSnapshot));
        }

        var worldSnapshot = worldService.loadDefinitionSnapshot();
        loaded += worldSnapshot.worlds().size();
        publications.add(() -> worldService.replaceDefinitionSnapshot(worldSnapshot));
        activations.add(new MasterDataActivation(
            ActivationTarget.WORLD,
            () -> worldService.activateDefinitionSnapshot(worldSnapshot)
        ));

        var dungeonSnapshot = dungeonService.loadDefinitionSnapshot(
            mobSnapshot,
            worldSnapshot.worldsById()
        );
        loaded += dungeonSnapshot.loadedById().size();
        publications.add(() -> dungeonService.replaceDefinitionSnapshot(dungeonSnapshot));

        var shopSnapshot = shopService.loadCacheSnapshot();
        loaded += shopSnapshot.size();
        publications.add(() -> shopService.replaceCacheSnapshot(shopSnapshot));
        List<ProgressionPreset> presets = isProgressionPresetEnabled()
            ? ProgressionPresetRepository.load(runtimeFilebaseSnapshot) : List.of();
        loaded += presets.size();
        return new MasterDataReloadPlan(
            loaded,
            runtimeFilebaseSnapshot,
            presets,
            mobSnapshot,
            mobSpawnerSnapshot,
            List.copyOf(publications),
            List.copyOf(activations)
        );
    }

    /**
     * 死亡・世界移動・チャレンジ初期化でスキルブックの連携と予約追撃を解除します。
     * 習得個体のバインドは保持し、同じ装備での次の戦闘から再び蓄積できます。
     *
     * @param playerId 現セッションのプレイヤーUUID
     */
    private void clearSkillbookCombatState(UUID playerId) {
        if (meleeDualCrestRuntimeService != null) meleeDualCrestRuntimeService.clearPlayer(playerId);
        if (rangedStarweaveRuntimeService != null) rangedStarweaveRuntimeService.clearOwner(playerId);
        AstPlayer player = AstPlayerCache.get(playerId);
        if (player != null && wizardSpectralOrreryRuntimeService != null) {
            wizardSpectralOrreryRuntimeService.resetPlayer(player);
        }
    }

    /**
     * 受注・報告の保存境界が閉じてから、再読込したガイドへ討伐依頼の状態を主スレッドで反映します。
     * @param player 再読込時にオンラインのプレイヤー
     */
    private void reconcileReloadedQuestGuideProgress(AstPlayer player) {
        UUID accountId = player.getAccount().getUuid();
        // 受注・報告の保存は主スレッドから境界を確保してから開始される。
        if (!inventorySaveCoordinator.hasUnresolvedExternalOperation(accountId)) {
            playerJoinEventHandler.reconcileQuestGuideProgress(player);
            return;
        }
        inventorySaveCoordinator.awaitQueuedSaves(accountId).thenRun(() -> {
            if (!isEnabled()) return;
            getServer().getScheduler().runTask(this, () -> {
                if (player.getBukkit().isOnline() && AstPlayerCache.getByAccount(accountId) == player
                    && !inventorySaveCoordinator.hasUnresolvedExternalOperation(accountId)) {
                    playerJoinEventHandler.reconcileQuestGuideProgress(player);
                    guideService.reconcileFifthChapterProgress(player);
                    refreshQuestHud(player);
                }
            });
        });
    }

    /**
     * 準備済みマスタをメインスレッドで公開し、反映失敗の対象を完了結果へまとめます。
     * 個別の反映失敗後も残りを試行し、全試行後にrevisionを進めます。
     *
     * @param completion 公開件数と反映失敗対象を通知するfuture。公開失敗時は例外完了
     * @param generation 開始時の再読込世代
     * @param plan 公開・反映処理を保持した準備済み計画
     */
    private void publishMasterDataReload(
        @org.jetbrains.annotations.NotNull CompletableFuture<MasterDataReloadResult> completion,
        long generation,
        @org.jetbrains.annotations.NotNull MasterDataReloadPlan plan
    ) {
        if (!isCurrentMasterDataReload(completion, generation) || !isEnabled()) {
            completion.completeExceptionally(new IllegalStateException("古いマスターデータ再読込の完了結果です"));
            masterDataReloadInFlight.compareAndSet(completion, null);
            return;
        }

        try {
            skillTreeService.beginMasterDataPublication();
            try {
                var previousTree = skillTreeService.snapshotPublishedMasterData();
                var previousClasses = playerClassService.snapshotLoadedClasses();
                var previousSkills = skillService.registry().definitions().stream().collect(
                        java.util.stream.Collectors.toMap(definition -> definition.getId(), definition -> definition));
                var previousMobs = mobService.snapshotLoadedTemplates();
                var previousSpawners = mobSpawnerService.snapshotPublishedState();
                boolean mobTouched = false;
                boolean spawnerTouched = false;
                try {
                    for (Runnable publication : plan.publications()) publication.run();
                    inventoryService.reconcileUnavailableItemMasterEntries();
                    mobTouched = true;
                    mobService.replaceTemplateSnapshot(plan.mobSnapshot());
                    spawnerTouched = true;
                    if (worldPlacementRepository.isApiMode()) {
                        mobSpawnerService.replaceDefinitionsKeepingPlacements(plan.mobSpawnerSnapshot());
                    } else {
                        mobSpawnerService.replaceMasterDataSnapshot(plan.mobSpawnerSnapshot());
                    }
                    RuntimeFilebaseRepository.getInstance().replaceSnapshot(plan.runtimeFilebaseSnapshot());
                    progressionPresets = plan.progressionPresets();
                } catch (RuntimeException failure) {
                    if (mobTouched) mobService.replaceTemplateSnapshot(previousMobs);
                    if (spawnerTouched) mobSpawnerService.restorePublishedState(previousSpawners);
                    playerClassService.replaceSnapshot(previousClasses);
                    skillService.replaceDefinitions(previousSkills);
                    skillTreeService.replaceMasterDataSnapshot(previousTree);
                    AstPlayerCache.getAll().forEach(statusService::refreshStatus);
                    throw failure;
                }
                skillTreeService.finishMasterDataPublication();
                PhantomArcherCastLifecycle.clearAll();
                if (meleeDualCrestRuntimeService != null) meleeDualCrestRuntimeService.resetAll();
                if (rangedStarweaveRuntimeService != null) rangedStarweaveRuntimeService.clearAll();
                if (wizardSpectralOrreryRuntimeService != null) wizardSpectralOrreryRuntimeService.resetAll();
            } finally {
                skillTreeService.endMasterDataPublication();
            }
            List<ActivationTarget> failedActivations = new ArrayList<>();
            for (MasterDataActivation activation : plan.activations()) {
                try {
                    activation.action().run();
                } catch (RuntimeException activationFailure) {
                    failedActivations.add(activation.target());
                    Logger.log(LogId.W_1550, activationFailure, activation.target().logName());
                }
            }
            skillTreeService.recordCompletedMasterDataReload();
            completion.complete(new MasterDataReloadResult(plan.loadedCount(), failedActivations));
        } catch (RuntimeException publicationFailure) {
            completion.completeExceptionally(publicationFailure);
        } finally {
            masterDataReloadInFlight.compareAndSet(completion, null);
        }
    }

    /**
     * 停止や別の再読込によって失効していない処理かを確認します。
     *
     * @param completion 判定する再読込の完了future
     * @param generation 開始時の再読込世代
     * @return 現在の処理と世代が一致する場合はtrue
     */
    private boolean isCurrentMasterDataReload(
        @org.jetbrains.annotations.NotNull CompletableFuture<MasterDataReloadResult> completion,
        long generation
    ) {
        return masterDataReloadGeneration.get() == generation
            && masterDataReloadInFlight.get() == completion;
    }

    /**
     * マスターデータ再読込の開始結果です。
     *
     * @param started 新しい再読込を開始した場合はtrue。実行中の処理へ合流した場合はfalse
     * @param completion 公開件数と部分反映失敗の対象を返す共通の完了future
     */
    public record MasterDataReloadStart(
        boolean started,
        @org.jetbrains.annotations.NotNull CompletableFuture<MasterDataReloadResult> completion
    ) {
    }

    private record MasterDataReloadPlan(
        int loadedCount,
        @org.jetbrains.annotations.NotNull RuntimeFilebaseSnapshot runtimeFilebaseSnapshot,
        @org.jetbrains.annotations.NotNull List<ProgressionPreset> progressionPresets,
        @org.jetbrains.annotations.NotNull Map<String, MobTemplate> mobSnapshot,
        @org.jetbrains.annotations.NotNull MobSpawnerService.MasterDataSnapshot mobSpawnerSnapshot,
        @org.jetbrains.annotations.NotNull List<Runnable> publications,
        @org.jetbrains.annotations.NotNull List<MasterDataActivation> activations
    ) {
    }

    private record MasterDataActivation(
        @org.jetbrains.annotations.NotNull ActivationTarget target,
        @org.jetbrains.annotations.NotNull Runnable action
    ) {
    }

    public BossChallengeService getBossChallengeService() {
        return bossChallengeService;
    }

    public DungeonService getDungeonService() {
        return dungeonService;
    }

    /** @return ダンジョンとボスで共有する推奨レベル確認サービス */
    public ChallengeLevelConfirmation getChallengeLevelConfirmation() {
        return challengeLevelConfirmation;
    }

    /** @return チャンネルの防衛戦サービス。初期化前はnullです */
    public DefenseService getDefenseService() {
        return defenseService;
    }

    /**
     * ボス・ダンジョンの共通受付 GUI を開くハンドラを取得します。
     * @return 初期化済みの共通 GUI ハンドラ。初期化前は null
     */
    public InstanceTeleportGuiEventHandler getInstanceTeleportGuiEventHandler() {
        return instanceTeleportGuiEventHandler;
    }

    public PartyService getPartyService() {
        return partyService;
    }

    public PartyGui getPartyGui() {
        return partyGui;
    }

    public PartyMemberActionGui getPartyMemberActionGui() {
        return partyMemberActionGui;
    }

    public MailGuiEventHandler getMailGuiEventHandler() {
        return mailGuiEventHandler;
    }

    /**
     * 管理者用アイテム一覧 GUI のイベントハンドラを返します。
     *
     * @return 管理者用アイテム一覧 GUI イベントハンドラ
     */
    public ItemAdminGuiEventHandler getItemAdminGuiEventHandler() {
        return itemAdminGuiEventHandler;
    }

    public AdventureRecordGuiEventHandler getAdventureRecordGuiEventHandler() {
        return adventureRecordGuiEventHandler;
    }

    public AdventureRecordService getAdventureRecordService() {
        return adventureRecordService;
    }

    public ShopService getShopService() {
        return shopService;
    }

    public ShopGuiEventHandler getShopGuiEventHandler() {
        return shopGuiEventHandler;
    }

    public QuestGuiEventHandler getQuestGuiEventHandler() {
        return questGuiEventHandler;
    }

    /**
     * アイテム・送金サービスを取得する。
     *
     * @return アイテム・送金サービス
     */
    public TradeService getTradeService() {
        return tradeService;
    }

    public MarketGuiEventHandler getMarketGuiEventHandler() {
        return marketGuiEventHandler;
    }
}
