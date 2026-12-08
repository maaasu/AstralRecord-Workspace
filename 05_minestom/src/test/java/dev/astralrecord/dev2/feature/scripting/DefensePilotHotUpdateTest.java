package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.PassiveDefenseProgram.Owner;
import dev.astralrecord.dev2.feature.skill.effect.CompiledFireballEffectTest;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class DefensePilotHotUpdateTest {
    private static final String ID = PaladinDefensePilot.KEY.id();
    private static final Owner OWNER = new Owner(UUID.randomUUID(), UUID.randomUUID(), 1);
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test(timeout = 65_000) public void approvedManifestChangesRulesInPlaceAndRejectedUpdatesLeaveLastGood()
            throws Exception {
        Path trusted = temporary.newFolder().toPath();
        Path current = Files.createDirectory(trusted.resolve("current"));
        Files.createDirectory(current.resolve("bundles"));
        var initial = artifact(current, ID, "0.2");
        switchManifest(trusted, initial, true);
        var errors = new LinkedBlockingQueue<Exception>();
        try (var deployment = new DefensePilotDeployment(new ScriptEngineBootstrap.TestDeployment(trusted,
                    initial.digest(), Optional.empty()));
             var reads = Executors.newSingleThreadExecutor()) {
            var masters = deployment.createMasterData(source());
            var master = masters.refresh();
            var programs = deployment.programs(masters);
            var initialRule = programs.current();
            assertEquals(20, points(initialRule), 0d);
            assertSame(master, initialRule.masters());
            deployment.watch(masters, errors::add);

            var captured = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var inFlight = reads.submit(() -> {
                var pinned = programs.current();
                captured.countDown();
                if (!release.await(12, TimeUnit.SECONDS)) throw new AssertionError("Test did not release in-flight read");
                return points(pinned);
            });
            try {
                assertTrue(captured.await(5, TimeUnit.SECONDS));
                var valid = artifact(current, ID, "0.45");
                switchManifest(trusted, valid, true);
                var accepted = awaitChange(programs, initialRule);
                assertEquals(45, points(accepted), 0d);
                assertSame(master, accepted.masters());
                release.countDown();
                assertEquals(20, inFlight.get(5, TimeUnit.SECONDS), 0d);
                assertEquals(20, points(initialRule), 0d);

                var unauthorized = artifact(current, ID, "0.8");
                switchManifest(trusted, unauthorized, false);
                rejected(errors, "Unapproved defense script update");
                assertSame(accepted, programs.current());

                var wrong = artifact(current, "wrong_skill", "0.65");
                switchManifest(trusted, wrong, true);
                rejected(errors, "Required script capability is missing");
                assertSame(accepted, programs.current());

                var corrupt = artifact(current, ID, "0.9");
                Files.writeString(corrupt.body(), "broken artifact digest");
                switchManifest(trusted, corrupt, true);
                rejected(errors, "invalid script bytes");
                assertSame(accepted, programs.current());
                assertEquals(45, points(programs.current()), 0d);

                // A rejection must not stop the same live watcher or force another bootstrap.
                switchManifest(trusted, artifact(current, ID, "0.6"), true);
                var recovered = awaitChange(programs, accepted);
                assertSame(master, recovered.masters());
                assertEquals(60, points(recovered), 0d);
                assertEquals(45, points(accepted), 0d);
                assertEquals(20, points(initialRule), 0d);
                assertTrue(errors.isEmpty());
            } finally {
                release.countDown();
            }
        }
    }

    @Test(timeout = 30_000) public void bundledActiveProgramKeepsApprovedSourceAndExactMasterAcrossRefresh()
            throws Exception {
        var revision = new java.util.concurrent.atomic.AtomicReference<>(UUID.randomUUID().toString());
        try (var deployment = DefensePilotDeployment.gameplay(Optional.empty())) {
            var masters = deployment.createMasterData(gameplaySource(revision));
            var active = deployment.activePrograms();
            var id = WizardSelfHealPilot.KEY.id();
            assertEquals(ActivePrograms.Route.UNAVAILABLE, active.resolve(null, id).route());
            var original = masters.refresh();
            var first = active.resolve(original, id).requireProgram();
            assertSame(original, deployment.shieldActivation(original).masters());
            assertSame(original, first.master());
            var firstCapture = deployment.castRules(original);
            var aura = active.resolveCaptured(original, MageHealAuraPilot.KEY.id(), firstCapture.active()).requireProgram();
            assertSame(original, aura.master());
            assertEquals(first.generation(), aura.generation());
            assertEquals("42900f2d2200c00a007e755776808673961eff6437d0e2f6cdc69c618e044a06", aura.sourceDigest());
            var dart = active.resolveCaptured(original, WizardPrismaticDartPilot.KEY.id(), firstCapture.active()).requireProgram();
            assertSame(original, dart.master());
            assertEquals(first.generation(), dart.generation());
            assertEquals("89d335b53e96e0af77a1091e1ce707b953819d966f596c3e840867985aef68bb", dart.sourceDigest());
            assertSame(first, active.resolveCaptured(original, id, firstCapture.active()).requireProgram());
            assertSame(original, firstCapture.arcaneFlow().master());
            assertTrue(firstCapture.guardConvert().matches(original, first.generation()));
            assertEquals(50, firstCapture.guardConvert().program().maximum(5, 0).maximum(), 0);
            assertTrue(firstCapture.spellStep().matches(original, first.generation()));
            assertTrue(firstCapture.meditation().matches(original, first.generation()));
            assertTrue(firstCapture.divineChaser().matches(original, first.generation()));
            assertTrue(firstCapture.spectralAttunement().matches(original, first.generation()));
            assertTrue(firstCapture.prismCondition().matches(original, first.generation()));
            assertTrue(firstCapture.conditionStrikes().matches(original, first.generation()));
            assertTrue(firstCapture.airShift().matches(original, first.generation()));
            assertTrue(firstCapture.bastionStrike().matches(original, first.generation()));
            assertTrue(firstCapture.wraithStep().matches(original, first.generation()));
            assertTrue(firstCapture.dualCrest().matches(original, first.generation()));
            assertTrue(firstCapture.starweaveFollowup().matches(original, first.generation()));
            var mastery = firstCapture.inheritanceMastery();
            assertTrue(mastery.matches(original, first.generation()));
            assertEquals(.5d, mastery.plan().normalBowDamageMultiplier(), 0d);
            assertEquals(.5d, mastery.plan().inheritedSkillDamageMultiplier(), 0d);
            assertEquals(12, mastery.plan().rules().size());
            assertEquals("hunter_arrow_rain", mastery.plan().rules().getFirst().sourceSkillId());
            assertTrue(mastery.plan().rules().getFirst().consumeSourceSkillResources());
            var phantom = mastery.plan().rules().get(7);
            assertEquals("sharpshooter_phantom_shot", phantom.sourceSkillId());
            assertFalse(phantom.consumeSourceSkillResources());
            assertEquals(2, phantom.extraCount());
            assertEquals(5, phantom.extraIntervalTicks());
            assertEquals(ActivePrograms.Route.SCRIPTED, active.resolve(original, PhantomShotProgram.ID).route());
            assertEquals(ActivePrograms.Route.SCRIPTED, active.resolve(original, ElementalArrowProgram.FIRE_ID).route());
            assertEquals(ActivePrograms.Route.SCRIPTED, active.resolve(original, ElementalArrowProgram.ICE_ID).route());
            assertEquals(ActivePrograms.Route.SCRIPTED, active.resolve(original, GroundTrapProgram.ID).route());
            assertEquals(ActivePrograms.Route.SCRIPTED, active.resolve(original, SplitElementImpactProgram.ID).route());
            assertEquals(ActivePrograms.Route.SCRIPTED, active.resolve(original, SpreadExplosionProgram.ID).route());
            assertTrue(firstCapture.shieldRecharge().matches(original, first.generation()));
            assertEquals(new ShieldRechargeProgram.Plan(30, 160, 2), firstCapture.shieldRecharge().program()
                    .resolve(original.skill(ShieldRechargeProgram.ID).getAsJsonObject("params")));
            assertThrows(IllegalArgumentException.class, () -> new DefensePilotDeployment.CastRules(firstCapture.active(),
                    firstCapture.arcaneFlow(), firstCapture.guardConvert(), firstCapture.spellStep(),
                    new MeditationProgram.Published(original, "unrelated", firstCapture.meditation().program()),
                    firstCapture.divineChaser()));
            assertThrows(IllegalArgumentException.class, () -> new DefensePilotDeployment.CastRules(
                    firstCapture.active(), firstCapture.arcaneFlow(), firstCapture.guardConvert(),
                    new HunterSpellStepPublication(original, "unrelated", firstCapture.spellStep().program())));
            assertThrows(IllegalArgumentException.class, () -> new DefensePilotDeployment.CastRules(
                    firstCapture.active(), firstCapture.arcaneFlow(),
                    new GuardConvertProgram.Published(original, "unrelated", firstCapture.guardConvert().program())));
            assertEquals(first.generation(), firstCapture.arcaneFlow().generation());
            assertEquals("8eb8a45138302b9ca5fcf52e766a9ca8aeb7406e9ecf3fb8fc1c464196346cdc", first.sourceDigest());
            assertNotEquals(first.generation(), first.sourceDigest());
            assertEquals(ActivePrograms.Route.LEGACY, active.resolve(original, "archmage_aegis_circle").route());
            for (var pair : Map.of(MageFireballPilot.KEY.id(), "46a819544668d60752926cbfdeb286236b8d9ff0edd452ca8a8c3b50916ad25b",
                    WizardManaSiphonPilot.KEY.id(), "5fc8faf0ef21ca7c7d89ea10ed3d1d3d7f6077404f770ed5d38c7edfb5eec831").entrySet()) {
                var projectile = active.resolveCaptured(original, pair.getKey(), firstCapture.active()).requireProgram();
                assertSame(original, projectile.master());
                assertEquals(first.generation(), projectile.generation());
                assertEquals(pair.getValue(), projectile.sourceDigest());
            }

            for (var pair : Map.of(
                    MageFrostBallPilot.KEY.id(), "85f67b33ef986f60dd3d9ddd0f6c40c181d424cd47872fcd25d99f9bfc4318da",
                    PaladinHolySmashPilot.KEY.id(), "e19bbb3bddb554fd1dc11429c90b7e119400911473cf24c12ed392d29e6daa28",
                    WizardArcaneLancePilot.KEY.id(), "65427a0690cb6fa71488b7e57d399ba5bae402026950fce7afc49dc7db28ddf9").entrySet()) {
                var attack = active.resolveCaptured(original, pair.getKey(), firstCapture.active()).requireProgram();
                assertSame(original, attack.master());
                assertEquals(first.generation(), attack.generation());
                assertEquals(pair.getValue(), attack.sourceDigest());
            }

            for (var pair : Map.of(
                    HunterBuildUpPilot.KEY.id(), "9467fc4de22e7f6d6de892a6beadd02723333becaced9e1af494d336716dff04",
                    WizardArcaneOverloadPilot.KEY.id(), "60d5a2895d1a718fd5843ac479d2fdd2952feebee7c1a8dee02a2c071bd59366",
                    WizardManaVeilPilot.KEY.id(), "f557aed688c0fe5dd6fd5be86bd3a1fa71d4f9fb4bfff1d40b963c60674587dc",
                    HunterCrashArrowPilot.KEY.id(), "f23a364a3aaeb992947a0482e1073befce34d36a875187d4576fd3a58b6eea19",
                    AdventurerManaBurstPilot.KEY.id(), "d74b7c9a9290ed3a29aeca2e58931c75c620fde732da8dca4a6d66025157eaa5",
                    SwordsmanFlameRushPilot.KEY.id(), "7e0cf2e0515498972e6cdbd2eaa17f6b6f075fb96288fae69943042fa1a542ac",
                    WizardRimeNovaPilot.KEY.id(), "5c5050459bdb247651bc0b1c9eac60405d64ef57fb1a86565fddda82ce8694ea",
                    PiercingLineProgram.ID, "11f264acdaf319b550c8f9f8815efccbbbd0591790a8a14ab282c38d7f40e49c",
                    WizardStormChainPilot.KEY.id(), "22c00f2ac47ab03338c928849e42432f7de81f178815387167a232b6c9e82d67",
                    SwordsmanChallengingRoarPilot.KEY.id(), "6f497a2ceeb6cc3e352ecb2e73dc60d20bc8f39692bc02c95d87f5a694864443").entrySet()) {
                var effect = active.resolveCaptured(original, pair.getKey(), firstCapture.active()).requireProgram();
                assertSame(original, effect.master());
                assertEquals(first.generation(), effect.generation());
                assertEquals(pair.getValue(), effect.sourceDigest());
            }

            for (var pair : Map.ofEntries(
                    Map.entry(AdventurerQuickShotPilot.KEY.id(), "cfd14ce7f240b064ecfdc53bce0eab83bb1ad64b64528e895c5cca0c4f4e0fe9"),
                    Map.entry(AdventurerSmashPilot.KEY.id(), "0211eff313b0d8def771e331d54839c475b1521407247adee0db602d7771ecba"),
                    Map.entry(AdventurerAstralEdgePilot.KEY.id(), "7d3678a31194fd54892dd4d0fca83b0e6e4d69c4104ef4523fa703af1d296d11"),
                    Map.entry(AdventurerBlastArrowPilot.KEY.id(), "1e4f14f00577c5e805ac3b18ad82c89e2d1602553eab11850c793d4cb215b3f0"),
                    Map.entry(HunterArrowRainPilot.KEY.id(), "c594417ec86f3bea495941c489a62cd7e51c86615a43217a39fc5908857df05e"),
                    Map.entry(PaladinHolySmitePilot.KEY.id(), "f59634c2dd5b93f7dd4f15d503d1e1d4339f9d7cba4e2c118052bf0fce55e407"),
                    Map.entry(HealArrowPilot.ALPHA_KEY.id(), "7ccf5d1e9c097c7bd7421fb842521fcafb100ed7c3187ba7326e67a025aaec65"),
                    Map.entry(HealArrowPilot.NORMAL_KEY.id(), "58d342bbe4abf39927ca9ab28012871c45287ba3b9119fa299d401a101d246ab"),
                    Map.entry(SwordmasterSereneMendPilot.KEY.id(), "c1b074786835146fcbb235ce0204ec69b9d633052f540d8d7cdf0c9ac88f7740"),
                    Map.entry(SwordmasterThunderLinePilot.KEY.id(), "e7c1c57e68d1b4b2f9e2d4af4d862528e0c6026925f57b465ac79e4c1e416ce3"),
                    Map.entry(SwordmasterCrimsonDrivePilot.KEY.id(), "e1263ab193e269affe8c434eff65c26a81a4c89d1337915bb6f4b5581ab09ddf"),
                    Map.entry(SwordmasterFrostBloomPilot.KEY.id(), "8c765c7de7c77af55ff905ad04adb3c2261134990941e7cdb999a66b84858fd3"),
                    Map.entry(SwordmasterFlameLotusPilot.KEY.id(), "1a756d09438fcbd9e2fcf94b98cb70b05f7950c6c3473db5d483ee657da78abf"),
                    Map.entry(SwordmasterTrinityEdgePilot.KEY.id(), "372fea7358107a5cec6b76a1d01dc623ca550e999d639906cb21d4b0b438df82"),
                    Map.entry(SwordmasterOverdrivePilot.KEY.id(), "1bda93083acdd91557d3b6b12ea322ccd1bbcd3801511562022b144d3b15d1f3"),
                    Map.entry(RipostePilot.REVENGE_KEY.id(), "d76e27e529a174139250f541c3cc5ca4d9853651d208734e178acda75446f468"),
                    Map.entry(RipostePilot.NORMAL_KEY.id(), "88b21a186eadb58d99091f8e9067c0428cfea707d955049721605daee1cc8116"),
                    Map.entry(SwordsmanExeptStampPilot.KEY.id(), "bcf81f673e9614494a6114ad7cc12c36dd6c182b5b057fd42b008b6ca5290b4f"),
                    Map.entry(SwordsmanShieldDrainPilot.KEY.id(), "4176fecbf7d41dcf86fc83d8ed4f0f46f35623257bb367ab04bbf1bccaf89641"),
                    Map.entry(SwordmasterGaleReaperPilot.KEY.id(), "509966998ab25450941f27483e1ff768020f80f58caf3be1c8f01d04e32a20b0"),
                    Map.entry(SwordmasterHeartseekerPilot.KEY.id(), "1c38383aa9fd5634c302f32d5e5bc4a0a8ced35389db705d5211e8bd02a27dd3"),
                    Map.entry(SwordmasterCrescentDuetPilot.KEY.id(), "a1308d14f3a04d07de3d4e39e8b369772ec54105e459d5906410371f77165b4f"),
                    Map.entry(SwordmasterMirageRetreatPilot.KEY.id(), "6ae81c28767112e4309e79eabb09652bab9c5b13d0dd0db9379df8ef2e8fe0d0"),
                    Map.entry(SwordmasterBladeTempestPilot.KEY.id(), "0e0f716eca867a9898e470c85beb49e98c9c53921655382d0029ce0bc50f90f7"),
                    Map.entry(SwordmasterStarCleavePilot.KEY.id(), "d98ca619cf496820e441e5aa3b22809051279e1dcc66f4afb1710f11e746e5cd"),
                    Map.entry(SwordmasterVortexEdgePilot.KEY.id(), "37838aadf27c9920f4b69dd99ade206962a4c6ef866bfac612a98c873521d0bb"),
                    Map.entry(MageFrostBlizzardPilot.KEY.id(), "fb97a1721f5991b227c0c8753bcbdb46b0b0ede6e388d9a395a361b52f55d765"),
                    Map.entry(PaladinShieldImpactPilot.KEY.id(), "a702a2b952fb3f021c2ec61b767dd62529ed3f29c4ac545bd25b9e8f5ca087fb"),
                    Map.entry(SharpshooterRicochetArrowPilot.KEY.id(), "eb989e5b57d740d13ff4cd8c1942da169750d1758ec0958ae29e6717b19a65ac")).entrySet()) {
                var effect = active.resolveCaptured(original, pair.getKey(), firstCapture.active()).requireProgram();
                assertSame(original, effect.master());
                assertEquals(first.generation(), effect.generation());
                assertEquals(pair.getValue(), effect.sourceDigest());
            }

            revision.set(UUID.randomUUID().toString());
            var refreshed = masters.refresh();
            var second = active.resolve(refreshed, id).requireProgram();
            assertNotSame(first, second);
            assertSame(refreshed, deployment.shieldActivation(refreshed).masters());
            assertNotSame(deployment.shieldActivation(original), deployment.shieldActivation(refreshed));
            assertSame(deployment.shieldActivation(original).program(), deployment.shieldActivation(refreshed).program());
            assertSame(refreshed, second.master());
            var refreshedCapture = deployment.castRules(refreshed);
            assertSame(second, active.resolveCaptured(refreshed, id, refreshedCapture.active()).requireProgram());
            assertSame(refreshed, refreshedCapture.arcaneFlow().master());
            assertSame(firstCapture.arcaneFlow().program(), refreshedCapture.arcaneFlow().program());
            assertTrue(refreshedCapture.guardConvert().matches(refreshed, second.generation()));
            assertFalse(refreshedCapture.guardConvert().matches(original, first.generation()));
            assertSame(firstCapture.guardConvert().program(), refreshedCapture.guardConvert().program());
            var refreshedMastery = refreshedCapture.inheritanceMastery();
            assertTrue(refreshedMastery.matches(refreshed, second.generation()));
            assertFalse(refreshedMastery.matches(original, first.generation()));
            assertEquals(mastery.plan(), refreshedMastery.plan());
            assertSame(firstCapture, deployment.castRules(original));
            assertEquals(first.sourceDigest(), second.sourceDigest());
            assertSame(first, active.resolve(original, id).requireProgram());
        }
    }

    @Test(timeout = 35_000) public void legacyTwentySevenEntryExternalCurrentAndLastGoodAreNotAcceptedForGameplay()
            throws Exception {
        Path trusted = temporary.newFolder().toPath();
        String seed = "/dev/astralrecord/dev2/feature/scripting/seed/";
        String newManifest;
        try (var input = getClass().getResourceAsStream(seed + "current.json")) {
            newManifest = new String(java.util.Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8);
        }
        var root = JsonParser.parseString(newManifest).getAsJsonObject();
        assertEquals(77, root.getAsJsonArray("entries").size());
        var legacy = new com.google.gson.JsonArray();
        for (var row : root.getAsJsonArray("entries")) {
            if (Set.of(InheritanceMasteryProgram.ID, PhantomShotProgram.ID, ElementalArrowProgram.FIRE_ID, ElementalArrowProgram.ICE_ID, GroundTrapProgram.ID, SplitElementImpactProgram.ID, SpreadExplosionProgram.ID, PhantomMarkArrowProgram.SHADOW, PhantomMarkArrowProgram.SOUL)
                    .contains(row.getAsJsonObject().get("id").getAsString())) continue;
            if (!Set.of(AdventurerAstralEdgePilot.KEY.id(), AdventurerBlastArrowPilot.KEY.id(), HunterArrowRainPilot.KEY.id(), PaladinHolySmitePilot.KEY.id(), HealArrowPilot.ALPHA_KEY.id(), HealArrowPilot.NORMAL_KEY.id(), SwordmasterSereneMendPilot.KEY.id(), SwordmasterThunderLinePilot.KEY.id(), SwordmasterCrimsonDrivePilot.KEY.id(), SwordmasterFrostBloomPilot.KEY.id(), SwordmasterFlameLotusPilot.KEY.id(), SwordmasterTrinityEdgePilot.KEY.id(), SwordmasterOverdrivePilot.KEY.id(), RipostePilot.REVENGE_KEY.id(), RipostePilot.NORMAL_KEY.id(), SwordsmanExeptStampPilot.KEY.id(), SwordsmanShieldDrainPilot.KEY.id(), SwordmasterGaleReaperPilot.KEY.id(), SwordmasterHeartseekerPilot.KEY.id(), SwordmasterCrescentDuetPilot.KEY.id(), SwordmasterMirageRetreatPilot.KEY.id(), SwordmasterBladeTempestPilot.KEY.id(), SwordmasterStarCleavePilot.KEY.id(), SwordmasterVortexEdgePilot.KEY.id(), MageFrostBlizzardPilot.KEY.id(), PaladinShieldImpactPilot.KEY.id(), SharpshooterRicochetArrowPilot.KEY.id(), AdventurerMeditationPilot.KEY.id(), PaladinDivineChaserPilot.KEY.id(), PhantomArcherSpectralAttunementPilot.KEY.id(), WizardPrismConditionPilot.KEY.id(), ConditionStrikePilot.BURN_METEOR.id(), ConditionStrikePilot.LIGHTNING.id(), ArcherAirShiftPilot.KEY.id(), BastionStrikePilot.KEY.id(), PhantomArcherWraithStepPilot.KEY.id(), WizardSpectralOrreryPilot.KEY.id(), AdministratorShieldRechargePilot.KEY.id(), PhantomArcherCurseWeavingPilot.KEY.id(), MeleeDualCrestPilot.KEY.id(), StarweaveFollowupPilot.KEY.id())
                    .contains(row.getAsJsonObject().get("id").getAsString())) legacy.add(row);
        }
        root.add("entries", legacy);
        String oldManifest = root + "\n";
        var oldDigest = ScriptBundle.sha256(oldManifest.getBytes(StandardCharsets.UTF_8));
        assertEquals("cafb58deee67449b30d6587cca08419e862b70356f0cffbb956161424ded5d0a", oldDigest);
        var newDigest = ScriptBundle.sha256(newManifest.getBytes(StandardCharsets.UTF_8));
        var current = Files.createDirectory(trusted.resolve("current"));
        var lastGood = Files.createDirectory(trusted.resolve("last-known-good"));
        for (var slot : List.of(current, lastGood)) {
            Files.createDirectory(slot.resolve("bundles"));
            for (var entry : ScriptBundle.readBundled().entries()) {
                var file = "bundles/" + entry.sha256() + ".js";
                try (var input = getClass().getResourceAsStream(seed + file)) {
                    Files.copy(java.util.Objects.requireNonNull(input), slot.resolve(file));
                }
            }
        }
        writeAtomically(current, "current.json", newManifest);
        writeAtomically(lastGood, "current.json", oldManifest);
        var revision = new java.util.concurrent.atomic.AtomicReference<>(UUID.randomUUID().toString());
        var rejected = new LinkedBlockingQueue<Exception>();
        try (var deployed = DefensePilotDeployment.gameplay(Optional.of(
                new ScriptEngineBootstrap.TestDeployment(trusted, newDigest, Optional.of(oldDigest))))) {
            var masters = deployed.createMasterData(gameplaySource(revision));
            var original = masters.refresh();
            var before = deployed.castRules(original);
            deployed.watch(masters, rejected::add);
            writeAtomically(trusted, "approved-current.sha256", oldDigest + "\n");
            writeAtomically(current, "current.json", oldManifest);
            rejected(rejected, "Script capability manifest does not match exactly");
            assertSame(before, deployed.castRules(original));
            for (var id : Set.of(HunterBuildUpPilot.KEY.id(), WizardArcaneOverloadPilot.KEY.id(), WizardManaVeilPilot.KEY.id(), HunterCrashArrowPilot.KEY.id(), AdventurerManaBurstPilot.KEY.id(), SwordsmanFlameRushPilot.KEY.id(), WizardRimeNovaPilot.KEY.id(), PiercingLineProgram.ID, AdventurerLightningBoltPilot.KEY.id(), HunterFadeShotPilot.KEY.id(), WizardStormChainPilot.KEY.id(), SwordsmanChallengingRoarPilot.KEY.id(), AdventurerQuickShotPilot.KEY.id(), AdventurerSmashPilot.KEY.id(), AdventurerAstralEdgePilot.KEY.id(), AdventurerBlastArrowPilot.KEY.id(), HunterArrowRainPilot.KEY.id(), PaladinHolySmitePilot.KEY.id(), HealArrowPilot.ALPHA_KEY.id(), HealArrowPilot.NORMAL_KEY.id(), SwordmasterSereneMendPilot.KEY.id(), SwordmasterThunderLinePilot.KEY.id(), SwordmasterCrimsonDrivePilot.KEY.id(), SwordmasterFrostBloomPilot.KEY.id(), SwordmasterFlameLotusPilot.KEY.id(), SwordmasterTrinityEdgePilot.KEY.id(), SwordmasterOverdrivePilot.KEY.id(), RipostePilot.REVENGE_KEY.id(), RipostePilot.NORMAL_KEY.id(), SwordsmanExeptStampPilot.KEY.id(), SwordsmanShieldDrainPilot.KEY.id(), SwordmasterGaleReaperPilot.KEY.id(), SwordmasterHeartseekerPilot.KEY.id(), SwordmasterCrescentDuetPilot.KEY.id(), SwordmasterMirageRetreatPilot.KEY.id(), SwordmasterBladeTempestPilot.KEY.id(), SwordmasterStarCleavePilot.KEY.id(), SwordmasterVortexEdgePilot.KEY.id(), MageFrostBlizzardPilot.KEY.id(), PaladinShieldImpactPilot.KEY.id(), SharpshooterRicochetArrowPilot.KEY.id()))
                assertEquals(ActivePrograms.Route.SCRIPTED, deployed.activePrograms().resolve(original, id).route());
        }
        try (var old = DefensePilotDeployment.gameplay(Optional.of(
                new ScriptEngineBootstrap.TestDeployment(trusted, oldDigest, Optional.of(oldDigest))))) {
            var cold = old.createMasterData(gameplaySource(revision));
            IOException failure = assertThrows(IOException.class, cold::refresh);
            assertTrue(failure.getCause().getMessage().contains("cannot boot either authorized package"));
        }
    }

    @Test(timeout = 45_000) public void spellStepMissingManifestKeepsCompleteEntryLiveAndFallsBackOnlyToApprovedCompleteLkg()
            throws Exception {
        var trusted = temporary.newFolder().toPath();
        var current = Files.createDirectory(trusted.resolve("current"));
        var lkg = Files.createDirectory(trusted.resolve("last-known-good"));
        var seed = ScriptBundle.readBundled();
        String approved;
        try (var stream = getClass().getResourceAsStream("/dev/astralrecord/dev2/feature/scripting/seed/current.json")) {
            approved = new String(java.util.Objects.requireNonNull(stream).readAllBytes(), StandardCharsets.UTF_8);
        }
        var noSpell = JsonParser.parseString(approved).getAsJsonObject();
        noSpell.getAsJsonArray("entries").asList().removeIf(row ->
                HunterSpellStepPilot.KEY.id().equals(row.getAsJsonObject().get("id").getAsString()));
        String legacy = noSpell + "\n";
        String legacyDigest = ScriptBundle.sha256(legacy.getBytes(StandardCharsets.UTF_8));
        assertNotEquals(seed.fingerprint(), legacyDigest);
        assertEquals(seed.entries().size() - 1, noSpell.getAsJsonArray("entries").size());
        for (var slot : List.of(current, lkg)) {
            var bundles = Files.createDirectory(slot.resolve("bundles"));
            for (var entry : seed.entries()) Files.writeString(bundles.resolve(entry.sha256() + ".js"), entry.source());
        }
        writeAtomically(current, "current.json", approved);
        writeAtomically(lkg, "current.json", approved);
        var revision = new java.util.concurrent.atomic.AtomicReference<>(UUID.randomUUID().toString());
        var errors = new LinkedBlockingQueue<Exception>();
        try (var live = DefensePilotDeployment.gameplay(Optional.of(
                new ScriptEngineBootstrap.TestDeployment(trusted, seed.fingerprint(), Optional.of(seed.fingerprint()))))) {
            var masters = live.createMasterData(gameplaySource(revision));
            var master = masters.refresh();
            var initial = live.castRules(master);
            assertTrue(initial.spellStep().matches(master, initial.active().generation()));
            assertNotEquals(seed.fingerprint(), initial.active().generation());
            live.watch(masters, errors::add);
            writeAtomically(trusted, "approved-current.sha256", legacyDigest + "\n");
            writeAtomically(current, "current.json", legacy);
            rejected(errors, "Script capability manifest does not match exactly");
            assertSame(initial, live.castRules(master));
        }
        try (var fallback = DefensePilotDeployment.gameplay(Optional.of(
                new ScriptEngineBootstrap.TestDeployment(trusted, legacyDigest, Optional.of(seed.fingerprint()))))) {
            var master = fallback.createMasterData(gameplaySource(revision)).refresh();
            var restored = fallback.castRules(master);
            assertTrue(restored.spellStep().matches(master, restored.active().generation()));
            assertTrue(restored.shieldRecharge().matches(master, restored.active().generation()));
            assertNotEquals(seed.fingerprint(), restored.active().generation());
        }
        writeAtomically(lkg, "current.json", legacy);
        try (var missing = DefensePilotDeployment.gameplay(Optional.of(
                new ScriptEngineBootstrap.TestDeployment(trusted, legacyDigest, Optional.of(legacyDigest))))) {
            var failure = assertThrows(IOException.class, () -> missing.createMasterData(gameplaySource(revision)).refresh());
            assertTrue(failure.getCause().getMessage().contains("cannot boot either authorized package"));
        }
    }

    @Test(timeout = 35_000) public void approvedLiveSwapDoesNotChangeAQueuedProjectileAndNewCastsUseNewPlans() throws Exception {
        var trusted = temporary.newFolder().toPath();
        var current = Files.createDirectory(trusted.resolve("current"));
        var bundles = Files.createDirectory(current.resolve("bundles"));
        var seed = ScriptBundle.readBundled();
        var next = new com.google.gson.JsonArray();
        for (var entry : seed.entries()) {
            Files.writeString(bundles.resolve(entry.sha256() + ".js"), entry.source());
            var row = new com.google.gson.JsonObject();
            row.addProperty("kind", "skill");
            row.addProperty("id", entry.id());
            String source = entry.source();
            String changed = switch (entry.id()) {
                case "mage_fireball" -> source.replace("key: \"damageRatio\", fallback: 1.32", "key: \"damageRatio\", fallback: 2");
                case "wizard_mana_siphon" -> source.replace("key: \"damageRatio\", fallback: 1.2", "key: \"damageRatio\", fallback: 3");
                default -> source;
            };
            String sha = ScriptBundle.sha256(changed.getBytes(StandardCharsets.UTF_8));
            if (!changed.equals(source)) Files.writeString(bundles.resolve(sha + ".js"), changed);
            row.addProperty("file", "bundles/" + sha + ".js");
            row.addProperty("sha256", sha);
            next.add(row);
        }
        String original;
        try (var input = getClass().getResourceAsStream("/dev/astralrecord/dev2/feature/scripting/seed/current.json")) {
            original = new String(java.util.Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8);
        }
        var root = JsonParser.parseString(original).getAsJsonObject();
        root.add("entries", next);
        String nextManifest = root + "\n";
        String nextDigest = ScriptBundle.sha256(nextManifest.getBytes(StandardCharsets.UTF_8));
        writeAtomically(current, "current.json", original);
        var failures = new LinkedBlockingQueue<Exception>();
        try (var live = DefensePilotDeployment.gameplay(Optional.of(
                new ScriptEngineBootstrap.TestDeployment(trusted, seed.fingerprint(), Optional.empty())))) {
            var loaded = live.createMasterData(gameplaySource(new java.util.concurrent.atomic.AtomicReference<>(UUID.randomUUID().toString())));
            var masters = loaded.refresh();
            var active = live.activePrograms();
            var old = live.castRules(masters);
            var oldFire = active.resolveCaptured(masters, MageFireballPilot.KEY.id(), old.active()).requireProgram();
            var oldMana = active.resolveCaptured(masters, WizardManaSiphonPilot.KEY.id(), old.active()).requireProgram();
            live.watch(loaded, failures::add);
            float queuedFire = CompiledFireballEffectTest.runCapturedAcrossUpdate(oldFire, () -> {
                writeAtomically(trusted, "approved-current.sha256", nextDigest + "\n");
                writeAtomically(current, "current.json", nextManifest);
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (!nextDigest.equals(live.castRules(masters).active().generation()) && System.nanoTime() < until)
                    Thread.sleep(10);
                assertEquals(nextDigest, live.castRules(masters).active().generation());
            }, false);
            assertEquals(84.16f, queuedFire, 0.0001f);
            var reloaded = live.castRules(masters);
            assertSame(masters, reloaded.active().master());
            var newFire = active.resolveCaptured(masters, MageFireballPilot.KEY.id(), reloaded.active()).requireProgram();
            var newMana = active.resolveCaptured(masters, WizardManaSiphonPilot.KEY.id(), reloaded.active()).requireProgram();
            assertNotEquals(oldFire.sourceDigest(), newFire.sourceDigest());
            assertNotEquals(oldMana.sourceDigest(), newMana.sourceDigest());
            assertEquals(76f, CompiledFireballEffectTest.runCapturedAcrossUpdate(newFire, () -> {}, false), 0.0001f);
            assertEquals(85.6f, CompiledFireballEffectTest.runCapturedAcrossUpdate(oldMana, () -> {}, true), 0.0001f);
            assertEquals(64f, CompiledFireballEffectTest.runCapturedAcrossUpdate(newMana, () -> {}, true), 0.0001f);
            assertTrue(failures.isEmpty());
        }
    }

    @Test(timeout = 30_000) public void coldBootRegistersTwoExternalIdsAndSettlesRealCastsWithoutJavaIdEntries()
            throws Exception {
        var trusted = temporary.newFolder().toPath();
        String a = "fixture_runtime_heal_a", b = "fixture_runtime_heal_b";
        var receipts = DynamicSkillBindingsTest.external(trusted, Map.of(
                a, DynamicSkillBindingsTest.script(a, "warmthPercent"),
                b, DynamicSkillBindingsTest.script(b, "reliefPercent")));
        String digest = Files.readString(trusted.resolve("approved-current.sha256")).trim();
        var source = gameplaySource(new java.util.concurrent.atomic.AtomicReference<>(UUID.randomUUID().toString()));
        MasterData.Source additional = path -> {
            var response = source.get(path);
            if (!path.startsWith("Skill/details?")) return response;
            var page = response.getAsJsonObject();
            var items = page.getAsJsonArray("items");
            for (var row : List.of(DynamicSkillBindingsTest.row(a, a, "warmthPercent", "20"),
                    DynamicSkillBindingsTest.row(b, b, "reliefPercent", "45"))) {
                row.addProperty("schemaVersion", 1);
                row.addProperty("resourceType", "MANA");
                row.addProperty("resourceCost", 7);
                row.addProperty("cooldownTicks", 25);
                row.add("passive", com.google.gson.JsonNull.INSTANCE);
                var entry = new com.google.gson.JsonObject();
                entry.add("master", row);
                items.add(entry);
            }
            page.addProperty("total", items.size());
            return page;
        };
        try (var deployment = DefensePilotDeployment.gameplay(Optional.of(
                new ScriptEngineBootstrap.TestDeployment(trusted, digest, Optional.empty())))) {
            var master = deployment.createMasterData(additional).refresh();
            var active = deployment.activePrograms();
            for (var entry : Map.of(a, 9f, b, 14f).entrySet()) {
                var id = entry.getKey();
                var program = active.resolve(master, id).requireProgram();
                assertEquals(receipts.get(id), program.sourceDigest());
                assertSame(master, program.master());
                var definition = new dev.astralrecord.dev2.feature.skill.SkillDefinition(master.skill(id));
                var result = dev.astralrecord.dev2.feature.skill.effect.CompiledSelfHealEffectTest
                        .runPublishedSharedHeal(program, definition);
                assertEquals(entry.getValue(), result.health(), .0001f);
                assertEquals(93, result.mana(), .0001);
                assertEquals(25, result.cooldown());
            }
            assertEquals(ActivePrograms.Route.LEGACY, active.resolve(master, "unmanaged_legacy").route());
        }
        try (var unapproved = DefensePilotDeployment.gameplay(Optional.of(
                new ScriptEngineBootstrap.TestDeployment(trusted, ScriptBundle.readBundled().fingerprint(),
                        Optional.empty())))) {
            assertThrows(IOException.class, () -> unapproved.createMasterData(additional).refresh());
        }
    }

    @Test(timeout = 35_000) public void approvesArbitraryCircleIdOnlyForMatchingRestAndGuest() throws Exception {
        var root = temporary.newFolder().toPath();
        String id = "fixture_recovery_circle_without_java_id";
        String guest = """
                ({id: "%s", declareAllyRecoveryCircle() {
                  return {capability: "shared-ally-recovery-circle-v1", pool: "SHIELD", art: "ENCHANTED_HIT"};
                }})
                """.formatted(id);
        var digests = DynamicSkillBindingsTest.external(root, Map.of(id, guest));
        String digest = Files.readString(root.resolve("approved-current.sha256")).trim();
        for (String pool : List.of("SHIELD", "HP", "NONE")) {
            var fixture = gameplaySource(new java.util.concurrent.atomic.AtomicReference<>(UUID.randomUUID().toString()));
            MasterData.Source source = path -> {
                var response = fixture.get(path);
                if (!path.startsWith("Skill/details?")) return response;
                var page = response.getAsJsonObject();
                var row = com.google.gson.JsonParser.parseString("""
                      {"master":{"schemaVersion":1,"id":"%s","implementationId":"%s","type":"SKILL","params":{
                          "range":16,"radius":3,"power":0.08,"durationTicks":160,"pulseTicks":20
                      }}}
                      """.formatted(id,id)).getAsJsonObject();
                if (!pool.equals("NONE")) {
                    var v2 = new com.google.gson.JsonObject();
                    var circle = new com.google.gson.JsonObject();
                    circle.addProperty("capability", "shared-ally-recovery-circle-v1");
                    circle.addProperty("pool", pool);
                    circle.addProperty("art", pool.equals("SHIELD") ? "ENCHANTED_HIT" : "HEART");
                    v2.add("allyRecoveryCircle", circle);
                    row.getAsJsonObject("master").getAsJsonObject("params").add("scriptBindingsV2", v2);
                }
                var items = page.getAsJsonArray("items");
                items.add(row);
                page.addProperty("total", items.size());
                return page;
            };
            try (var deployment = DefensePilotDeployment.gameplay(Optional.of(
                    new ScriptEngineBootstrap.TestDeployment(root, digest, Optional.empty())))) {
                if (pool.equals("SHIELD")) {
                    var master = deployment.createMasterData(source).refresh();
                    var active = deployment.activePrograms().resolve(master, id).requireProgram();
                    assertSame(master, active.master());
                    assertEquals(digests.get(id), active.sourceDigest());
                } else {
                    assertThrows(IOException.class, () -> deployment.createMasterData(source).refresh());
                }
            }
        }
    }

    @Test(timeout = 40_000) public void approvedExternalIdsJoinAtomicallyEvenWhenMasterAndBundleArriveInEitherOrder() throws Exception {
        for (boolean masterFirst : List.of(true, false)) {
            String id = "fixture_live_shared_heal";
            var trusted = temporary.newFolder().toPath();
            DynamicSkillBindingsTest.external(trusted, Map.of());
            String oldDigest = Files.readString(trusted.resolve("approved-current.sha256")).trim();
            var revision = new java.util.concurrent.atomic.AtomicReference<>(UUID.randomUUID().toString());
            var include = new java.util.concurrent.atomic.AtomicBoolean();
            var calls = new java.util.concurrent.atomic.AtomicInteger();
            var fixture = gameplaySource(revision);
            MasterData.Source source = path -> {
                if (path.equals("master-data/health")) calls.incrementAndGet();
                var result = fixture.get(path);
                if (!include.get() || !path.startsWith("Skill/details?")) return result;
                var page = result.getAsJsonObject();
                var items = page.getAsJsonArray("items");
                var entry = new com.google.gson.JsonObject();
                var row = DynamicSkillBindingsTest.row(id, id, "healValue", "20");
                row.addProperty("schemaVersion", 1);
                entry.add("master", row);
                items.add(entry);
                page.addProperty("total", items.size());
                return page;
            };
            var errors = new LinkedBlockingQueue<Exception>();
            try (var deployment = DefensePilotDeployment.gameplay(Optional.of(
                    new ScriptEngineBootstrap.TestDeployment(trusted, oldDigest, Optional.empty())))) {
                var masters = deployment.createMasterData(source);
                var old = masters.refresh();
                var active = deployment.activePrograms();
                var oldStatus = deployment.status();
                assertEquals(ScriptDeploymentStatus.Outcome.PUBLISHED, oldStatus.outcome());
                assertEquals(ScriptDeploymentStatus.Source.CURRENT_PIN, oldStatus.active().orElseThrow().source());
                assertEquals(oldDigest, oldStatus.active().orElseThrow().version().manifestFingerprint());
                deployment.watch(masters, errors::add);
                if (masterFirst) {
                    include.set(true);
                    revision.set(UUID.randomUUID().toString());
                    assertThrows(IOException.class, masters::refreshIfChanged);
                    assertSame(old, masters.snapshot());
                }
                int before = calls.get();
                DynamicSkillBindingsTest.external(trusted, Map.of(id,
                        DynamicSkillBindingsTest.script(id, "healValue")));
                if (!masterFirst) {
                    long wait = System.nanoTime() + TimeUnit.SECONDS.toNanos(7);
                    while (calls.get() == before && System.nanoTime() < wait) Thread.sleep(10);
                    assertTrue("watcher must observe the package even without a new master", calls.get() > before);
                    assertEquals(ScriptDeploymentStatus.Outcome.WAITING_FOR_PAIR, deployment.status().outcome());
                    assertEquals(oldStatus.active(), deployment.status().active());
                    assertSame(old, masters.snapshot());
                    assertEquals(ActivePrograms.Route.LEGACY, active.resolve(old, id).route());
                    include.set(true);
                    revision.set(UUID.randomUUID().toString());
                    masters.refreshIfChanged();
                }
                long wait = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                while ((masters.snapshot() == old
                        || deployment.status().active().equals(oldStatus.active())) && System.nanoTime() < wait)
                    Thread.sleep(10);
                var live = masters.snapshot();
                if (old == live && !errors.isEmpty())
                    throw new AssertionError("masterFirst=" + masterFirst + " watcher did not publish", errors.poll());
                assertNotSame("masterFirst=" + masterFirst, old, live);
                assertSame(live, active.resolve(live, id).requireProgram().master());
                var published = deployment.status().active().orElseThrow();
                assertEquals(ScriptDeploymentStatus.Source.HOT_UPDATE, published.source());
                assertEquals(live.revision(), published.version().rest().revision());
                assertEquals(Files.readString(trusted.resolve("approved-current.sha256")).trim(),
                        published.version().manifestFingerprint());
                assertEquals(ActivePrograms.Route.LEGACY, active.resolve(old, id).route());
                assertTrue(errors.toString(), errors.isEmpty());
            }
        }
    }

    @Test(timeout = 35_000) public void replacingApprovalDuringRestTailKeepsTheOldPair() throws Exception {
        var trusted = temporary.newFolder().toPath();
        DynamicSkillBindingsTest.external(trusted, Map.of());
        var receipt = trusted.resolve("approved-current.sha256");
        var priorDigest = Files.readString(receipt).trim();
        var revision = new java.util.concurrent.atomic.AtomicReference<>(UUID.randomUUID().toString());
        var switching = new java.util.concurrent.atomic.AtomicBoolean();
        var revoked = new java.util.concurrent.atomic.AtomicBoolean();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var fixture = gameplaySource(revision);
        String id = "fixture_revoked_heal";
        MasterData.Source source = path -> {
            if (path.equals("master-data/health")) calls.incrementAndGet();
            var value = fixture.get(path);
            if (switching.get() && path.startsWith("Skill/details?")) {
                var row = DynamicSkillBindingsTest.row(id, id, "fraction", "20");
                row.addProperty("schemaVersion", 1);
                var entry = new com.google.gson.JsonObject();
                entry.add("master", row);
                var page = value.getAsJsonObject();
                var items = page.getAsJsonArray("items");
                items.add(entry);
                page.addProperty("total", items.size());
            }
            if (switching.get() && path.startsWith("Class/details?offset=0&limit=1&generation=")
                    && revoked.compareAndSet(false, true))
                Files.writeString(receipt, priorDigest + "\n");
            return value;
        };
        var errors = new LinkedBlockingQueue<Exception>();
        try (var runtime = DefensePilotDeployment.gameplay(Optional.of(
                new ScriptEngineBootstrap.TestDeployment(trusted, priorDigest, Optional.empty())))) {
            var master = runtime.createMasterData(source);
            var prior = master.refresh();
            runtime.watch(master, errors::add);
            int before = calls.get();
            DynamicSkillBindingsTest.external(trusted, Map.of(id, DynamicSkillBindingsTest.script(id, "fraction")));
            long wait = System.nanoTime() + TimeUnit.SECONDS.toNanos(7);
            while (calls.get() == before && System.nanoTime() < wait) Thread.sleep(10);
            assertTrue(calls.get() > before);
            switching.set(true);
            revision.set(UUID.randomUUID().toString());
            var failure = assertThrows(IOException.class, master::refreshIfChanged);
            assertTrue(failure.toString(), failure.getMessage().contains("approval changed before publication"));
            assertTrue(revoked.get());
            assertSame(prior, master.snapshot());
            assertEquals(ActivePrograms.Route.LEGACY, runtime.activePrograms().resolve(prior, id).route());
            assertTrue(errors.toString(), errors.isEmpty());
        }
    }

    @Test(timeout = 25_000) public void receiptBackedExternalBootIsRejectedIfReceiptChangesBeforeMasterPublication()
            throws Exception {
        var trusted = temporary.newFolder().toPath();
        DynamicSkillBindingsTest.external(trusted, Map.of());
        var receipt = trusted.resolve("approved-current.sha256");
        String initial = Files.readString(receipt).trim();
        var settings = ScriptDeploymentSettings.loadRequired(Map.of(
                ScriptDeploymentSettings.ROOT, trusted.toString(),
                ScriptDeploymentSettings.CURRENT, initial)::get);
        assertTrue(settings.currentFromReceipt());
        var source = gameplaySource(new java.util.concurrent.atomic.AtomicReference<>(UUID.randomUUID().toString()));
        var revoked = new java.util.concurrent.atomic.AtomicBoolean();
        try (var deployment = DefensePilotDeployment.gameplay(Optional.of(settings))) {
            var masters = deployment.createMasterData(path -> {
                var result = source.get(path);
                if (path.startsWith("Class/details?offset=0&limit=1&generation=")
                        && revoked.compareAndSet(false, true))
                    Files.writeString(receipt, "0".repeat(64) + "\n");
                return result;
            });
            var failure = assertThrows(IOException.class, masters::refresh);
            assertTrue(failure.toString(), failure.getMessage().contains("approval changed before publication"));
            assertTrue(revoked.get());
            assertThrows(IllegalStateException.class, masters::snapshot);
            assertEquals(ScriptDeploymentStatus.Outcome.FAILED, deployment.status().outcome());
            assertEquals(ScriptDeploymentStatus.Reason.APPROVAL_CHANGED, deployment.status().reason());
            assertTrue(deployment.status().active().isEmpty());
        }
    }

    private static MasterData.Source gameplaySource(java.util.concurrent.atomic.AtomicReference<String> revision) {
        return path -> {
            if (path.equals("master-data/health")) {
                var health = source().get(path).getAsJsonObject();
                health.addProperty("lastSeedRunId", revision.get());
                return health;
            }
            if (path.startsWith("Skill/details?")) {
                var skills = source().get(path).getAsJsonObject();

                for (String row : List.of(
                        """
                        {"master":{"schemaVersion":1,"id":"sharpshooter_inheritance_mastery","implementationId":"sharpshooter_inheritance_mastery","requiredLevel":1,"maxLevel":1,"passive":{"bindRequired":true},"sigilSlotsByLevel":[],"kind":"PASSIVE","params":{"normalAttackDamageMultiplier":0.5,"inheritedSkillDamageMultiplier":0.5,"inheritanceBuffs":[
                          {"buffId":"buff:hunter_arrow_rain_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:hunter_arrow_rain"},
                          {"buffId":"buff:adventurer_blast_arrow_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:adventurer_blast_arrow"},
                          {"buffId":"buff:adventurer_quick_shot_inheritance_critical","durationConsumptionTicks":600,"sourceSkillId":"skill:adventurer_quick_shot","consumeSourceSkillResources":false},
                          {"buffId":"buff:hunter_crash_arrow_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:hunter_crash_arrow"},
                          {"buffId":"buff:sharpshooter_fire_arrow_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:sharpshooter_fire_arrow","consumeSourceSkillResources":false},
                          {"buffId":"buff:sharpshooter_ice_arrow_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:sharpshooter_ice_arrow","consumeSourceSkillResources":false},
                          {"buffId":"buff:sharpshooter_spreading_ambition_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:sharpshooter_spreading_ambition","consumeSourceSkillResources":false},
                          {"buffId":"buff:sharpshooter_phantom_shot_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:sharpshooter_phantom_shot","consumeSourceSkillResources":false,"normalAttackExtraCount":2,"normalAttackExtraIntervalTicks":5},
                          {"buffId":"buff:sharpshooter_piercing_line_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:sharpshooter_piercing_line","consumeSourceSkillResources":true},
                          {"buffId":"buff:sharpshooter_thermal_break_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:sharpshooter_thermal_break","consumeSourceSkillResources":true},
                          {"buffId":"buff:sharpshooter_ricochet_arrow_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:sharpshooter_ricochet_arrow","consumeSourceSkillResources":true},
                          {"buffId":"buff:sharpshooter_glacial_trap_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:sharpshooter_glacial_trap","consumeSourceSkillResources":true}
                        ]}}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"sharpshooter_fire_arrow","implementationId":"sharpshooter_fire_arrow","params":{"range":16,"damageRatio":1.15,"projectileSpeed":1.6,"projectileHitRadius":0.6,"conditionChance":24.5,"inheritedConditionChance":25,"conditionDurationTicks":100,"inheritanceDurationTicks":2980}}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"sharpshooter_glacial_trap","implementationId":"sharpshooter_glacial_trap","maxLevel":5,"resourceType":"MANA","resourceCost":32,"cooldownTicks":240,"params":{"range":16,"radius":3,"maxTargets":5,"damageRatio":0.9,"conditionChance":35,"conditionTicks":40,"inheritanceDurationTicks":2980}}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"sharpshooter_ice_arrow","implementationId":"sharpshooter_ice_arrow","params":{"range":16,"damageRatio":1.15,"projectileSpeed":1.6,"projectileHitRadius":0.6,"conditionChance":50,"inheritedConditionChance":50,"conditionDurationTicks":40,"inheritanceDurationTicks":2980}}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"sharpshooter_phantom_shot","implementationId":"sharpshooter_phantom_shot","maxLevel":10,"resourceType":"ENERGY","resourceCost":20,"cooldownTicks":60,"params":{"range":16,"damageRatio":1.7,"projectileSpeed":1.8,"projectileHitRadius":1.1,"shotCount":3,"shotIntervalTicks":5,"successiveHitWindowTicks":40,"resourceRecoveryRatio":0.0,"inheritanceDurationTicks":2980}}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"phantom_archer_shadow_stitch","implementationId":"phantom_archer_shadow_stitch","maxLevel":10,"resourceType":"ENERGY","params":{"range":20,"damageRatio":2.6,"projectileSpeed":2.2,"projectileHitRadius":0.4,"conditionChance":70,"conditionTicks":100}}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"phantom_archer_soul_pierce","implementationId":"phantom_archer_soul_pierce","maxLevel":10,"resourceType":"ENERGY","params":{"range":24,"damageRatio":2.8,"projectileSpeed":2.6,"projectileHitRadius":0.45,"maxHits":4,"markDamageRatio":0.65,"conditionBonusRatio":0.4}}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"sharpshooter_spreading_ambition","implementationId":"sharpshooter_spreading_ambition","maxLevel":5,"resourceType":"MANA","resourceCost":20,"cooldownTicks":120,"params":{"range":24,"projectileSpeed":1.6,"projectileHitRadius":0.6,"pelletCount":1,"spreadAngle":20,"damageRatio":2,"explosionDamageRatio":1,"explosionRadius":3,"maxExplosionTargets":6,"inheritanceDurationTicks":2980},"levels":[{"level":3,"paramDeltas":{"pelletCount":2}},{"level":5,"paramDeltas":{"pelletCount":2}}]}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"sharpshooter_thermal_break","implementationId":"sharpshooter_thermal_break","maxLevel":5,"resourceType":"MANA","resourceCost":26,"cooldownTicks":160,"params":{"range":18,"projectileSpeed":1.8,"projectileHitRadius":0.6,"damageRatio":1.2,"statusBonusRatio":0.9,"inheritanceDurationTicks":2980}}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"adventurer_astral_edge","implementationId":"adventurer_astral_edge"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"adventurer_blast_arrow","implementationId":"adventurer_blast_arrow"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"hunter_arrow_rain","implementationId":"hunter_arrow_rain"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"paladin_holy_smite","implementationId":"paladin_holy_smite"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"archer_heal_arrow_alpha","implementationId":"archer_heal_arrow_alpha"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"hunter_heal_arrow","implementationId":"hunter_heal_arrow"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordmaster_serene_mend","implementationId":"swordmaster_serene_mend"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordmaster_thunder_line","implementationId":"swordmaster_thunder_line"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordmaster_crimson_drive","implementationId":"swordmaster_crimson_drive"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordmaster_frost_bloom","implementationId":"swordmaster_frost_bloom"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordmaster_flame_lotus","implementationId":"swordmaster_flame_lotus"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordmaster_trinity_edge","implementationId":"swordmaster_trinity_edge"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordmaster_overdrive","implementationId":"swordmaster_overdrive"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordmaster_revenge_accel","implementationId":"swordmaster_revenge_accel"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordmaster_riposte","implementationId":"swordmaster_riposte"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordsman_exept_stamp","implementationId":"swordsman_exept_stamp"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordsman_shield_drain","implementationId":"swordsman_shield_drain"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordmaster_gale_reaper","implementationId":"swordmaster_gale_reaper"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordmaster_heartseeker","implementationId":"swordmaster_heartseeker"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordmaster_crescent_duet","implementationId":"swordmaster_crescent_duet"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordmaster_mirage_retreat","implementationId":"swordmaster_mirage_retreat"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordmaster_blade_tempest","implementationId":"swordmaster_blade_tempest"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordmaster_star_cleave","implementationId":"swordmaster_star_cleave"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordmaster_vortex_edge","implementationId":"swordmaster_vortex_edge"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"mage_frost_blizzard","implementationId":"mage_frost_blizzard"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"paladin_shield_impact","implementationId":"paladin_shield_impact"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"sharpshooter_ricochet_arrow","implementationId":"sharpshooter_ricochet_arrow"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"adventurer_quick_shot","implementationId":"adventurer_quick_shot"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"adventurer_smash","implementationId":"adventurer_smash"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordsman_challenging_roar","implementationId":"swordsman_challenging_roar"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"wizard_storm_chain","implementationId":"wizard_storm_chain"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"adventurer_lightning_bolt","implementationId":"adventurer_lightning_bolt"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"hunter_fade_shot","implementationId":"hunter_fade_shot"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"wizard_rime_nova","implementationId":"wizard_rime_nova"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"sharpshooter_piercing_line","implementationId":"sharpshooter_piercing_line"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"adventurer_mana_burst","implementationId":"adventurer_mana_burst"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordsman_flame_rush","implementationId":"swordsman_flame_rush"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"hunter_crash_arrow","implementationId":"hunter_crash_arrow"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"wizard_mana_veil","implementationId":"wizard_mana_veil"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"hunter_build_up","implementationId":"hunter_build_up"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"wizard_arcane_overload","implementationId":"wizard_arcane_overload"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"mage_frost_ball","implementationId":"mage_frost_ball"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"paladin_holy_smash","implementationId":"paladin_holy_smash"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"wizard_arcane_lance","implementationId":"wizard_arcane_lance"}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"hunter_spell_step","implementationId":"hunter_spell_step","passive":{"bindRequired":true},"params":{"windowTicks":20}}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"adventurer_meditation","implementationId":"adventurer_meditation","passive":{"bindRequired":true}}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"paladin_divine_chaser","implementationId":"paladin_divine_chaser","passive":{"bindRequired":true}}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"phantom_archer_spectral_attunement","implementationId":"phantom_archer_spectral_attunement","kind":"PASSIVE","passive":{"bindRequired":true},"maxLevel":1}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"wizard_burn_meteor_strike","implementationId":"wizard_burn_meteor_strike","passive":{"bindRequired":true}}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"wizard_lightning_strike","implementationId":"wizard_lightning_strike","passive":{"bindRequired":true}}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"wizard_prism_condition","implementationId":"wizard_prism_condition","passive":{"bindRequired":true}}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"archer_air_shift","implementationId":"archer_air_shift","passive":{"bindRequired":false}}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"wizard_spectral_orrery","implementationId":"wizard_spectral_orrery","passive":{"bindRequired":true},"maxLevel":5,"resourceType":"MANA","resourceCost":12,"cooldownTicks":160}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"archer_starweave_followup","implementationId":"archer_starweave_followup","maxLevel":5,"passive":{"bindRequired":true},"resourceType":"ENERGY","resourceCost":0,"cooldownTicks":120,"params":{"range":30,"flightTicks":6,"followupRatio":0.8,"comboBonusRatio":0.4},"levels":[{"level":2,"paramDeltas":{"followupRatio":0.1}},{"level":3,"paramDeltas":{"followupRatio":0.1}},{"level":4,"paramDeltas":{"followupRatio":0.1}},{"level":5,"paramDeltas":{"followupRatio":0.1}}]}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"melee_dual_crest","implementationId":"melee_dual_crest","maxLevel":5,"passive":{"bindRequired":true},"resourceType":"ENERGY","resourceCost":2,"cooldownTicks":80,"params":{"hitThreshold":3,"hitIntervalTicks":10,"crestDurationTicks":120,"targetRange":7,"damageRatio":0.35},"levels":[{"level":2,"paramDeltas":{"damageRatio":0.05}},{"level":3,"paramDeltas":{"damageRatio":0.05}},{"level":4,"paramDeltas":{"damageRatio":0.05}},{"level":5,"paramDeltas":{"damageRatio":0.05}}]}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"phantom_archer_curse_weaving","implementationId":"phantom_archer_curse_weaving","passive":{"bindRequired":true},"maxLevel":1,"params":{"markBonusRatio":0.25}}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"phantom_archer_wraith_step","implementationId":"phantom_archer_wraith_step","passive":{"bindRequired":true},"params":{"readyDurationTicks":120,"phantomDamageRatio":0.6}}}
                        """,
                        """
                        {"master":{"schemaVersion":1,"id":"swordsman_bastion_strike","implementationId":"swordsman_bastion_strike","passive":{"bindRequired":true}}}
                        """, """
                        {"master":{"schemaVersion":1,"id":"mage_fireball","implementationId":"mage_fireball"}}
                        """, """
                        {"master":{"schemaVersion":1,"id":"wizard_mana_siphon","implementationId":"wizard_mana_siphon"}}
                        """, """
                        {"master":{"schemaVersion":1,"id":"mage_heal_aura","implementationId":"mage_heal_aura"}}
                        """, """
                        {"master":{"schemaVersion":1,"id":"wizard_prismatic_dart","implementationId":"wizard_prismatic_dart"}}
                        """, """
                        {"master":{"schemaVersion":1,"id":"wizard_self_heal","implementationId":"wizard_self_heal"}}
                        """, """
                        {"master":{"schemaVersion":1,"id":"swordsman_shield_activate","implementationId":"swordsman_shield_activate","passive":{"bindRequired":false}}}
                        """, """
                        {"master":{"schemaVersion":1,"id":"mage_arcane_flow","implementationId":"mage_arcane_flow","passive":{"bindRequired":true}}}
                        """, """
                        {"master":{"schemaVersion":1,"id":"administrator_shield_recharge","implementationId":"administrator_shield_recharge","passive":{"bindRequired":true},"params":{"maxShield":30,"rechargeDelaySeconds":8,"rechargePercentPerSecond":2}}}
                        """, """
                        {"master":{"schemaVersion":1,"id":"paladin_guard_convert","implementationId":"paladin_guard_convert","passive":{"bindRequired":true}}}
                        """)) skills.getAsJsonArray("items").add(JsonParser.parseString(row));
                skills.addProperty("total", skills.getAsJsonArray("items").size());
                return skills;
            }
            return source().get(path);
        };
    }

    private static DefensePrograms.Snapshot awaitChange(DefensePrograms programs, DefensePrograms.Snapshot previous)
            throws Exception {
        try (var observer = Executors.newSingleThreadScheduledExecutor()) {
            var fresh = new CompletableFuture<DefensePrograms.Snapshot>();
            var polling = observer.scheduleWithFixedDelay(() -> {
                try {
                    var candidate = programs.current();
                    if (candidate != previous) fresh.complete(candidate);
                } catch (RuntimeException failure) {
                    fresh.completeExceptionally(failure);
                }
            }, 0, 10, TimeUnit.MILLISECONDS);
            try {
                return fresh.get(10, TimeUnit.SECONDS);
            } finally {
                polling.cancel(false);
            }
        }
    }

    private static void rejected(LinkedBlockingQueue<Exception> errors, String reason) throws InterruptedException {
        var error = errors.poll(8, TimeUnit.SECONDS);
        assertNotNull("Watcher did not report: " + reason, error);
        assertTrue(error.toString(), error.getMessage().contains(reason));
    }

    private static double points(DefensePrograms.Snapshot snapshot) {
        return snapshot.required(ID).additionForSnapshot(snapshot.masters(), OWNER, OWNER, 100);
    }

    private record Artifact(Path body, String manifest, String digest) {}

    private static Artifact artifact(Path current, String id, String multiplier) throws IOException {
        String source = """
                ({id:'%s',compileDefense(){return {
                    schemaVersion:1,phase:'incomingDefenseBeforeModifiers',sourceStat:'ATTACK',
                    targetStat:'DEFENSE',operation:'add_nonnegative_scaled',multiplier:%s
                };}})
                """.formatted(id, multiplier);
        String bodyDigest = ScriptBundleTest.script(current, source);
        String manifest = "{\"schemaVersion\":1,\"apiVersion\":1,\"entries\":["
                + ScriptBundleTest.entry("skill", id, bodyDigest) + "]}";
        return new Artifact(current.resolve("bundles").resolve(bodyDigest + ".js"), manifest,
                ScriptBundle.sha256(manifest.getBytes(StandardCharsets.UTF_8)));
    }

    private static void switchManifest(Path trusted, Artifact artifact, boolean approve) throws IOException {
        if (approve) writeAtomically(trusted, "approved-current.sha256", artifact.digest() + "\n");
        writeAtomically(trusted.resolve("current"), "current.json", artifact.manifest());
    }

    private static void writeAtomically(Path directory, String name, String body) throws IOException {
        var staged = directory.resolve(name + ".tmp");
        Files.writeString(staged, body, StandardCharsets.UTF_8);
        Files.move(staged, directory.resolve(name), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    private static MasterData.Source source() {
        return path -> {
            if (path.equals("master-data/health")) return JsonParser.parseString("""
                    {"lastSeedRunId":"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa","lastSeedRunStatus":"SUCCEEDED",
                    "lastSucceededAt":"2026-12-07T00:00:00Z"}
                    """);
            if (path.startsWith("Skill/details?")) return JsonParser.parseString("""
                    {"generation":"fixture","total":1,"items":[{"master":{"schemaVersion":1,
                    "id":"paladin_defense_conversion","implementationId":"paladin_defense_conversion","passive":{"bindRequired":true}}}]}
                    """);
            if (path.startsWith("Class/details?") || path.startsWith("Item/details?"))
                return JsonParser.parseString("{\"generation\":\"fixture\",\"total\":0,\"items\":[]}");
            if (path.equals("Mob?category=NPC")) return JsonParser.parseString("[]");
            if (path.equals("master-data/runtime-filebase"))
                return JsonParser.parseString("{\"schemaVersion\":1,\"files\":[]}");
            throw new AssertionError(path);
        };
    }
}
