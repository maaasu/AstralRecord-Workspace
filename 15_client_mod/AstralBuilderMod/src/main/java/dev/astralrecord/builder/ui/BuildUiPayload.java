package dev.astralrecord.builder.ui;

import java.nio.charset.StandardCharsets;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** サーバーからクライアント MOD のブラウザ／GUI 画面を自動で開くためのパケット。 */
public record BuildUiPayload(String command) implements CustomPacketPayload {
    public static final Identifier CHANNEL_ID = Identifier.fromNamespaceAndPath("astralrecord", "build_ui");
    public static final Type<BuildUiPayload> TYPE = new Type<>(CHANNEL_ID);
    public static final StreamCodec<RegistryFriendlyByteBuf, BuildUiPayload> CODEC =
            StreamCodec.ofMember(BuildUiPayload::write, BuildUiPayload::read);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    private void write(RegistryFriendlyByteBuf buf) {
        byte[] bytes = command == null ? new byte[0] : command.getBytes(StandardCharsets.UTF_8);
        buf.writeBytes(bytes);
    }

    private static BuildUiPayload read(RegistryFriendlyByteBuf buf) {
        int readable = buf.readableBytes();
        if (readable <= 0) {
            return new BuildUiPayload("");
        }
        byte[] bytes = new byte[readable];
        buf.readBytes(bytes);
        return new BuildUiPayload(new String(bytes, StandardCharsets.UTF_8));
    }
}
