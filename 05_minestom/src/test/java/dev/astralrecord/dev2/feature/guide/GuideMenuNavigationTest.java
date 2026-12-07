package dev.astralrecord.dev2.feature.guide;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayDeque;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.BeforeClass;
import org.junit.Test;

public class GuideMenuNavigationTest {
    @BeforeClass
    public static void start() {
        MinecraftServer.init();
    }

    private static final class Fixture {
        final Player player = new Player(new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        }, new GameProfile(UUID.randomUUID(), "GuideFixture"));
        final UUID account = UUID.randomUUID();
        final ArrayDeque<GuideMenus.Work> queued = new ArrayDeque<>();
        final GuideMenus menus = new GuideMenus(new GuideService((method, path, body) -> {
            if (path.equals("guide") && method.equals("GET")) return JsonParser.parseString("[]");
            if (path.equals("account-guide/" + account) && method.equals("GET")) {
                var result = new JsonObject();
                result.addProperty("accountId", account.toString());
                result.add("completedSteps", JsonParser.parseString("[]"));
                return result;
            }
            throw new AssertionError(method + " " + path);
        }), (p, work) -> queued.offer(work), (p, id) -> {}, (p, id) -> {}, (lang, key) -> key, id -> id);

        Runnable fetch() throws Exception {
            return queued.remove().run(new GuideService.Context(player.getUuid(), account, "ja"));
        }
    }

    @Test
    public void staleGuideDoesNotOpenWhenAnotherMenuWasVisitedAndClosed() throws Exception {
        var f = new Fixture();
        assertNull(f.player.getOpenInventory());
        f.menus.open(f.player);
        Runnable display = f.fetch();
        BedrockInventoryBridge.open(f.player, new ActionMenu(InventoryType.CHEST_3_ROW, Component.text("別画面")));
        f.player.closeInventory();
        assertNull(f.player.getOpenInventory());

        display.run();

        assertNull(f.player.getOpenInventory());
    }

    @Test
    public void guideOpensWhenTheOriginalVisitHasNotChanged() throws Exception {
        var f = new Fixture();
        f.menus.open(f.player);

        f.fetch().run();

        assertNotNull(f.player.getOpenInventory());
    }
}
