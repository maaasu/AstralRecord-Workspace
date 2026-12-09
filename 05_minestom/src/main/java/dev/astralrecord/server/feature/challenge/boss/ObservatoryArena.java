package dev.astralrecord.server.feature.challenge.boss;

import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.generator.GenerationUnit;
import net.minestom.server.instance.generator.Generator;

/** Paper の二つの生成会場の床模様・外壁。どちらも中心は (0,63,0)。 */
public record ObservatoryArena(boolean clock) implements Generator {
    private static final int[][] CARDINAL = {{0, -12}, {12, 0}, {0, 12}, {-12, 0}};
    private static final Block[] COLORS = {
        Block.LIGHT_BLUE_CONCRETE,
        Block.ORANGE_CONCRETE,
        Block.LIME_CONCRETE,
        Block.MAGENTA_CONCRETE
    };

    @Override
    public void generate(GenerationUnit unit) {
        int r = clock ? 22 : 26, edge = clock ? 21 : 24;
        for (int x = Math.max(-r, unit.absoluteStart().blockX());
                x < Math.min(r + 1, unit.absoluteEnd().blockX());
                x++)
            for (int z = Math.max(-r, unit.absoluteStart().blockZ());
                    z < Math.min(r + 1, unit.absoluteEnd().blockZ());
                    z++) {
                int s = x * x + z * z;
                if (s > r * r) continue;
                for (int h = Math.max(62, unit.absoluteStart().blockY());
                        h < Math.min(clock ? 67 : 68, unit.absoluteEnd().blockY());
                        h++) {
                    Block block =
                            switch (h) {
                                case 62 -> Block.DEEPSLATE;
                                case 63 -> clock ? clockFloor(x, z, s) : starFloor(x, z, s);
                                case 64 ->
                                        s >= edge * edge ? Block.POLISHED_BLACKSTONE_BRICKS : null;
                                default ->
                                        s >= edge * edge
                                                ? (clock
                                                        ? Block.COPPER_GRATE
                                                        : Block.PURPLE_STAINED_GLASS)
                                                : null;
                            };
                    if (block != null) unit.modifier().setBlock(x, h, z, block);
                }
            }
    }

    private Block starFloor(int x, int z, int s) {
        for (int i = 0; i < CARDINAL.length; i++) {
            int dx = x - CARDINAL[i][0], dz = z - CARDINAL[i][1], d = dx * dx + dz * dz;
            if (d <= 12) return d >= 7 ? Block.SEA_LANTERN : COLORS[i];
        }
        if (s <= 2) return Block.SEA_LANTERN;
        if (Math.abs(s - 144) <= 12
                || Math.abs(x) <= 1 && Math.abs(z) <= 23
                || Math.abs(z) <= 1 && Math.abs(x) <= 23) return Block.POLISHED_ANDESITE;
        return (x + z) % 2 == 0 ? Block.POLISHED_DEEPSLATE : Block.DEEPSLATE_TILES;
    }

    private Block clockFloor(int x, int z, int s) {
        for (int radius : new int[] {8, 16})
            for (int i = 0; i < 8; i += radius == 8 ? 2 : 1) {
                double dx = x - radius * Math.sin(i * Math.PI / 4),
                        dz = z + radius * Math.cos(i * Math.PI / 4);
                double distance = dx * dx + dz * dz;
                if (distance <= 2.25)
                    return distance <= .5 ? Block.SEA_LANTERN : Block.WAXED_COPPER_BLOCK;
            }
        if (s <= 4) return Block.SEA_LANTERN;
        if (s >= 324 && s <= 400)
            return Math.abs(x) <= 2 || Math.abs(z) <= 2 || Math.abs(Math.abs(x) - Math.abs(z)) <= 1
                    ? Block.SEA_LANTERN
                    : Block.CUT_COPPER;
        if (Math.abs(x) <= 1 && Math.abs(z) <= 17) return Block.EXPOSED_COPPER;
        if (Math.abs(z) <= 1 && Math.abs(x) <= 17) return Block.WAXED_COPPER_BLOCK;
        if (Math.abs(s - 100) <= 10) return Block.POLISHED_ANDESITE;
        return (x + z) % 2 == 0 ? Block.DEEPSLATE_TILES : Block.POLISHED_DEEPSLATE;
    }
}
