package dev.astralrecord.server.feature.world.buildticket;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minestom.server.coordinate.Point;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.generator.Generator;

/** テンポラリワールド用の Minestom ネイティブ地形ジェネレータ（Void / Superflat / 簡易ノイズ地形）。 */
public final class TemporaryWorldGenerators {
    public record Layer(Block block, int count) {}

    private TemporaryWorldGenerators() {}

    public static int minY(String dimension) {
        String dim = dimension == null ? "OVERWORLD" : dimension.trim().toUpperCase(Locale.ROOT);
        return ("THE_NETHER".equals(dim) || "THE_END".equals(dim)) ? 0 : -64;
    }

    public static int maxY(String dimension) {
        String dim = dimension == null ? "OVERWORLD" : dimension.trim().toUpperCase(Locale.ROOT);
        return ("THE_NETHER".equals(dim) || "THE_END".equals(dim)) ? 256 : 320;
    }

    public static Generator create(String generatorType, String dimension, long seed, String flatPreset, String flatLayers) {
        String type = generatorType == null ? "SUPERFLAT" : generatorType.trim().toUpperCase(Locale.ROOT);
        return switch (type) {
            case "VOID" -> unit -> {};
            case "NOISE" -> noiseGenerator(dimension, seed);
            case "CLONE" -> unit -> {};
            default -> superflatGenerator(dimension, flatPreset, flatLayers);
        };
    }

    public static int defaultSuperflatSurfaceY(String dimension, String flatPreset, String flatLayers) {
        int baseMinY = minY(dimension);
        int baseMaxY = maxY(dimension);
        List<Layer> layers = resolveFlatLayers(flatPreset, flatLayers);
        int total = 0;
        for (Layer layer : layers) {
            total += layer.count();
        }
        return Math.min(baseMaxY - 2, baseMinY + total);
    }

    private static Generator superflatGenerator(String dimension, String flatPreset, String flatLayers) {
        int baseMinY = minY(dimension);
        int baseMaxY = maxY(dimension);
        if ("GLASS_GRID".equalsIgnoreCase(flatPreset)) {
            return unit -> {
                Point start = unit.absoluteStart();
                Point end = unit.absoluteEnd();
                unit.modifier().fillHeight(baseMinY, baseMinY + 1, Block.BEDROCK);
                int surfaceY = baseMinY + 1;
                for (int x = start.blockX(); x < end.blockX(); x++) {
                    for (int z = start.blockZ(); z < end.blockZ(); z++) {
                        boolean alt = (Math.floorDiv(x, 8) + Math.floorDiv(z, 8)) % 2 == 0;
                        unit.modifier().setBlock(x, surfaceY, z, alt ? Block.WHITE_CONCRETE : Block.LIGHT_GRAY_CONCRETE);
                    }
                }
            };
        }
        List<Layer> layers = resolveFlatLayers(flatPreset, flatLayers);
        return unit -> {
            int y = baseMinY;
            for (Layer layer : layers) {
                int nextY = Math.min(baseMaxY, y + layer.count());
                if (nextY > y) {
                    unit.modifier().fillHeight(y, nextY, layer.block());
                }
                y = nextY;
                if (y >= baseMaxY) break;
            }
        };
    }

    public static List<Layer> resolveFlatLayers(String flatPreset, String flatLayers) {
        String preset = flatPreset == null ? "CLASSIC" : flatPreset.trim().toUpperCase(Locale.ROOT);
        if ("CUSTOM".equals(preset) && flatLayers != null && !flatLayers.isBlank()) {
            List<Layer> parsed = parseCustomLayers(flatLayers);
            if (!parsed.isEmpty()) return parsed;
        }
        return switch (preset) {
            case "STONE" -> List.of(new Layer(Block.BEDROCK, 1), new Layer(Block.STONE, 15));
            case "SANDSTONE" -> List.of(new Layer(Block.BEDROCK, 1), new Layer(Block.STONE, 3), new Layer(Block.SANDSTONE, 16));
            case "SNOWY" -> List.of(
                    new Layer(Block.BEDROCK, 1), new Layer(Block.DIRT, 2),
                    new Layer(Block.GRASS_BLOCK, 1), new Layer(Block.SNOW, 1));
            case "GLASS_GRID" -> List.of(new Layer(Block.BEDROCK, 1), new Layer(Block.WHITE_CONCRETE, 1));
            default -> List.of(new Layer(Block.BEDROCK, 1), new Layer(Block.DIRT, 2), new Layer(Block.GRASS_BLOCK, 1));
        };
    }

    private static List<Layer> parseCustomLayers(String raw) {
        List<Layer> result = new ArrayList<>();
        int totalHeight = 0;
        for (String token : raw.split(",")) {
            String trimmed = token.trim();
            if (trimmed.isEmpty()) continue;
            int count = 1;
            String blockKey = trimmed;
            int star = trimmed.indexOf('*');
            if (star > 0) {
                try {
                    count = Integer.parseInt(trimmed.substring(0, star).trim());
                    blockKey = trimmed.substring(star + 1).trim();
                } catch (NumberFormatException ignored) {
                    continue;
                }
            }
            if (count <= 0) continue;
            count = Math.min(count, 256);
            if (!blockKey.contains(":")) blockKey = "minecraft:" + blockKey.toLowerCase(Locale.ROOT);
            Block block = Block.fromKey(blockKey.toLowerCase(Locale.ROOT));
            if (block == null) continue;
            if (totalHeight + count > 320) count = 320 - totalHeight;
            if (count <= 0) break;
            result.add(new Layer(block, count));
            totalHeight += count;
        }
        return result;
    }

    private static Generator noiseGenerator(String dimension, long seed) {
        String dim = dimension == null ? "OVERWORLD" : dimension.trim().toUpperCase(Locale.ROOT);
        if ("THE_NETHER".equals(dim)) {
            return unit -> {
                Point start = unit.absoluteStart();
                Point end = unit.absoluteEnd();
                unit.modifier().fillHeight(0, 1, Block.BEDROCK);
                for (int x = start.blockX(); x < end.blockX(); x++) {
                    for (int z = start.blockZ(); z < end.blockZ(); z++) {
                        int height = 36 + (int) Math.round(fbm(x * 0.015, z * 0.015, seed) * 26.0);
                        height = Math.max(8, Math.min(96, height));
                        for (int y = 1; y <= height; y++) {
                            unit.modifier().setBlock(x, y, z, y == height && height <= 33 ? Block.SOUL_SAND : Block.NETHERRACK);
                        }
                        if (height < 31) {
                            for (int y = height + 1; y <= 31; y++) {
                                unit.modifier().setBlock(x, y, z, Block.LAVA);
                            }
                        }
                    }
                }
            };
        }
        if ("THE_END".equals(dim)) {
            return unit -> {
                Point start = unit.absoluteStart();
                Point end = unit.absoluteEnd();
                for (int x = start.blockX(); x < end.blockX(); x++) {
                    for (int z = start.blockZ(); z < end.blockZ(); z++) {
                        double n = fbm(x * 0.018, z * 0.018, seed);
                        double dist = Math.hypot(x, z);
                        double bias = dist < 48.0 ? 0.45 * (1.0 - dist / 48.0) : 0.0;
                        double island = n + bias;
                        if (island > 0.12) {
                            int top = 58 + (int) Math.round((island - 0.12) * 28.0);
                            int bottom = 52 - (int) Math.round((island - 0.12) * 20.0);
                            for (int y = Math.max(20, bottom); y <= Math.min(110, top); y++) {
                                unit.modifier().setBlock(x, y, z, Block.END_STONE);
                            }
                        }
                    }
                }
            };
        }
        // OVERWORLD 簡易ノイズ地形
        return unit -> {
            Point start = unit.absoluteStart();
            Point end = unit.absoluteEnd();
            unit.modifier().fillHeight(-64, -63, Block.BEDROCK);
            int seaLevel = 62;
            for (int x = start.blockX(); x < end.blockX(); x++) {
                for (int z = start.blockZ(); z < end.blockZ(); z++) {
                    double base = fbm(x * 0.008, z * 0.008, seed);
                    double detail = fbm(x * 0.03, z * 0.03, seed ^ 0x5DEECE66DL);
                    int height = 66 + (int) Math.round(base * 28.0 + detail * 6.0);
                    height = Math.max(36, Math.min(140, height));
                    for (int y = -63; y <= height; y++) {
                        Block block;
                        if (y < 0) {
                            block = Block.DEEPSLATE;
                        } else if (y < height - 3) {
                            block = Block.STONE;
                        } else if (y < height) {
                            block = height <= seaLevel + 1 ? Block.SAND : Block.DIRT;
                        } else {
                            block = height <= seaLevel + 1 ? Block.SAND : Block.GRASS_BLOCK;
                        }
                        unit.modifier().setBlock(x, y, z, block);
                    }
                    if (height < seaLevel) {
                        for (int y = height + 1; y <= seaLevel; y++) {
                            unit.modifier().setBlock(x, y, z, Block.WATER);
                        }
                    }
                }
            }
        };
    }

    private static double fbm(double x, double z, long seed) {
        double value = 0.0;
        double amp = 0.5;
        double freq = 1.0;
        for (int i = 0; i < 4; i++) {
            value += amp * valueNoise(x * freq, z * freq, seed + i * 31337L);
            freq *= 2.0;
            amp *= 0.5;
        }
        return value * 2.0 - 1.0;
    }

    private static double valueNoise(double x, double z, long seed) {
        int xi = (int) Math.floor(x);
        int zi = (int) Math.floor(z);
        double xf = smooth(x - xi);
        double zf = smooth(z - zi);
        double n00 = hash01(xi, zi, seed);
        double n10 = hash01(xi + 1, zi, seed);
        double n01 = hash01(xi, zi + 1, seed);
        double n11 = hash01(xi + 1, zi + 1, seed);
        double x1 = n00 + (n10 - n00) * xf;
        double x2 = n01 + (n11 - n01) * xf;
        return x1 + (x2 - x1) * zf;
    }

    private static double smooth(double t) {
        return t * t * (3.0 - 2.0 * t);
    }

    private static double hash01(int x, int z, long seed) {
        long h = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (z * 0xBF58476D1CE4E5B9L);
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        h = h ^ (h >>> 31);
        return ((h >>> 11) & 0x1FFFFFFFFFFFFFL) / (double) (1L << 53);
    }
}
