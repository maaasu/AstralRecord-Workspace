import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Generates 512x512 isometric PNG renders for AstralRecordWeb Bestiary mobs
 * directly from a legitimate Minecraft Java Edition client JAR.
 *
 * Supports humanoid mobs (Skeleton, Stray, Wither Skeleton, Husk, Zombie),
 * armor layers, armor trims, block helmets, and 3D extruded held items (swords, bows).
 */
public final class RenderBestiaryMobs {
    private static final int IMAGE_SIZE = 512;
    private static final int MARGIN = 18;
    private static final int LEATHER_DEFAULT_COLOR = 0xA06540;

    // Camera basis: orthographic view from entity's front-right-above (yaw 45 deg, pitch 30 deg).
    private static final double YAW = Math.toRadians(45.0);
    private static final double PITCH = Math.toRadians(30.0);
    private static final Vec3 CAM_DIR = new Vec3(
            -Math.cos(PITCH) * Math.sin(YAW),
            Math.sin(PITCH),
            Math.cos(PITCH) * Math.cos(YAW)
    ).normalize();
    private static final Vec3 CAM_RIGHT = new Vec3(0, 1, 0).cross(CAM_DIR).normalize();
    private static final Vec3 CAM_UP = CAM_DIR.cross(CAM_RIGHT).normalize();

    // Directional light matching standard isometric Minecraft renders.
    private static final Vec3 LIGHT_DIR = new Vec3(-0.35, 0.85, 0.40).normalize();

    record Vec3(double x, double y, double z) {
        Vec3 add(Vec3 o) { return new Vec3(x + o.x, y + o.y, z + o.z); }
        Vec3 sub(Vec3 o) { return new Vec3(x - o.x, y - o.y, z - o.z); }
        Vec3 mul(double s) { return new Vec3(x * s, y * s, z * s); }
        double dot(Vec3 o) { return x * o.x + y * o.y + z * o.z; }
        Vec3 cross(Vec3 o) {
            return new Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x);
        }
        Vec3 normalize() {
            double len = Math.sqrt(x * x + y * y + z * z);
            return len < 1e-12 ? new Vec3(0, 1, 0) : new Vec3(x / len, y / len, z / len);
        }
        Vec3 rotX(double rad) {
            double c = Math.cos(rad), s = Math.sin(rad);
            return new Vec3(x, y * c - z * s, y * s + z * c);
        }
        Vec3 rotY(double rad) {
            double c = Math.cos(rad), s = Math.sin(rad);
            return new Vec3(x * c + z * s, y, -x * s + z * c);
        }
        Vec3 rotZ(double rad) {
            double c = Math.cos(rad), s = Math.sin(rad);
            return new Vec3(x * c - y * s, x * s + y * c, z);
        }
    }

    record Vertex(Vec3 pos, double u, double v) {}

    record Triangle(Vertex a, Vertex b, Vertex c, BufferedImage tex, double shade, int tint) {}

    record MobSpec(
            String outputRelativePath,
            String entityType,
            String helmet,
            String chestplate,
            String leggings,
            String boots,
            String trimMaterial,
            String trimPattern,
            String mainHand
    ) {}

    private static final List<MobSpec> SPECS = List.of(
            // Base entity image for STRAY
            new MobSpec("stray.png", "STRAY", null, null, null, null, null, null, null),

            // Mobs with held weapons and/or armor in 40_filebase/40.features.mob/
            new MobSpec("id/arneria_nightbone.png", "SKELETON",
                    null, null, null, null, null, null, "STONE_SWORD"),
            new MobSpec("id/arneria_wall_archer.png", "SKELETON",
                    null, null, null, null, null, null, "BOW"),
            new MobSpec("id/moss_tomb_elite_stalker.png", "STRAY",
                    null, "CHAINMAIL_CHESTPLATE", null, "IRON_BOOTS", "EMERALD", "WILD", "BOW"),
            new MobSpec("id/moss_tomb_elite_warden.png", "WITHER_SKELETON",
                    "MOSS_BLOCK", "CHAINMAIL_CHESTPLATE", "IRON_LEGGINGS", "IRON_BOOTS", "EMERALD", "WILD", "NETHERITE_SWORD"),
            new MobSpec("id/moss_tomb_moss_rusher.png", "HUSK",
                    "MOSS_BLOCK", "LEATHER_CHESTPLATE", null, null, "EMERALD", "WILD", null),
            new MobSpec("id/moss_tomb_ruin_archer.png", "SKELETON",
                    null, null, null, null, null, null, "BOW"),
            new MobSpec("id/moss_tomb_ruin_guard.png", "SKELETON",
                    null, null, null, null, null, null, "IRON_SWORD")
    );

    public static void main(String[] args) throws Exception {
        Path jarPath = args.length >= 1
                ? Path.of(args[0])
                : Path.of(System.getProperty("user.home"), ".gradle", "caches", "fabric-loom", "26.3", "minecraft-client.jar");
        Path outRoot = args.length >= 2
                ? Path.of(args[1])
                : Path.of("30_web", "AstralRecordWeb", "AstralRecordWeb", "wwwroot", "images", "mobs");

        if (!Files.isRegularFile(jarPath)) {
            throw new IllegalStateException("Minecraft client JAR not found: " + jarPath);
        }

        try (ZipFile zip = new ZipFile(jarPath.toFile())) {
            AssetLoader assets = new AssetLoader(zip);
            for (MobSpec spec : SPECS) {
                BufferedImage img = renderMob(spec, assets);
                Path outFile = outRoot.resolve(spec.outputRelativePath());
                Files.createDirectories(outFile.getParent());
                ImageIO.write(img, "PNG", outFile.toFile());
                System.out.println("Rendered: " + outFile);
            }
        }
    }

    private static final class AssetLoader {
        private final ZipFile zip;
        private final Map<String, BufferedImage> cache = new HashMap<>();

        AssetLoader(ZipFile zip) {
            this.zip = zip;
        }

        BufferedImage load(String path) throws IOException {
            BufferedImage cached = cache.get(path);
            if (cached != null) return cached;
            ZipEntry entry = zip.getEntry(path);
            if (entry == null) {
                throw new IOException("Missing asset in client JAR: " + path);
            }
            try (InputStream in = zip.getInputStream(entry)) {
                BufferedImage src = ImageIO.read(in);
                BufferedImage argb = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
                argb.getGraphics().drawImage(src, 0, 0, null);
                cache.put(path, argb);
                return argb;
            }
        }

        BufferedImage loadArmorWithTrim(String material, String layer, String trimMaterial, String trimPattern) throws IOException {
            String key = "armor:" + material + ":" + layer + ":" + trimMaterial + ":" + trimPattern;
            BufferedImage cached = cache.get(key);
            if (cached != null) return cached;

            String folder = layer.equals("leggings") ? "humanoid_leggings" : "humanoid";
            BufferedImage base = load("assets/minecraft/textures/entity/equipment/" + folder + "/" + material + ".png");
            BufferedImage composed = new BufferedImage(base.getWidth(), base.getHeight(), BufferedImage.TYPE_INT_ARGB);

            boolean isLeather = material.equals("leather");
            for (int y = 0; y < base.getHeight(); y++) {
                for (int x = 0; x < base.getWidth(); x++) {
                    int argb = base.getRGB(x, y);
                    if (isLeather && ((argb >>> 24) > 0)) {
                        argb = multiplyColor(argb, LEATHER_DEFAULT_COLOR);
                    }
                    composed.setRGB(x, y, argb);
                }
            }

            if (isLeather) {
                String overlayPath = "assets/minecraft/textures/entity/equipment/" + folder + "/leather_overlay.png";
                if (zip.getEntry(overlayPath) != null) {
                    BufferedImage overlay = load(overlayPath);
                    compositeOnto(composed, overlay);
                }
            }

            if (trimMaterial != null && trimPattern != null) {
                BufferedImage trimMask = load("assets/minecraft/textures/trims/entity/" + folder + "/" + trimPattern.toLowerCase() + ".png");
                BufferedImage basePalette = load("assets/minecraft/textures/palettes/trim_base.png");
                BufferedImage matPalette = load("assets/minecraft/textures/palettes/trim/" + trimMaterial.toLowerCase() + ".png");
                Map<Integer, Integer> colorMap = buildPaletteMap(basePalette, matPalette);
                for (int y = 0; y < Math.min(composed.getHeight(), trimMask.getHeight()); y++) {
                    for (int x = 0; x < Math.min(composed.getWidth(), trimMask.getWidth()); x++) {
                        int argb = trimMask.getRGB(x, y);
                        int a = (argb >>> 24) & 0xFF;
                        if (a == 0) continue;
                        int rgb = argb & 0xFFFFFF;
                        int mapped = colorMap.getOrDefault(rgb, rgb);
                        int trimPixel = (a << 24) | mapped;
                        composed.setRGB(x, y, alphaOver(trimPixel, composed.getRGB(x, y)));
                    }
                }
            }

            cache.put(key, composed);
            return composed;
        }

        private static Map<Integer, Integer> buildPaletteMap(BufferedImage base, BufferedImage target) {
            Map<Integer, Integer> map = new HashMap<>();
            int w = Math.min(base.getWidth(), target.getWidth());
            int h = Math.min(base.getHeight(), target.getHeight());
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int b = base.getRGB(x, y);
                    int t = target.getRGB(x, y);
                    if (((b >>> 24) & 0xFF) > 0 && ((t >>> 24) & 0xFF) > 0) {
                        map.put(b & 0xFFFFFF, t & 0xFFFFFF);
                    }
                }
            }
            return map;
        }

        private static void compositeOnto(BufferedImage dst, BufferedImage src) {
            int w = Math.min(dst.getWidth(), src.getWidth());
            int h = Math.min(dst.getHeight(), src.getHeight());
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int s = src.getRGB(x, y);
                    if (((s >>> 24) & 0xFF) > 0) {
                        dst.setRGB(x, y, alphaOver(s, dst.getRGB(x, y)));
                    }
                }
            }
        }
    }

    private static BufferedImage renderMob(MobSpec spec, AssetLoader assets) throws IOException {
        List<Triangle> triangles = new ArrayList<>();
        boolean isSkeleton = spec.entityType().equals("SKELETON")
                || spec.entityType().equals("STRAY")
                || spec.entityType().equals("WITHER_SKELETON");
        boolean isHusk = spec.entityType().equals("HUSK");

        BufferedImage bodyTex = switch (spec.entityType()) {
            case "SKELETON" -> assets.load("assets/minecraft/textures/entity/skeleton/skeleton.png");
            case "STRAY" -> assets.load("assets/minecraft/textures/entity/skeleton/stray.png");
            case "WITHER_SKELETON" -> assets.load("assets/minecraft/textures/entity/skeleton/wither_skeleton.png");
            case "HUSK" -> assets.load("assets/minecraft/textures/entity/zombie/husk.png");
            default -> throw new IllegalArgumentException("Unsupported entityType: " + spec.entityType());
        };

        // Right arm pose when holding a weapon: slight forward pitch so weapon reads clearly.
        double rightArmPitch = 0.0;
        if (spec.mainHand() != null) {
            rightArmPitch = spec.mainHand().equals("BOW") ? Math.toRadians(-72.0) : Math.toRadians(-34.0);
        }
        double leftArmPitch = (spec.mainHand() != null && spec.mainHand().equals("BOW"))
                ? Math.toRadians(-68.0) : 0.0;
        double leftArmYaw = (spec.mainHand() != null && spec.mainHand().equals("BOW"))
                ? Math.toRadians(-18.0) : 0.0;

        // 1. Base humanoid body
        addHumanoidBox(triangles, bodyTex, -4, 24, -4, 8, 8, 8, 0, 0, 0.0, false, null, 0, 0); // head
        if (isHusk) {
            addHumanoidBox(triangles, bodyTex, -4, 24, -4, 8, 8, 8, 32, 0, 0.5, false, null, 0, 0); // hat
        }
        addHumanoidBox(triangles, bodyTex, -4, 12, -2, 8, 12, 4, 16, 16, 0.0, false, null, 0, 0); // torso

        if (isSkeleton) {
            // Skeleton thin limbs (2x12x2)
            Vec3 rPivot = new Vec3(-5, 22, 0);
            Vec3 lPivot = new Vec3(5, 22, 0);
            addHumanoidBox(triangles, bodyTex, -6, 12, -1, 2, 12, 2, 40, 16, 0.0, false, rPivot, rightArmPitch, 0);
            addHumanoidBox(triangles, bodyTex, 4, 12, -1, 2, 12, 2, 40, 16, 0.0, true, lPivot, leftArmPitch, leftArmYaw);
            addHumanoidBox(triangles, bodyTex, -3, 0, -1, 2, 12, 2, 0, 16, 0.0, false, null, 0, 0);
            addHumanoidBox(triangles, bodyTex, 1, 0, -1, 2, 12, 2, 0, 16, 0.0, true, null, 0, 0);
        } else {
            // Zombie / Husk standard limbs (4x12x4)
            Vec3 rPivot = new Vec3(-6, 22, 0);
            Vec3 lPivot = new Vec3(6, 22, 0);
            addHumanoidBox(triangles, bodyTex, -8, 12, -2, 4, 12, 4, 40, 16, 0.0, false, rPivot, rightArmPitch, 0);
            addHumanoidBox(triangles, bodyTex, 4, 12, -2, 4, 12, 4, 40, 16, 0.0, true, lPivot, leftArmPitch, leftArmYaw);
            addHumanoidBox(triangles, bodyTex, -4, 0, -2, 4, 12, 4, 0, 16, 0.0, false, null, 0, 0);
            addHumanoidBox(triangles, bodyTex, 0, 0, -2, 4, 12, 4, 0, 16, 0.0, true, null, 0, 0);
        }

        // 2. Stray tattered clothing overlay
        if (spec.entityType().equals("STRAY")) {
            BufferedImage strayOverlay = assets.load("assets/minecraft/textures/entity/skeleton/stray_overlay.png");
            Vec3 rPivot = new Vec3(-6, 22, 0);
            Vec3 lPivot = new Vec3(6, 22, 0);
            addHumanoidBox(triangles, strayOverlay, -4, 24, -4, 8, 8, 8, 0, 0, 0.25, false, null, 0, 0);
            addHumanoidBox(triangles, strayOverlay, -4, 12, -2, 8, 12, 4, 16, 16, 0.25, false, null, 0, 0);
            addHumanoidBox(triangles, strayOverlay, -8, 12, -2, 4, 12, 4, 40, 16, 0.25, false, rPivot, rightArmPitch, 0);
            addHumanoidBox(triangles, strayOverlay, 4, 12, -2, 4, 12, 4, 40, 16, 0.25, true, lPivot, leftArmPitch, leftArmYaw);
            addHumanoidBox(triangles, strayOverlay, -4, 0, -2, 4, 12, 4, 0, 16, 0.25, false, null, 0, 0);
            addHumanoidBox(triangles, strayOverlay, 0, 0, -2, 4, 12, 4, 0, 16, 0.25, true, null, 0, 0);
        }

        // 3. Helmet (block or armor)
        if (spec.helmet() != null) {
            String armorMat = armorMaterialOf(spec.helmet());
            if (armorMat != null) {
                BufferedImage armorTex = assets.loadArmorWithTrim(armorMat, "main", spec.trimMaterial(), spec.trimPattern());
                addHumanoidBox(triangles, armorTex, -4, 24, -4, 8, 8, 8, 0, 0, 1.0, false, null, 0, 0);
            } else {
                // Block helmet (e.g. MOSS_BLOCK)
                BufferedImage blockTex = assets.load("assets/minecraft/textures/block/" + spec.helmet().toLowerCase() + ".png");
                addFullBlockBox(triangles, blockTex, -4.6, 23.6, -4.6, 9.2, 9.2, 9.2);
            }
        }

        // 4. Chestplate
        if (spec.chestplate() != null) {
            String armorMat = armorMaterialOf(spec.chestplate());
            if (armorMat != null) {
                BufferedImage armorTex = assets.loadArmorWithTrim(armorMat, "main", spec.trimMaterial(), spec.trimPattern());
                Vec3 rPivot = new Vec3(-6, 22, 0);
                Vec3 lPivot = new Vec3(6, 22, 0);
                addHumanoidBox(triangles, armorTex, -4, 12, -2, 8, 12, 4, 16, 16, 1.0, false, null, 0, 0);
                addHumanoidBox(triangles, armorTex, -8, 12, -2, 4, 12, 4, 40, 16, 1.0, false, rPivot, rightArmPitch, 0);
                addHumanoidBox(triangles, armorTex, 4, 12, -2, 4, 12, 4, 40, 16, 1.0, true, lPivot, leftArmPitch, leftArmYaw);
            }
        }

        // 5. Leggings
        if (spec.leggings() != null) {
            String armorMat = armorMaterialOf(spec.leggings());
            if (armorMat != null) {
                BufferedImage armorTex = assets.loadArmorWithTrim(armorMat, "leggings", spec.trimMaterial(), spec.trimPattern());
                addHumanoidBox(triangles, armorTex, -4, 12, -2, 8, 12, 4, 16, 16, 0.5, false, null, 0, 0);
                addHumanoidBox(triangles, armorTex, -4, 0, -2, 4, 12, 4, 0, 16, 0.5, false, null, 0, 0);
                addHumanoidBox(triangles, armorTex, 0, 0, -2, 4, 12, 4, 0, 16, 0.5, true, null, 0, 0);
            }
        }

        // 6. Boots
        if (spec.boots() != null) {
            String armorMat = armorMaterialOf(spec.boots());
            if (armorMat != null) {
                BufferedImage armorTex = assets.loadArmorWithTrim(armorMat, "main", spec.trimMaterial(), spec.trimPattern());
                addHumanoidBox(triangles, armorTex, -4, 0, -2, 4, 12, 4, 0, 16, 1.0, false, null, 0, 0);
                addHumanoidBox(triangles, armorTex, 0, 0, -2, 4, 12, 4, 0, 16, 1.0, true, null, 0, 0);
            }
        }

        // 7. Held item in main hand (3D extruded voxel mesh attached to right hand)
        if (spec.mainHand() != null) {
            BufferedImage itemTex = assets.load("assets/minecraft/textures/item/" + spec.mainHand().toLowerCase() + ".png");
            Vec3 rPivot = isSkeleton ? new Vec3(-5, 22, 0) : new Vec3(-6, 22, 0);
            Vec3 handLocalOffset = new Vec3(0, -9.2, 0.4); // near bottom of arm
            addHeldItem(triangles, itemTex, spec.mainHand(), rPivot, handLocalOffset, rightArmPitch);
        }

        return rasterize(triangles);
    }

    private static String armorMaterialOf(String item) {
        if (item == null) return null;
        for (String suffix : List.of("_HELMET", "_CHESTPLATE", "_LEGGINGS", "_BOOTS")) {
            if (item.endsWith(suffix)) {
                return item.substring(0, item.length() - suffix.length()).toLowerCase();
            }
        }
        return null;
    }

    /**
     * Adds a Minecraft box with standard net UV layout.
     * Coordinates are in model pixels (Y up, +Z front, -X entity-right).
     */
    private static void addHumanoidBox(
            List<Triangle> out,
            BufferedImage tex,
            double x0, double y0, double z0,
            int w, int h, int d,
            int u, int v,
            double inflate,
            boolean mirror,
            Vec3 pivot,
            double rotX,
            double rotY
    ) {
        double minX = x0 - inflate, maxX = x0 + w + inflate;
        double minY = y0 - inflate, maxY = y0 + h + inflate;
        double minZ = z0 - inflate, maxZ = z0 + d + inflate;

        // 8 corners
        Vec3 v000 = transform(new Vec3(minX, minY, minZ), pivot, rotX, rotY);
        Vec3 v100 = transform(new Vec3(maxX, minY, minZ), pivot, rotX, rotY);
        Vec3 v110 = transform(new Vec3(maxX, maxY, minZ), pivot, rotX, rotY);
        Vec3 v010 = transform(new Vec3(minX, maxY, minZ), pivot, rotX, rotY);
        Vec3 v001 = transform(new Vec3(minX, minY, maxZ), pivot, rotX, rotY);
        Vec3 v101 = transform(new Vec3(maxX, minY, maxZ), pivot, rotX, rotY);
        Vec3 v111 = transform(new Vec3(maxX, maxY, maxZ), pivot, rotX, rotY);
        Vec3 v011 = transform(new Vec3(minX, maxY, maxZ), pivot, rotX, rotY);

        double tw = tex.getWidth();
        double th = tex.getHeight();

        // Standard Minecraft box UV regions:
        // Top (+Y):    [u+d, v] to [u+d+w, v+d]
        // Bottom (-Y): [u+d+w, v] to [u+d+2w, v+d]
        // Right (-X):  [u, v+d] to [u+d, v+d+h]
        // Front (+Z):  [u+d, v+d] to [u+d+w, v+d+h]
        // Left (+X):   [u+d+w, v+d] to [u+2d+w, v+d+h]
        // Back (-Z):   [u+2d+w, v+d] to [u+2d+2w, v+d+h]

        if (!mirror) {
            // Front (+Z): top-left is (-X, +Y, +Z)=v011, top-right is (+X, +Y, +Z)=v111
            addQuad(out, tex, v011, v111, v101, v001, (u + d) / tw, (v + d) / th, (u + d + w) / tw, (v + d + h) / th);
            // Back (-Z): top-left is (+X, +Y, -Z)=v110, top-right is (-X, +Y, -Z)=v010
            addQuad(out, tex, v110, v010, v000, v100, (u + 2 * d + w) / tw, (v + d) / th, (u + 2 * d + 2 * w) / tw, (v + d + h) / th);
            // Right (-X): top-left is (-X, +Y, -Z)=v010, top-right is (-X, +Y, +Z)=v011
            addQuad(out, tex, v010, v011, v001, v000, u / tw, (v + d) / th, (u + d) / tw, (v + d + h) / th);
            // Left (+X): top-left is (+X, +Y, +Z)=v111, top-right is (+X, +Y, -Z)=v110
            addQuad(out, tex, v111, v110, v100, v101, (u + d + w) / tw, (v + d) / th, (u + 2 * d + w) / tw, (v + d + h) / th);
            // Top (+Y): top-left is (-X, +Y, -Z)=v010, bottom-right is (+X, +Y, +Z)=v111
            addQuad(out, tex, v010, v110, v111, v011, (u + d) / tw, v / th, (u + d + w) / tw, (v + d) / th);
            // Bottom (-Y): top-left is (-X, -Y, +Z)=v001, bottom-right is (+X, -Y, -Z)=v100
            addQuad(out, tex, v001, v101, v100, v000, (u + d + w) / tw, v / th, (u + d + 2 * w) / tw, (v + d) / th);
        } else {
            // Mirrored horizontally for left limb
            addQuad(out, tex, v011, v111, v101, v001, (u + d + w) / tw, (v + d) / th, (u + d) / tw, (v + d + h) / th);
            addQuad(out, tex, v110, v010, v000, v100, (u + 2 * d + 2 * w) / tw, (v + d) / th, (u + 2 * d + w) / tw, (v + d + h) / th);
            addQuad(out, tex, v010, v011, v001, v000, (u + 2 * d + w) / tw, (v + d) / th, (u + d + w) / tw, (v + d + h) / th);
            addQuad(out, tex, v111, v110, v100, v101, (u + d) / tw, (v + d) / th, u / tw, (v + d + h) / th);
            addQuad(out, tex, v010, v110, v111, v011, (u + d + w) / tw, v / th, (u + d) / tw, (v + d) / th);
            addQuad(out, tex, v001, v101, v100, v000, (u + d + 2 * w) / tw, v / th, (u + d + w) / tw, (v + d) / th);
        }
    }

    private static void addFullBlockBox(
            List<Triangle> out,
            BufferedImage tex,
            double x0, double y0, double z0,
            double w, double h, double d
    ) {
        Vec3 v000 = new Vec3(x0, y0, z0);
        Vec3 v100 = new Vec3(x0 + w, y0, z0);
        Vec3 v110 = new Vec3(x0 + w, y0 + h, z0);
        Vec3 v010 = new Vec3(x0, y0 + h, z0);
        Vec3 v001 = new Vec3(x0, y0, z0 + d);
        Vec3 v101 = new Vec3(x0 + w, y0, z0 + d);
        Vec3 v111 = new Vec3(x0 + w, y0 + h, z0 + d);
        Vec3 v011 = new Vec3(x0, y0 + h, z0 + d);

        addQuad(out, tex, v011, v111, v101, v001, 0, 0, 1, 1);
        addQuad(out, tex, v110, v010, v000, v100, 0, 0, 1, 1);
        addQuad(out, tex, v010, v011, v001, v000, 0, 0, 1, 1);
        addQuad(out, tex, v111, v110, v100, v101, 0, 0, 1, 1);
        addQuad(out, tex, v010, v110, v111, v011, 0, 0, 1, 1);
        addQuad(out, tex, v001, v101, v100, v000, 0, 0, 1, 1);
    }

    /**
     * Extrudes a 16x16 item texture into a 3D voxel mesh and attaches it to the right hand.
     * In item texture coordinates: px in [0..15] left->right, py in [0..15] top->bottom.
     * For swords: grip is bottom-left (px~2, py~13), tip is top-right (px~14, py~1).
     * For bows:   grip is center-right-ish (px~9, py~8), string on bottom-left, limb facing top-right.
     */
    private static void addHeldItem(
            List<Triangle> out,
            BufferedImage itemTex,
            String itemName,
            Vec3 armPivot,
            Vec3 handLocalOffset,
            double armPitch
    ) {
        int iw = itemTex.getWidth();
        int ih = itemTex.getHeight();
        boolean isBow = itemName.equals("BOW");

        // Item local unit size in model pixels (16px item * scale -> ~13.5 model pixels long)
        double scale = isBow ? 0.90 : 0.85;
        double thickness = 1.0 * scale;

        // Grip point in item pixel space (x right, y up from bottom)
        double gripX = isBow ? 8.0 : 3.0;
        double gripY = isBow ? 8.0 : 3.0;

        // Orient item in the YZ plane:
        // For sword: texture diagonal (+X,+Y) points (+Z,+Y). Rotate slightly so blade aims forward-up.
        // For bow:   bow.png has wooden arc at (-X,+Y) and string at (+X,-Y), so mirror lx -> -Z
        //            so the arc faces (+Z,+Y) and rotate +45 deg around X to stand vertically facing +Z.
        double itemRotX = isBow ? Math.toRadians(45.0) : Math.toRadians(14.0);
        Vec3 extraOffset = isBow ? new Vec3(0.4, -0.5, 2.2) : new Vec3(0.0, 0.2, 2.0);

        for (int py = 0; py < ih; py++) {
            for (int px = 0; px < iw; px++) {
                int argb = itemTex.getRGB(px, py);
                if (((argb >>> 24) & 0xFF) < 128) continue;

                // Convert image pixel (px, py) to Y-up coordinates
                double lx0 = (px - gripX) * scale;
                double lx1 = (px + 1 - gripX) * scale;
                double ly0 = ((ih - 1 - py) - gripY) * scale;
                double ly1 = ((ih - py) - gripY) * scale;

                // Map to local 3D before arm rotation: X = thickness, Y = ly, Z = (isBow ? -lx : lx)
                double x0 = -thickness * 0.5, x1 = thickness * 0.5;
                double y0 = ly0, y1 = ly1;
                double z0 = isBow ? -lx1 : lx0;
                double z1 = isBow ? -lx0 : lx1;

                double u0 = (px + 0.05) / iw, u1 = (px + 0.95) / iw;
                double v0 = (py + 0.05) / ih, v1 = (py + 0.95) / ih;

                Vec3 p000 = transformItem(new Vec3(x0, y0, z0), itemRotX, extraOffset, handLocalOffset, armPivot, armPitch);
                Vec3 p100 = transformItem(new Vec3(x1, y0, z0), itemRotX, extraOffset, handLocalOffset, armPivot, armPitch);
                Vec3 p110 = transformItem(new Vec3(x1, y1, z0), itemRotX, extraOffset, handLocalOffset, armPivot, armPitch);
                Vec3 p010 = transformItem(new Vec3(x0, y1, z0), itemRotX, extraOffset, handLocalOffset, armPivot, armPitch);
                Vec3 p001 = transformItem(new Vec3(x0, y0, z1), itemRotX, extraOffset, handLocalOffset, armPivot, armPitch);
                Vec3 p101 = transformItem(new Vec3(x1, y0, z1), itemRotX, extraOffset, handLocalOffset, armPivot, armPitch);
                Vec3 p111 = transformItem(new Vec3(x1, y1, z1), itemRotX, extraOffset, handLocalOffset, armPivot, armPitch);
                Vec3 p011 = transformItem(new Vec3(x0, y1, z1), itemRotX, extraOffset, handLocalOffset, armPivot, armPitch);

                // Two main side faces (-X and +X)
                addQuad(out, itemTex, p010, p011, p001, p000, u0, v0, u1, v1);
                addQuad(out, itemTex, p111, p110, p100, p101, u0, v0, u1, v1);

                // Extruded perimeter faces only where neighbor is transparent
                if (isTransparent(itemTex, px, py - 1)) { // top (+Y)
                    addQuad(out, itemTex, p010, p110, p111, p011, u0, v0, u1, v1);
                }
                if (isTransparent(itemTex, px, py + 1)) { // bottom (-Y)
                    addQuad(out, itemTex, p001, p101, p100, p000, u0, v0, u1, v1);
                }
                int frontNeighborPx = isBow ? px - 1 : px + 1;
                int backNeighborPx = isBow ? px + 1 : px - 1;
                if (isTransparent(itemTex, frontNeighborPx, py)) { // front (+Z)
                    addQuad(out, itemTex, p011, p111, p101, p001, u0, v0, u1, v1);
                }
                if (isTransparent(itemTex, backNeighborPx, py)) { // back (-Z)
                    addQuad(out, itemTex, p110, p010, p000, p100, u0, v0, u1, v1);
                }
            }
        }
    }

    private static boolean isTransparent(BufferedImage img, int x, int y) {
        if (x < 0 || y < 0 || x >= img.getWidth() || y >= img.getHeight()) return true;
        return ((img.getRGB(x, y) >>> 24) & 0xFF) < 128;
    }

    private static Vec3 transformItem(
            Vec3 p,
            double itemRotX,
            Vec3 extraOffset,
            Vec3 handLocalOffset,
            Vec3 armPivot,
            double armPitch
    ) {
        // Rotate item in YZ plane, place at hand, then rotate with arm around armPivot
        Vec3 q = p.rotX(itemRotX).add(extraOffset).add(handLocalOffset);
        return q.rotX(armPitch).add(armPivot);
    }

    private static Vec3 transform(Vec3 p, Vec3 pivot, double rotX, double rotY) {
        if (pivot == null || (rotX == 0.0 && rotY == 0.0)) return p;
        Vec3 q = p.sub(pivot);
        if (rotX != 0.0) q = q.rotX(rotX);
        if (rotY != 0.0) q = q.rotY(rotY);
        return q.add(pivot);
    }

    private static void addQuad(
            List<Triangle> out,
            BufferedImage tex,
            Vec3 tl, Vec3 tr, Vec3 br, Vec3 bl,
            double u0, double v0, double u1, double v1
    ) {
        Vec3 normal = tr.sub(tl).cross(bl.sub(tl)).normalize();
        // Minecraft-like diffuse shading (bright top, medium front, darker side)
        double ndl = normal.dot(LIGHT_DIR);
        double shade = 0.62 + 0.38 * Math.max(0.0, (ndl + 0.35) / 1.35);
        shade = Math.min(1.0, Math.max(0.48, shade));

        Vertex vTL = new Vertex(tl, u0, v0);
        Vertex vTR = new Vertex(tr, u1, v0);
        Vertex vBR = new Vertex(br, u1, v1);
        Vertex vBL = new Vertex(bl, u0, v1);
        out.add(new Triangle(vTL, vTR, vBR, tex, shade, 0xFFFFFF));
        out.add(new Triangle(vTL, vBR, vBL, tex, shade, 0xFFFFFF));
    }

    private static BufferedImage rasterize(List<Triangle> triangles) {
        // Project all vertices to camera space to compute tight bounding box
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        for (Triangle t : triangles) {
            for (Vertex v : new Vertex[]{t.a(), t.b(), t.c()}) {
                double sx = v.pos().dot(CAM_RIGHT);
                double sy = v.pos().dot(CAM_UP);
                if (sx < minX) minX = sx;
                if (sx > maxX) maxX = sx;
                if (sy < minY) minY = sy;
                if (sy > maxY) maxY = sy;
            }
        }

        double spanX = Math.max(1e-6, maxX - minX);
        double spanY = Math.max(1e-6, maxY - minY);
        double usable = IMAGE_SIZE - 2.0 * MARGIN;
        double scale = Math.min(usable / spanX, usable / spanY);
        double cx = (minX + maxX) * 0.5;
        double cy = (minY + maxY) * 0.5;

        BufferedImage out = new BufferedImage(IMAGE_SIZE, IMAGE_SIZE, BufferedImage.TYPE_INT_ARGB);
        double[] zbuf = new double[IMAGE_SIZE * IMAGE_SIZE];
        Arrays.fill(zbuf, Double.NEGATIVE_INFINITY);

        for (Triangle tri : triangles) {
            double ax = (tri.a().pos().dot(CAM_RIGHT) - cx) * scale + IMAGE_SIZE * 0.5;
            double ay = -(tri.a().pos().dot(CAM_UP) - cy) * scale + IMAGE_SIZE * 0.5;
            double az = tri.a().pos().dot(CAM_DIR);

            double bx = (tri.b().pos().dot(CAM_RIGHT) - cx) * scale + IMAGE_SIZE * 0.5;
            double by = -(tri.b().pos().dot(CAM_UP) - cy) * scale + IMAGE_SIZE * 0.5;
            double bz = tri.b().pos().dot(CAM_DIR);

            double gx = (tri.c().pos().dot(CAM_RIGHT) - cx) * scale + IMAGE_SIZE * 0.5;
            double gy = -(tri.c().pos().dot(CAM_UP) - cy) * scale + IMAGE_SIZE * 0.5;
            double gz = tri.c().pos().dot(CAM_DIR);

            double area = edge(ax, ay, bx, by, gx, gy);
            if (Math.abs(area) < 1e-6) continue;

            int xMin = Math.max(0, (int) Math.floor(Math.min(ax, Math.min(bx, gx))));
            int xMax = Math.min(IMAGE_SIZE - 1, (int) Math.ceil(Math.max(ax, Math.max(bx, gx))));
            int yMin = Math.max(0, (int) Math.floor(Math.min(ay, Math.min(by, gy))));
            int yMax = Math.min(IMAGE_SIZE - 1, (int) Math.ceil(Math.max(ay, Math.max(by, gy))));

            BufferedImage tex = tri.tex();
            int tw = tex.getWidth();
            int th = tex.getHeight();
            double shade = tri.shade();

            for (int y = yMin; y <= yMax; y++) {
                double py = y + 0.5;
                for (int x = xMin; x <= xMax; x++) {
                    double px = x + 0.5;
                    double w0 = edge(bx, by, gx, gy, px, py) / area;
                    double w1 = edge(gx, gy, ax, ay, px, py) / area;
                    double w2 = 1.0 - w0 - w1;
                    if (w0 < -1e-6 || w1 < -1e-6 || w2 < -1e-6) continue;

                    double z = w0 * az + w1 * bz + w2 * gz;
                    int idx = y * IMAGE_SIZE + x;
                    if (z <= zbuf[idx]) continue;

                    double u = w0 * tri.a().u() + w1 * tri.b().u() + w2 * tri.c().u();
                    double v = w0 * tri.a().v() + w1 * tri.b().v() + w2 * tri.c().v();
                    int tx = clamp((int) Math.floor(u * tw), 0, tw - 1);
                    int ty = clamp((int) Math.floor(v * th), 0, th - 1);
                    int argb = tex.getRGB(tx, ty);
                    int a = (argb >>> 24) & 0xFF;
                    if (a < 16) continue;

                    int r = clamp((int) Math.round(((argb >>> 16) & 0xFF) * shade), 0, 255);
                    int g = clamp((int) Math.round(((argb >>> 8) & 0xFF) * shade), 0, 255);
                    int b = clamp((int) Math.round((argb & 0xFF) * shade), 0, 255);

                    int shaded = (a << 24) | (r << 16) | (g << 8) | b;
                    if (a >= 250) {
                        zbuf[idx] = z;
                        out.setRGB(x, y, shaded);
                    } else {
                        out.setRGB(x, y, alphaOver(shaded, out.getRGB(x, y)));
                    }
                }
            }
        }
        return out;
    }

    private static double edge(double ax, double ay, double bx, double by, double px, double py) {
        return (px - ax) * (by - ay) - (py - ay) * (bx - ax);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static int multiplyColor(int argb, int tintRgb) {
        int a = (argb >>> 24) & 0xFF;
        int r = (((argb >>> 16) & 0xFF) * ((tintRgb >>> 16) & 0xFF)) / 255;
        int g = (((argb >>> 8) & 0xFF) * ((tintRgb >>> 8) & 0xFF)) / 255;
        int b = ((argb & 0xFF) * (tintRgb & 0xFF)) / 255;
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int alphaOver(int src, int dst) {
        int sa = (src >>> 24) & 0xFF;
        if (sa == 0) return dst;
        if (sa == 255) return src;
        int da = (dst >>> 24) & 0xFF;
        int invSa = 255 - sa;
        int outA = sa + (da * invSa) / 255;
        if (outA == 0) return 0;
        int sr = (src >>> 16) & 0xFF, sg = (src >>> 8) & 0xFF, sb = src & 0xFF;
        int dr = (dst >>> 16) & 0xFF, dg = (dst >>> 8) & 0xFF, db = dst & 0xFF;
        int r = (sr * sa + dr * da * invSa / 255) / outA;
        int g = (sg * sa + dg * da * invSa / 255) / outA;
        int b = (sb * sa + db * da * invSa / 255) / outA;
        return (outA << 24) | (clamp(r, 0, 255) << 16) | (clamp(g, 0, 255) << 8) | clamp(b, 0, 255);
    }
}
