package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.UUID;
import net.kyori.adventure.resource.ResourcePackStatus;
import net.minestom.server.MinecraftServer;
import net.minestom.server.event.player.AsyncPlayerConfigurationEvent;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.NetworkBuffer;
import net.minestom.server.network.packet.PacketVanilla;
import net.minestom.server.network.packet.client.common.ClientResourcePackStatusPacket;
import net.minestom.server.network.packet.client.configuration.ClientSelectKnownPacksPacket;
import net.minestom.server.network.packet.client.handshake.ClientHandshakePacket;
import net.minestom.server.network.packet.client.login.ClientLoginAcknowledgedPacket;
import net.minestom.server.network.packet.client.login.ClientLoginStartPacket;
import net.minestom.server.network.packet.server.common.ResourcePackPushPacket;
import net.minestom.server.network.packet.server.common.TagsPacket;
import net.minestom.server.network.packet.server.configuration.FinishConfigurationPacket;
import net.minestom.server.network.packet.server.configuration.SelectKnownPacksPacket;
import net.minestom.server.network.packet.server.login.LoginSuccessPacket;
import org.junit.Test;

/** 本物のローカルソケットでMinestomの構成段階を検証する。パック自体は取得しない。 */
public final class ResourcePackConfigurationWireTest {
    @Test(timeout = 15000)
    public void configurationFinishesOnlyAfterTheOfferedPackReportsSuccessfulLoad() throws Exception {
        var server = MinecraftServer.init();
        var sessions = new PlayerSessions();
        var pack = new ServerResourcePack(JsonParser.parseString("""
                {"url":"https://example.invalid/fixture.zip","sha1":"0000000000000000000000000000000000000000",
                 "force":true}
                """).getAsJsonObject());
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        MinecraftServer.getGlobalEventHandler().addListener(AsyncPlayerConfigurationEvent.class, event -> {
            event.setSpawningInstance(world);
            pack.offer(event.getPlayer(), sessions.begin(event.getPlayer()));
        });

        MinecraftServer.setCompressionThreshold(0);
        int port;
        try (ServerSocket available = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = available.getLocalPort();
        }
        server.start("127.0.0.1", port);
        try (Socket client = new Socket()) {
            var address = (InetSocketAddress) MinecraftServer.getServer().socketAddress();
            client.connect(address, 3000);
            client.setSoTimeout(3500);
            var input = new DataInputStream(client.getInputStream());
            send(client, ConnectionState.HANDSHAKE, ClientHandshakePacket.SERIALIZER,
                    new ClientHandshakePacket(MinecraftServer.PROTOCOL_VERSION, "localhost", address.getPort(),
                            ClientHandshakePacket.Intent.LOGIN));
            send(client, ConnectionState.LOGIN, ClientLoginStartPacket.SERIALIZER,
                    new ClientLoginStartPacket("PackFixture", UUID.randomUUID()));
            assertEquals(packetId(ConnectionState.LOGIN, LoginSuccessPacket.class), frame(input).id());
            send(client, ConnectionState.LOGIN, ClientLoginAcknowledgedPacket.SERIALIZER,
                    new ClientLoginAcknowledgedPacket());

            int finish = packetId(ConnectionState.CONFIGURATION, FinishConfigurationPacket.class);
            int offer = packetId(ConnectionState.CONFIGURATION, ResourcePackPushPacket.class);
            int known = packetId(ConnectionState.CONFIGURATION, SelectKnownPacksPacket.class);
            UUID requested = null;
            boolean knownPacksAnswered = false;
            while (requested == null || !knownPacksAnswered) {
                WireFrame incoming = frame(input);
                assertNotEquals("構成段階をパック応答前に終了しない", finish, incoming.id());
                if (incoming.id() == offer) {
                    requested = incoming.buffer().read(ResourcePackPushPacket.SERIALIZER).id();
                } else if (incoming.id() == known) {
                    var selection = incoming.buffer().read(SelectKnownPacksPacket.SERIALIZER);
                    send(client, ConnectionState.CONFIGURATION, ClientSelectKnownPacksPacket.SERIALIZER,
                            new ClientSelectKnownPacksPacket(selection.entries()));
                    knownPacksAnswered = true;
                }
            }
            int tags = packetId(ConnectionState.CONFIGURATION, TagsPacket.class);
            WireFrame incoming;
            do {
                incoming = frame(input);
                assertNotEquals("構成段階をパック応答前に終了しない", finish, incoming.id());
            } while (incoming.id() != tags);
            client.setSoTimeout(250);
            reply(client, requested, ResourcePackStatus.ACCEPTED);
            assertThrows("受諾だけでは入場させない", SocketTimeoutException.class,
                    input::readUnsignedByte);

            client.setSoTimeout(3500);
            reply(client, requested, ResourcePackStatus.SUCCESSFULLY_LOADED);
            while (frame(input).id() != finish) {
                // 残った構成用パケットを読み飛ばす。
            }
        } finally {
            MinecraftServer.stopCleanly();
        }
    }

    private static void reply(Socket socket, UUID request, ResourcePackStatus status) throws IOException {
        send(socket, ConnectionState.CONFIGURATION, ClientResourcePackStatusPacket.SERIALIZER,
                new ClientResourcePackStatusPacket(request, status));
    }

    private static int packetId(ConnectionState state, Class<?> type) {
        return PacketVanilla.SERVER_PACKET_PARSER.stateRegistry(state).packetInfo(type).id();
    }

    private static <T> void send(Socket socket, ConnectionState state, NetworkBuffer.Type<T> codec, T packet)
            throws IOException {
        var registry = PacketVanilla.CLIENT_PACKET_PARSER.stateRegistry(state);
        byte[] body = NetworkBuffer.makeArray(writer -> {
            writer.write(NetworkBuffer.VAR_INT, registry.packetInfo(packet.getClass()).id());
            writer.write(codec, packet);
        });
        socket.getOutputStream().write(NetworkBuffer.makeArray(NetworkBuffer.VAR_INT, body.length));
        socket.getOutputStream().write(body);
        socket.getOutputStream().flush();
    }

    private record WireFrame(int id, NetworkBuffer buffer) {}

    private static WireFrame frame(DataInputStream input) throws IOException {
        int length = 0;
        for (int shift = 0; shift < 21; shift += 7) {
            int next = input.readUnsignedByte();
            length |= (next & 127) << shift;
            if ((next & 128) == 0) {
                byte[] bytes = new byte[length];
                input.readFully(bytes);
                var reader = NetworkBuffer.wrap(bytes, 0, length);
                return new WireFrame(reader.read(NetworkBuffer.VAR_INT), reader);
            }
        }
        throw new IOException("隔離クライアントが未対応のパケット長");
    }
}
