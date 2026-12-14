package dev.astralrecord.builder.selection;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** サーバーから受信する建築選択範囲（Pos1 / Pos2）パケット。 */
public record BuildSelectionPayload(BlockPos pos1, BlockPos pos2) implements CustomPacketPayload {
    public static final Identifier CHANNEL_ID = Identifier.fromNamespaceAndPath("astralrecord", "build_selection");
    public static final Type<BuildSelectionPayload> TYPE = new Type<>(CHANNEL_ID);
    public static final StreamCodec<RegistryFriendlyByteBuf, BuildSelectionPayload> CODEC =
            StreamCodec.ofMember(BuildSelectionPayload::write, BuildSelectionPayload::read);

    public static final BuildSelectionPayload EMPTY = new BuildSelectionPayload(null, null);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public boolean isEmpty() {
        return pos1 == null && pos2 == null;
    }

    private void write(RegistryFriendlyByteBuf buf) {
        int flags = (pos1 != null ? 1 : 0) | (pos2 != null ? 2 : 0);
        buf.writeByte(flags);
        if (pos1 != null) {
            buf.writeInt(pos1.getX());
            buf.writeInt(pos1.getY());
            buf.writeInt(pos1.getZ());
        }
        if (pos2 != null) {
            buf.writeInt(pos2.getX());
            buf.writeInt(pos2.getY());
            buf.writeInt(pos2.getZ());
        }
    }

    private static BuildSelectionPayload read(RegistryFriendlyByteBuf buf) {
        if (!buf.isReadable()) {
            return EMPTY;
        }
        int flags = buf.readUnsignedByte();
        BlockPos p1 = (flags & 1) != 0 ? new BlockPos(buf.readInt(), buf.readInt(), buf.readInt()) : null;
        BlockPos p2 = (flags & 2) != 0 ? new BlockPos(buf.readInt(), buf.readInt(), buf.readInt()) : null;
        return new BuildSelectionPayload(p1, p2);
    }
}
