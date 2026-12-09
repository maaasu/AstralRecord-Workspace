package dev.astralrecord.server.feature.life.fishing.gui;

import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import net.minestom.server.entity.Player;

/** 接続ごとの適用確認済み能力。GUIパック成功や名前だけで個別能力を有効にしない。 */
public record FishingViewCapabilities(Client client,boolean javaRodTip,boolean bedrockMarkers,boolean gameplaySounds) {
    public enum Client { JAVA, BEDROCK }
    public FishingViewCapabilities {java.util.Objects.requireNonNull(client);}
    /** 現行の版識別だけを利用し、未接続のパック能力は全て無効にする。 */
    public static FishingViewCapabilities fallback(Player player) {
        return new FishingViewCapabilities(BedrockInventoryBridge.isBedrock(player)?Client.BEDROCK:Client.JAVA,false,false,false);
    }
}
