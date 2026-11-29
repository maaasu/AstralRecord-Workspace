package io.github.maaasu.astralRecord.feature.resourcepack.event;

import com.destroystokyo.paper.event.player.PlayerConnectionCloseEvent;
import io.github.maaasu.astralRecord.core.event.AbstractEventHandler;
import io.github.maaasu.astralRecord.feature.resourcepack.service.ResourcePackService;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.papermc.paper.connection.PlayerConfigurationConnection;
import io.papermc.paper.event.connection.PlayerConnectionValidateLoginEvent;
import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;

/**
 * Java 版の参加前確認と、両版のリソースパック状態の解除を行います。
 */
public class ResourcePackJoinEventHandler extends AbstractEventHandler {

    private final ResourcePackService resourcePackService;

    /**
     * リソースパック参加イベントハンドラを生成します。
     *
     * @param resourcePackService リソースパックサービス
     */
    public ResourcePackJoinEventHandler(ResourcePackService resourcePackService) {
        this.resourcePackService = resourcePackService;
    }

    /**
     * ワールドへ参加する前に、構成スレッドで Java 版の管理パックを要求します。
     *
     * @param event 構成イベント
     */
    @EventHandler
    public void onConfigure(AsyncPlayerConnectionConfigureEvent event) {
        resourcePackService.configureJavaPack(event.getConnection());
    }

    /**
     * Paper が構成後の参加を確定する前に、適用結果を確認します。
     *
     * @param event 接続検証イベント
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onValidateLogin(PlayerConnectionValidateLoginEvent event) {
        if (!event.isAllowed() || !(event.getConnection() instanceof PlayerConfigurationConnection connection)) return;
        var rejection = resourcePackService.javaPackLoginRejection(connection);
        if (rejection != null) event.kickMessage(rejection);
    }

    /**
     * 参加前に確認したパック情報をオンライン接続へ引き継ぎます。
     *
     * @param event プレイヤー参加イベント
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerJoin(PlayerJoinEvent event) {
        runSafely(() -> resourcePackService.registerAppliedJavaPack(event.getPlayer()),
                LogId.E_5550, event.getPlayer().getName());
    }

    /**
     * ワールド参加前に閉じた構成接続の状態を破棄します。
     *
     * @param event 接続切断イベント
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onConnectionClose(PlayerConnectionCloseEvent event) {
        resourcePackService.forgetClosedConfiguration(event.getPlayerUniqueId());
    }

    /**
     * プレイ中にパックが失敗・破棄された場合を処理します。
     *
     * @param event リソースパックステータスイベント
     */
    @EventHandler
    public void onStatus(PlayerResourcePackStatusEvent event) {
        runSafely(() -> resourcePackService.handleStatus(event.getPlayer(), event.getID(), event.getStatus()),
                LogId.E_5550, event.getPlayer().getName());
    }

    /**
     * 接続単位の適用状態を破棄します。
     *
     * @param event プレイヤー退出イベント
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        resourcePackService.forgetViewer(event.getPlayer());
    }
}
