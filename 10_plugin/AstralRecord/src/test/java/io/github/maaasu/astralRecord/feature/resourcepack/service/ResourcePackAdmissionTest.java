package io.github.maaasu.astralRecord.feature.resourcepack.service;

import com.destroystokyo.paper.profile.PlayerProfile;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.resourcepack.repository.ResourcePackRepository;
import io.github.maaasu.astralRecord.feature.skill.service.SkillIconCatalog;
import io.github.maaasu.astralRecord.infrastructure.config.ConfigProperties;
import io.papermc.paper.connection.PlayerConfigurationConnection;
import io.papermc.paper.connection.PlayerGameConnection;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.resource.ResourcePackStatus;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResourcePackAdmissionTest {
    private static final String SHA1 = "1".repeat(40);
    private static final String PLAYER_NAME = "Player";
    private final UUID playerId = UUID.randomUUID();
    private final ConfigProperties config = mock(ConfigProperties.class);
    private final ResourcePackRepository repository = mock(ResourcePackRepository.class);
    private final Plugin plugin = mock(Plugin.class);
    private final Set<UUID> floodgatePlayers = new HashSet<>();
    private final ResourcePackService packs = new ResourcePackService(plugin, config, repository, floodgatePlayers::contains);

    @Test
    void progressDoesNotOpenAdmissionAndReconnectMustApplyIndependently() throws Exception {
        setManifest(SkillIconCatalog.hudRevision());
        var opening = configuration(25400, PLAYER_NAME);
        var firstId = new UUID[1];
        answer(opening, request -> {
            firstId[0] = request.packs().getFirst().id();
            assertEquals(SHA1, request.packs().getFirst().hash());
            assertFalse(request.required());
            respond(opening, request, ResourcePackStatus.ACCEPTED);
            respond(opening, request, ResourcePackStatus.DOWNLOADED);
            assertNotNull(packs.javaPackLoginRejection(opening));
            assertFalse(packs.hasRequiredPack(playerId));
            respond(opening, request, ResourcePackStatus.SUCCESSFULLY_LOADED);
        });
        packs.configureJavaPack(opening);

        assertNull(packs.javaPackLoginRejection(opening));
        assertNotNull(packs.javaPackLoginRejection(configuration(25400, PLAYER_NAME)));
        assertFalse(packs.hasRequiredPack(playerId));
        var firstPlayer = player(opening);
        packs.registerAppliedJavaPack(firstPlayer);
        assertTrue(packs.hasRequiredPack(playerId));
        assertTrue(packs.hasJavaItemTooltips(playerId));
        assertEquals(Set.of(123), packs.wornHelmetModels(playerId));
        packs.forgetViewer(firstPlayer);
        assertFalse(packs.hasRequiredPack(playerId));
        assertFalse(packs.hasJavaItemTooltips(playerId));

        var reconnecting = configuration(25401, PLAYER_NAME);
        answer(reconnecting, request -> {
            assertNotEquals(firstId[0], request.packs().getFirst().id());
            request.callback().packEventReceived(firstId[0], ResourcePackStatus.SUCCESSFULLY_LOADED,
                    reconnecting.getAudience());
            assertNotNull(packs.javaPackLoginRejection(reconnecting));
            respond(reconnecting, request, ResourcePackStatus.SUCCESSFULLY_LOADED);
        });
        packs.configureJavaPack(reconnecting);
        assertNull(packs.javaPackLoginRejection(reconnecting));
        var secondPlayer = player(reconnecting);
        packs.registerAppliedJavaPack(secondPlayer);
        packs.forgetViewer(firstPlayer);
        packs.handleStatus(firstPlayer, firstId[0], PlayerResourcePackStatusEvent.Status.DISCARDED);
        assertTrue(packs.hasRequiredPack(playerId));
    }

    @Test
    void failureResultsRejectWithAnActionableReason() throws Exception {
        setManifest(SkillIconCatalog.hudRevision());
        var failures = Map.of(
                ResourcePackStatus.DECLINED, PlayerMsgId.P_5553,
                ResourcePackStatus.FAILED_DOWNLOAD, PlayerMsgId.P_5550,
                ResourcePackStatus.INVALID_URL, PlayerMsgId.P_5551,
                ResourcePackStatus.FAILED_RELOAD, PlayerMsgId.P_5552,
                ResourcePackStatus.DISCARDED, PlayerMsgId.P_5556
        );
        int port = 25500;
        for (var entry : failures.entrySet()) {
            var connection = configuration(port++, PLAYER_NAME);
            answer(connection, request -> {
                respond(connection, request, entry.getKey());
                respond(connection, request, ResourcePackStatus.SUCCESSFULLY_LOADED);
            });
            packs.configureJavaPack(connection);
            verify(connection).disconnect(expectedMessage(entry.getValue()));
            assertNotNull(packs.javaPackLoginRejection(connection));
            assertFalse(packs.hasRequiredPack(playerId));
        }
    }

    @Test
    void unavailableOrIncompatibleManifestPreventsRequest() throws Exception {
        var missing = configuration(25600, PLAYER_NAME);
        when(config.isResourcePackManagedEnabled()).thenReturn(true);
        packs.configureJavaPack(missing);
        verify(missing).disconnect(expectedMessage(PlayerMsgId.P_5554));

        var legacy = configuration(25601, PLAYER_NAME);
        setManifest("0".repeat(64));
        packs.configureJavaPack(legacy);
        verify(legacy).disconnect(expectedMessage(PlayerMsgId.P_5555));

        var broken = configuration(25602, PLAYER_NAME);
        when(repository.loadJavaPack()).thenThrow(new IOException());
        packs.configureJavaPack(broken);
        verify(broken).disconnect(expectedMessage(PlayerMsgId.P_5554));

        var badUrl = configuration(25603, PLAYER_NAME);
        setManifest(SkillIconCatalog.hudRevision());
        when(config.getResourcePackPublicBaseUrl()).thenReturn("file:///resourcepack");
        packs.configureJavaPack(badUrl);
        verify(badUrl).disconnect(expectedMessage(PlayerMsgId.P_5551));

        var disabled = configuration(25604, PLAYER_NAME);
        when(config.isResourcePackManagedEnabled()).thenReturn(false);
        packs.configureJavaPack(disabled);
        verify(disabled).disconnect(expectedMessage(PlayerMsgId.P_5554));

        for (var connection : List.of(missing, legacy, broken, badUrl, disabled)) {
            verify(connection.getAudience(), never()).sendResourcePacks(any(ResourcePackRequest.class));
            assertNotNull(packs.javaPackLoginRejection(connection));
        }
    }

    @Test
    void bedrockPrefixDoesNotExemptAValidJavaAccountName() {
        when(config.getResourcePackBedrockNamePrefixes()).thenReturn(List.of(".", "Player"));
        var bedrock = configuration(25700, ".Player");
        packs.configureJavaPack(bedrock);
        assertNull(packs.javaPackLoginRejection(bedrock));
        verify(bedrock.getAudience(), never()).sendResourcePacks(any(ResourcePackRequest.class));

        var java = configuration(25701, PLAYER_NAME);
        packs.configureJavaPack(java);
        verify(java).disconnect(expectedMessage(PlayerMsgId.P_5554));
        assertNotNull(packs.javaPackLoginRejection(java));
    }

    @Test
    void linkedFloodgatePlayerUsesBedrockPackAndCurrentHudRevision() {
        var linked = configuration(25702, PLAYER_NAME);
        floodgatePlayers.add(playerId);
        packs.configureJavaPack(linked);
        assertNull(packs.javaPackLoginRejection(linked));
        verify(linked.getAudience(), never()).sendResourcePacks(any(ResourcePackRequest.class));

        var player = player(linked);
        packs.registerAppliedJavaPack(player);
        verify(player, never()).kick(any(Component.class));
        var server = mock(Server.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPlayer(playerId)).thenReturn(player);
        packs.markBedrockActionRingHudReady(player, "0".repeat(64));
        assertFalse(packs.hasRequiredPack(playerId));
        packs.markBedrockActionRingHudReady(player, SkillIconCatalog.bedrockHudRevision());
        assertTrue(packs.hasRequiredPack(playerId));
        packs.forgetViewer(player);
        assertFalse(packs.hasRequiredPack(playerId));
    }

    @Test
    void timeoutClosesTheRequestToLateSuccess() throws InterruptedException {
        var application = new JavaPackApplication();
        assertTrue(application.record(application.packId(), ResourcePackStatus.DOWNLOADED));
        assertNull(application.await(Duration.ZERO, () -> true));
        assertFalse(application.record(application.packId(), ResourcePackStatus.SUCCESSFULLY_LOADED));
    }

    @Test
    void closedConnectionStopsWaitingForApplication() throws InterruptedException {
        var application = new JavaPackApplication();
        assertNull(application.await(Duration.ofSeconds(60), () -> false));
        assertFalse(application.record(application.packId(), ResourcePackStatus.SUCCESSFULLY_LOADED));
    }

    private void setManifest(String revision) throws Exception {
        when(config.isResourcePackManagedEnabled()).thenReturn(true);
        when(config.getResourcePackPublicBaseUrl()).thenReturn("https://example.test");
        var manifest = new ResourcePackRepository.JavaPack(SHA1, revision, null,
                false, false, false, false, false, false, false,
                /* itemTooltips */ true, false, false, null, false, false, 0, false,
                0, Set.of(123), false, false, false, false, false);
        doAnswer(invocation -> manifest).when(repository).loadJavaPack();
    }

    private PlayerConfigurationConnection configuration(int port, String playerName) {
        var connection = mock(PlayerConfigurationConnection.class);
        var profile = mock(PlayerProfile.class);
        when(profile.getId()).thenReturn(playerId);
        when(profile.getName()).thenReturn(playerName);
        when(connection.getProfile()).thenReturn(profile);
        when(connection.getAddress()).thenReturn(new InetSocketAddress("127.0.0.1", port));
        var audience = mock(Audience.class);
        when(connection.getAudience()).thenReturn(audience);
        when(connection.isConnected()).thenReturn(true);
        return connection;
    }

    private Player player(PlayerConfigurationConnection configuration) {
        var player = mock(Player.class);
        var connection = mock(PlayerGameConnection.class);
        when(player.getUniqueId()).thenReturn(playerId);
        when(player.getName()).thenReturn(PLAYER_NAME);
        when(player.getConnection()).thenReturn(connection);
        var address = configuration.getAddress();
        when(connection.getAddress()).thenReturn(address);
        return player;
    }

    private static void answer(PlayerConfigurationConnection connection, Consumer<ResourcePackRequest> callback) {
        var audience = connection.getAudience();
        doAnswer(invocation -> {
            callback.accept(invocation.getArgument(0));
            return null;
        }).when(audience).sendResourcePacks(any(ResourcePackRequest.class));
    }

    private static void respond(PlayerConfigurationConnection connection, ResourcePackRequest request,
                                ResourcePackStatus status) {
        request.callback().packEventReceived(request.packs().getFirst().id(), status, connection.getAudience());
    }

    private static Component expectedMessage(PlayerMsgId id) {
        return Component.translatable()
                .key("astralrecord.resource_pack.required")
                .fallback(PlayerMsgResource.getMessage(id.getId()))
                .color(NamedTextColor.RED)
                .build();
    }
}
