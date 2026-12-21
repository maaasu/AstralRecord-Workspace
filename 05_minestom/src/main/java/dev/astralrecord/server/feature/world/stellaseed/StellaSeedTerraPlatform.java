package dev.astralrecord.server.feature.world.stellaseed;

import ca.solostudios.strata.Versions;
import ca.solostudios.strata.version.Version;
import com.dfsek.tectonic.api.TypeRegistry;
import com.dfsek.terra.AbstractPlatform;
import com.dfsek.terra.api.addon.BaseAddon;
import com.dfsek.terra.api.block.state.BlockState;
import com.dfsek.terra.api.config.ConfigPack;
import com.dfsek.terra.api.entity.EntityType;
import com.dfsek.terra.api.event.events.platform.PlatformInitializationEvent;
import com.dfsek.terra.api.handle.ItemHandle;
import com.dfsek.terra.api.handle.WorldHandle;
import com.dfsek.terra.api.world.biome.PlatformBiome;
import com.dfsek.terra.minestom.entity.MinestomEntityType;
import com.dfsek.terra.minestom.item.MinestomItemHandle;
import com.dfsek.terra.minestom.world.MinestomWorldHandle;
import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import net.kyori.adventure.key.Key;

/**
 * Minestom 26.3 向けに Terra の地形生成エンジンを初期化するプラットフォーム実装。
 * Terra 標準の Minestom アダプタは旧 BiomeEffects API を参照するため、
 * コアのパック読込・ノイズ生成・植生ステージだけを直接接続する。
 */
public final class StellaSeedTerraPlatform extends AbstractPlatform {
    private static final String DEFAULT_PACK_ID = "OVERWORLD";

    private final File dataFolder;
    private final WorldHandle worldHandle = new MinestomWorldHandle();
    private final ItemHandle itemHandle = new MinestomItemHandle();

    public StellaSeedTerraPlatform(Path dataFolder) {
        this.dataFolder = Objects.requireNonNull(dataFolder).toFile();
        load();
        getEventManager().callEvent(new PlatformInitializationEvent());
    }

    /** 標準の Overworld パック（なければ先頭の登録済みパック）を返す。 */
    public ConfigPack overworldPack() {
        return getConfigRegistry().getByID(DEFAULT_PACK_ID)
                .or(() -> getConfigRegistry().entries().stream().findFirst())
                .orElseThrow(() -> new IllegalStateException("Terra の設定パックを読み込めませんでした"));
    }

    @Override
    public void register(TypeRegistry registry) {
        super.register(registry);
        registry.registerLoader(PlatformBiome.class, (type, object, loader, depth) -> {
            Key key = Key.key((String) object);
            return (PlatformBiome) () -> key;
        });
        registry.registerLoader(EntityType.class, (type, object, loader, depth) ->
                new MinestomEntityType((String) object));
        registry.registerLoader(BlockState.class, (type, object, loader, depth) ->
                worldHandle.createBlockState((String) object));
    }

    @Override
    public boolean reload() {
        return true;
    }

    @Override
    public WorldHandle getWorldHandle() {
        return worldHandle;
    }

    @Override
    public ItemHandle getItemHandle() {
        return itemHandle;
    }

    @Override
    public String platformName() {
        return "AstralRecordMinestom";
    }

    @Override
    public File getDataFolder() {
        return dataFolder;
    }

    @Override
    protected Iterable<BaseAddon> platformAddon() {
        return List.of(new BaseAddon() {
            @Override
            public Version getVersion() {
                return Versions.getVersion(1, 0, 0);
            }

            @Override
            public String getID() {
                return "terra-minestom";
            }
        });
    }
}
