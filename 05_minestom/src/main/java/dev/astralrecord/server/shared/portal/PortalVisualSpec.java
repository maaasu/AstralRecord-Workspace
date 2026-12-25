package dev.astralrecord.server.shared.portal;

import java.util.Objects;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.item.Material;

/**
 * ポータル／ゲートの見た目・アニメーション・統合版マーカー・頭上ラベル・当たり判定を表す共通設定。
 */
public record PortalVisualSpec(
        Material javaBaseMaterial,
        String javaItemModel,
        boolean fullBrightness,
        boolean applyYawRotation,
        int openAnimationTicks,
        Vec initialOpenScale,
        int closeAnimationTicks,
        Vec finalCloseScale,
        JavaFallback javaFallback,
        long bedrockMarkerMsb,
        long bedrockUpdateMarkerMsb,
        boolean encodeBedrockYaw,
        int bedrockInitialScalePercent,
        Material bedrockFallbackMaterial,
        double bedrockFallbackYOffset,
        double labelYOffset,
        boolean labelShadow,
        Integer labelBackgroundColor,
        Boolean labelSeeThrough,
        int labelLineWidth,
        Float labelViewRange,
        float interactionWidth,
        float interactionHeight,
        boolean interactionAutoViewable,
        boolean clearNonSolidFloorDecor) {

    /** Java版で対象リソースパック未適用時に表示するフォールバック表現。 */
    public record JavaFallback(
            Mode mode,
            Material material,
            double yOffset,
            Vec steadyScale,
            boolean fullBrightness,
            boolean animateOpen) {

        public enum Mode {
            /** ビルボード中央固定で浮遊するシンボル（ネザースター・アメジスト塊など）。 */
            FLOATING_BILLBOARD,
            /** 本体と同じ FIXED 配置のフレーム代替ブロック。 */
            FIXED_FRAME
        }

        public JavaFallback {
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(material, "material");
            Objects.requireNonNull(steadyScale, "steadyScale");
        }

        public static JavaFallback floatingBillboard(Material material, double yOffset, Vec scale) {
            return new JavaFallback(Mode.FLOATING_BILLBOARD, material, yOffset, scale, false, false);
        }

        public static JavaFallback fixedFrame(Material material, boolean fullBrightness, boolean animateOpen) {
            return new JavaFallback(Mode.FIXED_FRAME, material, 0.0, Vec.ONE, fullBrightness, animateOpen);
        }
    }

    public PortalVisualSpec {
        Objects.requireNonNull(javaBaseMaterial, "javaBaseMaterial");
        Objects.requireNonNull(javaItemModel, "javaItemModel");
        Objects.requireNonNull(javaFallback, "javaFallback");
        Objects.requireNonNull(bedrockFallbackMaterial, "bedrockFallbackMaterial");
        if (openAnimationTicks > 0) {
            Objects.requireNonNull(initialOpenScale, "initialOpenScale");
        }
        if (closeAnimationTicks > 0) {
            Objects.requireNonNull(finalCloseScale, "finalCloseScale");
        }
    }
}
