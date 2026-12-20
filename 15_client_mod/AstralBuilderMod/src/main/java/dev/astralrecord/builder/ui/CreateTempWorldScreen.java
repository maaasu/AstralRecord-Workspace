package dev.astralrecord.builder.ui;

import dev.astralrecord.builder.AstralBuilderClientMod;
import dev.astralrecord.builder.api.BuilderWebClient;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * バニラの「ワールド新規作成」画面に準拠した 3 タブ構成（基本 / ワールド / その他）の
 * Dev サーバー専用テンポラリワールド作成 GUI。
 * サーバー接続中のみ利用でき、エンティティスポーン系オプションは対象外としている。
 */
public final class CreateTempWorldScreen extends Screen {
    private static final int TAB_BASIC = 0;
    private static final int TAB_WORLD = 1;
    private static final int TAB_MORE = 2;

    private static final String[] GEN_TYPES = { "SUPERFLAT", "VOID", "NOISE", "CLONE" };
    private static final String[] GEN_LABELS = { "スーパーフラット", "ボイド（虚無）", "簡易ノイズ地形", "既存ワールドから複製" };

    private static final String[] DIMENSIONS = { "OVERWORLD", "THE_NETHER", "THE_END" };
    private static final String[] DIM_LABELS = { "オーバーワールド", "ネザー", "エンド" };

    private static final String[] FLAT_PRESETS = { "CLASSIC", "STONE", "SANDSTONE", "SNOWY", "GLASS_GRID", "CUSTOM" };
    private static final String[] FLAT_LABELS = { "クラシック草地", "石フラット", "砂岩フラット", "雪原フラット", "建築作業場グリッド", "カスタム層" };

    private static final int[] TIME_VALUES = { 6000, 1000, 12500, 18000 };
    private static final String[] TIME_LABELS = { "正午 (6000)", "朝 (1000)", "夕方 (12500)", "深夜 (18000)" };

    private static final String[] WEATHERS = { "CLEAR", "RAIN", "THUNDER" };
    private static final String[] WEATHER_LABELS = { "晴れ", "雨", "雷雨" };

    private final Screen parent;
    private int activeTab = TAB_BASIC;

    // 入力状態（タブ切替・リサイズでも保持）
    private String worldName = "新規作業ワールド";
    private String worldId = "";
    private String description = "";
    private boolean teleportCreator = true;

    private int genIndex = 0;
    private int dimIndex = 0;
    private int flatPresetIndex = 0;
    private String flatLayers = "minecraft:bedrock,2*minecraft:dirt,minecraft:grass_block";
    private String seedText = "";
    private int cloneSourceIndex = 0;

    private boolean daylightCycle = false;
    private int timeIndex = 0;
    private int weatherIndex = 0;
    private String spawnXText = "";
    private String spawnYText = "";
    private String spawnZText = "";

    private final List<BuilderWebClient.LoadedWorldChoice> loadedWorlds = new ArrayList<>();
    private boolean worldsLoaded;
    private boolean submitting;
    private String statusMessage;

    private EditBox nameBox;
    private EditBox idBox;
    private EditBox descBox;
    private EditBox flatLayersBox;
    private EditBox seedBox;
    private EditBox spawnXBox;
    private EditBox spawnYBox;
    private EditBox spawnZBox;

    public CreateTempWorldScreen(Screen parent) {
        super(Component.literal("新規テンポラリワールド作成"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        syncEditBoxesToState();
        clearWidgets();

        // サーバー接続時のみ許可（ローカルシングルプレイ時は即座に閉じる）
        if (minecraft == null || minecraft.hasSingleplayerServer() || minecraft.getCurrentServer() == null) {
            onClose();
            return;
        }

        if (!worldsLoaded) {
            worldsLoaded = true;
            loadServerWorldsAsync();
        }

        int panelW = Math.min(440, this.width - 28);
        int left = (this.width - panelW) / 2;
        int tabY = 28;
        int tabW = (panelW - 8) / 3;

        // 上部 3 タブ（バニラの「ゲーム / ワールド / その他」相当）
        addTabButton(left, tabY, tabW, "基本", TAB_BASIC);
        addTabButton(left + tabW + 4, tabY, tabW, "ワールド", TAB_WORLD);
        addTabButton(left + (tabW + 4) * 2, tabY, tabW, "その他", TAB_MORE);

        int contentX = left + 22;
        int contentW = panelW - 44;
        int contentY = 66;

        nameBox = idBox = descBox = flatLayersBox = seedBox = spawnXBox = spawnYBox = spawnZBox = null;

        if (activeTab == TAB_BASIC) {
            initBasicTab(contentX, contentY, contentW);
        } else if (activeTab == TAB_WORLD) {
            initWorldTab(contentX, contentY, contentW);
        } else {
            initMoreTab(contentX, contentY, contentW);
        }

        // 下部フッター（バニラ準拠：「ワールド新規作成」「キャンセル」）
        int footerY = this.height - 32;
        int btnW = 150;
        Button createBtn = addRenderableWidget(Button.builder(
                Component.literal(submitting ? "作成中..." : "ワールド新規作成"), b -> submitCreate())
                .bounds(this.width / 2 - btnW - 6, footerY, btnW, 20).build());
        createBtn.active = !submitting;

        Button cancelBtn = addRenderableWidget(Button.builder(
                Component.literal("キャンセル"), b -> onClose())
                .bounds(this.width / 2 + 6, footerY, btnW, 20).build());
        cancelBtn.active = !submitting;
    }

    private void addTabButton(int x, int y, int w, String label, int tabId) {
        String text = activeTab == tabId ? "▶ " + label : label;
        Button btn = addRenderableWidget(Button.builder(Component.literal(text), b -> {
            if (activeTab == tabId || submitting) return;
            syncEditBoxesToState();
            activeTab = tabId;
            init();
        }).bounds(x, y, w, 20).build());
        btn.active = !submitting;
    }

    private void initBasicTab(int x, int y, int w) {
        nameBox = new EditBox(this.font, x, y + 12, w, 20, Component.literal("ワールド名"));
        nameBox.setMaxLength(64);
        nameBox.setValue(worldName);
        nameBox.setResponder(v -> worldName = v);
        addRenderableWidget(nameBox);

        idBox = new EditBox(this.font, x, y + 52, w, 20, Component.literal("ワールド ID"));
        idBox.setMaxLength(40);
        idBox.setValue(worldId);
        idBox.setHint(Component.literal("空欄で自動生成 (temp_...)"));
        idBox.setResponder(v -> worldId = v);
        addRenderableWidget(idBox);

        descBox = new EditBox(this.font, x, y + 92, w, 20, Component.literal("説明"));
        descBox.setMaxLength(200);
        descBox.setValue(description);
        descBox.setHint(Component.literal("用途やメモ（任意）"));
        descBox.setResponder(v -> description = v);
        addRenderableWidget(descBox);

        Button tpBtn = addRenderableWidget(Button.builder(
                Component.literal("作成後に自動でテレポート: " + (teleportCreator ? "ON" : "OFF")), b -> {
                    teleportCreator = !teleportCreator;
                    init();
                }).bounds(x, y + 124, w, 20).build());
        tpBtn.active = !submitting;
    }

    private void initWorldTab(int x, int y, int w) {
        Button genBtn = addRenderableWidget(Button.builder(
                Component.literal("ワールドタイプ: " + GEN_LABELS[genIndex]), b -> {
                    genIndex = (genIndex + 1) % GEN_TYPES.length;
                    init();
                }).bounds(x, y, w, 20).build());
        genBtn.active = !submitting;

        Button dimBtn = addRenderableWidget(Button.builder(
                Component.literal("ディメンション: " + DIM_LABELS[dimIndex]), b -> {
                    dimIndex = (dimIndex + 1) % DIMENSIONS.length;
                    init();
                }).bounds(x, y + 26, w, 20).build());
        dimBtn.active = !submitting;

        String gen = GEN_TYPES[genIndex];
        if ("SUPERFLAT".equals(gen)) {
            Button presetBtn = addRenderableWidget(Button.builder(
                    Component.literal("フラットプリセット: " + FLAT_LABELS[flatPresetIndex]), b -> {
                        flatPresetIndex = (flatPresetIndex + 1) % FLAT_PRESETS.length;
                        init();
                    }).bounds(x, y + 58, w, 20).build());
            presetBtn.active = !submitting;

            if ("CUSTOM".equals(FLAT_PRESETS[flatPresetIndex])) {
                flatLayersBox = new EditBox(this.font, x, y + 96, w, 20, Component.literal("カスタム層"));
                flatLayersBox.setMaxLength(280);
                flatLayersBox.setValue(flatLayers);
                flatLayersBox.setResponder(v -> flatLayers = v);
                addRenderableWidget(flatLayersBox);
            }
        } else if ("NOISE".equals(gen)) {
            seedBox = new EditBox(this.font, x, y + 70, w, 20, Component.literal("ワールドのシード値"));
            seedBox.setMaxLength(64);
            seedBox.setValue(seedText);
            seedBox.setHint(Component.literal("空欄でランダムシード"));
            seedBox.setResponder(v -> seedText = v);
            addRenderableWidget(seedBox);
        } else if ("CLONE".equals(gen)) {
            String sourceLabel;
            if (loadedWorlds.isEmpty()) {
                sourceLabel = "複製元ワールド: （取得中または無し）";
            } else {
                if (cloneSourceIndex >= loadedWorlds.size()) cloneSourceIndex = 0;
                var choice = loadedWorlds.get(cloneSourceIndex);
                String prefix = choice.isTemporary() ? "[仮] " : "[定義] ";
                String label = (choice.displayName() == null || choice.displayName().isBlank())
                        ? choice.worldId() : choice.displayName();
                sourceLabel = "複製元: " + prefix + label + " (" + choice.worldId() + ")";
            }
            Button srcBtn = addRenderableWidget(Button.builder(Component.literal(sourceLabel), b -> {
                if (!loadedWorlds.isEmpty()) {
                    cloneSourceIndex = (cloneSourceIndex + 1) % loadedWorlds.size();
                    init();
                }
            }).bounds(x, y + 58, w, 20).build());
            srcBtn.active = !submitting && !loadedWorlds.isEmpty();
        }
    }

    private void initMoreTab(int x, int y, int w) {
        Button cycleBtn = addRenderableWidget(Button.builder(
                Component.literal("時間の経過（昼夜サイクル）: " + (daylightCycle ? "ON" : "OFF（固定時刻）")), b -> {
                    daylightCycle = !daylightCycle;
                    init();
                }).bounds(x, y, w, 20).build());
        cycleBtn.active = !submitting;

        Button timeBtn = addRenderableWidget(Button.builder(
                Component.literal("初期・固定時刻: " + TIME_LABELS[timeIndex]), b -> {
                    timeIndex = (timeIndex + 1) % TIME_VALUES.length;
                    init();
                }).bounds(x, y + 26, w, 20).build());
        timeBtn.active = !submitting;

        Button weatherBtn = addRenderableWidget(Button.builder(
                Component.literal("天候: " + WEATHER_LABELS[weatherIndex]), b -> {
                    weatherIndex = (weatherIndex + 1) % WEATHERS.length;
                    init();
                }).bounds(x, y + 52, w, 20).build());
        weatherBtn.active = !submitting;

        int coordW = (w - 16) / 3;
        spawnXBox = new EditBox(this.font, x, y + 94, coordW, 20, Component.literal("スポーンX"));
        spawnXBox.setMaxLength(12);
        spawnXBox.setValue(spawnXText);
        spawnXBox.setHint(Component.literal("X (自動)"));
        spawnXBox.setResponder(v -> spawnXText = v);
        addRenderableWidget(spawnXBox);

        spawnYBox = new EditBox(this.font, x + coordW + 8, y + 94, coordW, 20, Component.literal("スポーンY"));
        spawnYBox.setMaxLength(12);
        spawnYBox.setValue(spawnYText);
        spawnYBox.setHint(Component.literal("Y (自動)"));
        spawnYBox.setResponder(v -> spawnYText = v);
        addRenderableWidget(spawnYBox);

        spawnZBox = new EditBox(this.font, x + (coordW + 8) * 2, y + 94, coordW, 20, Component.literal("スポーンZ"));
        spawnZBox.setMaxLength(12);
        spawnZBox.setValue(spawnZText);
        spawnZBox.setHint(Component.literal("Z (自動)"));
        spawnZBox.setResponder(v -> spawnZText = v);
        addRenderableWidget(spawnZBox);
    }

    private void syncEditBoxesToState() {
        if (nameBox != null) worldName = nameBox.getValue();
        if (idBox != null) worldId = idBox.getValue();
        if (descBox != null) description = descBox.getValue();
        if (flatLayersBox != null) flatLayers = flatLayersBox.getValue();
        if (seedBox != null) seedText = seedBox.getValue();
        if (spawnXBox != null) spawnXText = spawnXBox.getValue();
        if (spawnYBox != null) spawnYText = spawnYBox.getValue();
        if (spawnZBox != null) spawnZText = spawnZBox.getValue();
    }

    private void loadServerWorldsAsync() {
        Thread.startVirtualThread(() -> {
            try {
                var overview = AstralBuilderClientMod.fetchWorldsOverview(minecraft);
                minecraft.execute(() -> {
                    loadedWorlds.clear();
                    loadedWorlds.addAll(overview.loadedWorlds());
                    if (!overview.serverOnline()) {
                        statusMessage = "Dev サーバーの稼働状態を確認できません。";
                    }
                    if (activeTab == TAB_WORLD && "CLONE".equals(GEN_TYPES[genIndex])) {
                        init();
                    }
                });
            } catch (Exception ex) {
                minecraft.execute(() -> statusMessage = "ワールド情報取得エラー: " + ex.getMessage());
            }
        });
    }

    private void submitCreate() {
        if (submitting) return;
        syncEditBoxesToState();
        String trimmedName = worldName == null ? "" : worldName.trim();
        if (trimmedName.isEmpty()) {
            statusMessage = "ワールド名を入力してください。";
            return;
        }
        String gen = GEN_TYPES[genIndex];
        String sourceWorldId = null;
        if ("CLONE".equals(gen)) {
            if (loadedWorlds.isEmpty()) {
                statusMessage = "複製元ワールドを選択できません。";
                return;
            }
            sourceWorldId = loadedWorlds.get(Math.min(cloneSourceIndex, loadedWorlds.size() - 1)).worldId();
        }

        Long parsedSeed = null;
        if ("NOISE".equals(gen) && seedText != null && !seedText.isBlank()) {
            try {
                parsedSeed = Long.parseLong(seedText.trim());
            } catch (NumberFormatException ignored) {
                parsedSeed = (long) seedText.trim().hashCode();
            }
        }
        Double sx, sy, sz;
        try {
            sx = parseOptionalDouble(spawnXText);
            sy = parseOptionalDouble(spawnYText);
            sz = parseOptionalDouble(spawnZText);
        } catch (NumberFormatException ex) {
            statusMessage = "スポーン座標には数値を入力してください。";
            return;
        }

        var payload = new BuilderWebClient.CreateTempWorldPayload(
                worldId == null || worldId.isBlank() ? null : worldId.trim(),
                trimmedName,
                description == null ? "" : description.trim(),
                gen,
                DIMENSIONS[dimIndex],
                parsedSeed,
                FLAT_PRESETS[flatPresetIndex],
                "CUSTOM".equals(FLAT_PRESETS[flatPresetIndex]) ? flatLayers : null,
                sourceWorldId,
                daylightCycle,
                TIME_VALUES[timeIndex],
                WEATHERS[weatherIndex],
                sx, sy, sz,
                teleportCreator);

        submitting = true;
        statusMessage = "Dev サーバーにテンポラリワールド作成を要求しています...";
        init();

        Thread.startVirtualThread(() -> {
            try {
                var queued = AstralBuilderClientMod.createTemporaryWorld(minecraft, payload);
                if (!queued.queued() || queued.requestId() == null) {
                    String msg = queued.message() != null ? queued.message() : "作成要求が受け付けられませんでした。";
                    minecraft.execute(() -> {
                        submitting = false;
                        statusMessage = msg;
                        init();
                    });
                    return;
                }
                minecraft.execute(() -> statusMessage = "サーバー上でワールド「" + trimmedName + "」を生成中...");
                BuilderWebClient.WorldActionStatus done = null;
                for (int i = 0; i < 24; i++) {
                    Thread.sleep(500);
                    try {
                        var st = AstralBuilderClientMod.getWorldAction(minecraft, queued.requestId());
                        if ("SUCCEEDED".equals(st.status()) || "FAILED".equals(st.status())) {
                            done = st;
                            break;
                        }
                    } catch (Exception ignored) {
                        // 一時的なポーリング失敗はリトライする
                    }
                }
                final var finalStatus = done;
                minecraft.execute(() -> {
                    submitting = false;
                    if (finalStatus != null && "FAILED".equals(finalStatus.status())) {
                        statusMessage = "作成失敗: " + (finalStatus.errorMessage() != null ? finalStatus.errorMessage() : "不明なエラー");
                        init();
                        return;
                    }
                    String createdId = finalStatus != null && finalStatus.resultWorldId() != null
                            ? finalStatus.resultWorldId() : queued.worldId();
                    if (minecraft.player != null) {
                        if (finalStatus == null) {
                            minecraft.player.sendSystemMessage(Component.literal(
                                    "[AstralBuilder] テンポラリワールド「" + trimmedName + "」(" + createdId
                                            + ") の作成を要求しました。サーバー上で生成が完了するまで数秒お待ちください。"));
                        } else {
                            minecraft.player.sendSystemMessage(Component.literal(
                                    "[AstralBuilder] テンポラリワールド「" + trimmedName + "」(" + createdId
                                            + ") を作成しました。" + (teleportCreator ? "移動中..." : " /world tp " + createdId + " で移動できます。")));
                        }
                    }
                    minecraft.gui.setScreen(null);
                });
            } catch (Exception ex) {
                minecraft.execute(() -> {
                    submitting = false;
                    statusMessage = "エラー: " + ex.getMessage();
                    init();
                });
            }
        });
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, this.width, this.height, 0xB813151A);
        int panelW = Math.min(440, this.width - 28);
        int left = (this.width - panelW) / 2;
        int top = 10;
        int bottom = this.height - 40;

        graphics.fill(left, top, left + panelW, bottom, 0xEE1E222A);
        graphics.fill(left, top, left + panelW, top + 2, 0xFFE6C67C);
        graphics.fill(left, 52, left + panelW, 53, 0xFF4E5769);
        graphics.fill(left, bottom - 1, left + panelW, bottom, 0xFF4E5769);

        graphics.centeredText(this.font, "新規テンポラリワールド作成（Dev サーバー専用）", this.width / 2, 14, 0xFFFAEBC2);

        int contentX = left + 22;
        int contentY = 66;
        if (activeTab == TAB_BASIC) {
            graphics.text(this.font, "ワールド名（必須）", contentX, contentY, 0xFFF1EFE9);
            graphics.text(this.font, "ワールド ID（任意・英数字）", contentX, contentY + 40, 0xFFB0B5C0);
            graphics.text(this.font, "説明（任意）", contentX, contentY + 80, 0xFFB0B5C0);
            graphics.text(this.font, "※ モブ・エンティティの自然スポーンは無効固定です", contentX, contentY + 150, 0xFF8C94A6);
        } else if (activeTab == TAB_WORLD) {
            String gen = GEN_TYPES[genIndex];
            if ("SUPERFLAT".equals(gen) && "CUSTOM".equals(FLAT_PRESETS[flatPresetIndex])) {
                graphics.text(this.font, "カスタム層（例: bedrock,2*dirt,grass_block）", contentX, contentY + 84, 0xFFB0B5C0);
            } else if ("NOISE".equals(gen)) {
                graphics.text(this.font, "ワールドのシード値（空欄でランダム）", contentX, contentY + 58, 0xFFB0B5C0);
            } else if ("VOID".equals(gen)) {
                graphics.text(this.font, "完全な虚無ワールドを生成します（スポーン直下に3×3の仮足場を設置）", contentX, contentY + 60, 0xFFB0B5C0);
            } else if ("CLONE".equals(gen)) {
                graphics.text(this.font, "選択したロード中ワールドの地形と装飾エンティティを複製します", contentX, contentY + 84, 0xFFB0B5C0);
            }
        } else {
            graphics.text(this.font, "スポーン座標（空欄の場合は自動設定）", contentX, contentY + 82, 0xFFB0B5C0);
        }

        if (statusMessage != null) {
            graphics.centeredText(this.font, statusMessage, this.width / 2, bottom - 16, 0xFFFAEBC2);
        }

        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.gui.setScreen(parent);
        }
    }

    private static Double parseOptionalDouble(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return Double.parseDouble(raw.trim());
    }
}
