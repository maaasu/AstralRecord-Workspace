package dev.astralrecord.dev2.feature.network;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.UUID;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public final class PublicChatWireTest {
    @Test public void packetMatchesVelocityPublicChatFieldOrder() throws Exception {
        var message = UUID.randomUUID();
        var player = UUID.randomUUID();
        var literal = "集合 𠮷 &a @everyone";
        var packet = PublicChatWire.encode(message, player, "Login", "Dev2", "旅人#1", 7, "剣士", literal);
        try (var velocity = new DataInputStream(new ByteArrayInputStream(packet))) {
            assertEquals("astralrecord:network", PublicChatWire.CHANNEL);
            assertEquals("chat", velocity.readUTF());
            assertEquals(message, UUID.fromString(velocity.readUTF()));
            assertEquals(player, UUID.fromString(velocity.readUTF()));
            assertEquals("Login", velocity.readUTF());
            assertEquals("Dev2", velocity.readUTF());
            assertEquals("旅人#1", velocity.readUTF());
            assertEquals(7, velocity.readInt());
            assertEquals("剣士", velocity.readUTF());
            assertEquals(literal, velocity.readUTF());
            assertEquals(literal, velocity.readUTF());
            assertEquals(0, velocity.available());
        }
    }

    @Test public void rejectsControlCharactersAndOversizePayloadBeforeTransport() {
        assertThrows(IOException.class, () -> encode(" "));
        assertThrows(IOException.class, () -> encode("a\nb"));
        assertThrows(IOException.class, () -> encode("a".repeat(20_000)));
    }

    private static byte[] encode(String body) throws IOException {
        return PublicChatWire.encode(UUID.randomUUID(), UUID.randomUUID(), "Login", "Dev2", "旅人#1", 7, "剣士", body);
    }
}
