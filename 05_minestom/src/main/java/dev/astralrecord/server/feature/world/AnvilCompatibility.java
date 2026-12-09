package dev.astralrecord.server.feature.world;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;
import net.jpountz.lz4.LZ4BlockInputStream;
import net.jpountz.lz4.LZ4Factory;
import net.jpountz.xxhash.XXHashFactory;

/** Minestom の AnvilLoader で読めるよう、ステージ内のチャンクの圧縮方式だけを変換する。 */
public final class AnvilCompatibility {
    private static final int SECTOR = 4096;
    private static final Pattern REGION_NAME = Pattern.compile("r\\.(0|-?[1-9][0-9]{0,9})\\.(0|-?[1-9][0-9]{0,9})\\.mca");

    public static int prepare(Path directory) throws IOException {
        int converted = 0;
        try (var regions = Files.newDirectoryStream(directory, "r.*.*.mca")) {
            for (Path region : regions) {
                // Minestom が参照する座標名だけを変換し、同居する退避ファイルには触れない。
                var coordinates = coordinates(region);
                if (coordinates != null) converted += normalize(region, coordinates);
            }
        }
        return converted;
    }

    private record RegionCoordinates(int x, int z) {}

    private static RegionCoordinates coordinates(Path region) {
        var match = REGION_NAME.matcher(region.getFileName().toString());
        if (!match.matches()) return null;
        long x = Long.parseLong(match.group(1));
        long z = Long.parseLong(match.group(2));
        // 1 リージョンは 32 チャンクで、Minestom のチャンク座標は int。
        if (x < (Integer.MIN_VALUE >> 5) || x > (Integer.MAX_VALUE >> 5)
                || z < (Integer.MIN_VALUE >> 5) || z > (Integer.MAX_VALUE >> 5)) return null;
        return new RegionCoordinates((int) x, (int) z);
    }

    private static int normalize(Path path, RegionCoordinates coordinates) throws IOException {
        byte[] source = Files.readAllBytes(path);
        if (source.length == 0) return 0; // 未生成領域のプレースホルダー
        if (source.length < 2 * SECTOR) throw new IOException("Anvil ヘッダーが不完全です: " + path);
        ByteBuffer buffer = ByteBuffer.wrap(source);
        Map<Integer, Integer> pending = new java.util.LinkedHashMap<>();
        for (int slot = 0; slot < 1024; slot++) {
            int location = buffer.getInt(slot * 4);
            if (location == 0) continue;
            long offset = (location >>> 8) * (long) SECTOR;
            long capacity = (location & 255) * (long) SECTOR;
            if (offset < SECTOR * 2 || offset + 5 > source.length || capacity == 0)
                throw new IOException("不正な Anvil オフセット: " + path + " #" + slot);
            int start = Math.toIntExact(offset);
            int length = buffer.getInt(start);
            if (length < 1 || length + 4L > capacity || offset + 4 + length > source.length)
                throw new IOException("不正な Anvil ペイロード長: " + path + " #" + slot);
            int flag = Byte.toUnsignedInt(source[start + 4]);
            int codec = flag & 127;
            if (codec < 1 || codec > 4)
                throw new IOException("未対応の Anvil 圧縮 " + codec + ": " + path + " #" + slot);
            if (codec == 4 || (flag & 128) != 0) pending.put(slot, start);
        }
        if (pending.isEmpty()) return 0;

        Path temp = Files.createTempFile(path.getParent(), path.getFileName() + ".", ".tmp");
        try {
            Files.copy(path, temp, StandardCopyOption.REPLACE_EXISTING);
            try (RandomAccessFile result = new RandomAccessFile(temp.toFile(), "rw")) {
                for (var entry : pending.entrySet()) {
                    int slot = entry.getKey();
                    int offset = entry.getValue();
                    int length = buffer.getInt(offset);
                    int flag = Byte.toUnsignedInt(source[offset + 4]);
                    byte[] compressed = (flag & 128) == 0
                            ? Arrays.copyOfRange(source, offset + 5, offset + 4 + length)
                            : Files.readAllBytes(externalChunk(path, coordinates, slot));
                    byte[] nbt;
                    try (InputStream input = decode(compressed, flag & 127)) {
                        nbt = input.readAllBytes();
                    }
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    try (var compressor = new DeflaterOutputStream(out)) {
                        compressor.write(nbt);
                    }
                    writeAndVerify(result, slot, nbt, out.toByteArray(), path);
                }
                result.getFD().sync();
            }
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
        return pending.size();
    }

    private static InputStream decode(byte[] payload, int codec) throws IOException {
        var in = new ByteArrayInputStream(payload);
        return switch (codec) {
            case 1 -> new GZIPInputStream(in);
            case 2 -> new InflaterInputStream(in);
            case 3 -> in;
            // Pumpkin は空の終端ブロックを省く。途中で切れたブロックとチェックサムは検証する。
            case 4 -> LZ4BlockInputStream.newBuilder()
                    .withStopOnEmptyBlock(false)
                    .withDecompressor(LZ4Factory.safeInstance().safeDecompressor())
                    .withChecksum(XXHashFactory.safeInstance().newStreamingHash32(0x9747b28c).asChecksum())
                    .build(in);
            default -> throw new IOException("未対応の Anvil 圧縮: " + codec);
        };
    }

    private static Path externalChunk(Path region, RegionCoordinates coordinates, int slot) {
        int x = coordinates.x() * 32 + slot % 32;
        int z = coordinates.z() * 32 + slot / 32;
        return region.resolveSibling("c." + x + "." + z + ".mcc");
    }

    private static void writeAndVerify(RandomAccessFile result, int slot, byte[] nbt,
                                       byte[] encoded, Path path) throws IOException {
        int sectors = Math.ceilDiv(encoded.length + 5, SECTOR);
        long next = Math.ceilDiv(result.length(), SECTOR);
        if (sectors > 255 || next > 0x7fffffL)
            throw new IOException("Minestom の Anvil 範囲に収まりません: " + path + " #" + slot);

        // 旧セクターは参照先を切り替えるまで保存する。同じファイル上の他のチャンクもそのまま残る。
        long start = next * SECTOR;
        result.setLength((next + sectors) * SECTOR);
        result.seek(start);
        result.writeInt(encoded.length + 1);
        result.writeByte(2);
        result.write(encoded);
        result.seek(start + 5);
        byte[] persisted = new byte[encoded.length];
        result.readFully(persisted);
        try (InputStream check = decode(persisted, 2)) {
            if (!Arrays.equals(nbt, check.readAllBytes())) {
                throw new IOException("変換前後の地形 NBT が不一致です: " + path + " #" + slot);
            }
        }
        result.seek(slot * 4L);
        result.writeInt(((int) next << 8) | sectors);
    }
}
