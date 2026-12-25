package dev.astralrecord.server;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 共通部品と MSPT 対策規約の退行をビルド時に高速検知する最小コアテスト。
 * Minestom サーバーは起動せず、src/main/java 配下を UTF-8 テキストとして1回だけ走査する。
 */
final class ArchitectureConventionsTest {
    private static final String MESSAGE_CATALOG_PATH = "dev/astralrecord/server/shared/text/MessageCatalog.java";
    // Prompt 7（e12075ae5）で先頭 &7 判定の前正規化として意図的に維持された 1 箇所のみ例外許可する。
    private static final String ITEM_TOOLTIP_PATH = "dev/astralrecord/server/shared/item/ItemTooltip.java";
    private static final int ITEM_TOOLTIP_ALLOWED_REPLACE_COUNT = 1;
    private static final String DISPLAY_ENTITIES_PATH = "dev/astralrecord/server/shared/entity/DisplayEntities.java";
    // docs/GUIの演出とサウンド規約.md の明示例外（排他制御下の常設 HUD と統合版リング）のみ許可する。
    private static final Set<String> ACTION_BAR_ALLOWED_PATHS = Set.of(
            "dev/astralrecord/server/feature/combat/CombatDisplay.java",
            "dev/astralrecord/server/feature/skill/input/ActionRing.java"
    );
    private static final String SCRIPTING_INFRA_PREFIX = "dev/astralrecord/server/infrastructure/scripting/";

    private static final Pattern LEGACY_AMPERSAND_SERIALIZE =
            Pattern.compile("legacyAmpersand\\s*\\(\\s*\\)\\s*\\.\\s*serialize\\s*\\(");
    private static final Pattern LEGACY_AMPERSAND =
            Pattern.compile("legacyAmpersand\\s*\\(");
    private static final Pattern REPLACE_SECTION =
            Pattern.compile("\\.replace\\s*\\(\\s*(?:'(?:§|\\\\u00[aA]7)'|\"(?:§|\\\\u00[aA]7)\")\\s*,\\s*(?:'&'|\"&\")\\s*\\)");
    private static final Pattern DIRECT_DISPLAY_NEW =
            Pattern.compile("new\\s+Entity\\s*\\(\\s*EntityType\\.(?:BLOCK_DISPLAY|ITEM_DISPLAY|TEXT_DISPLAY|INTERACTION)\\s*[,)]");
    private static final Pattern CONFIGURE_WRAPPER =
            Pattern.compile("DisplayEntities\\.configure\\s*\\(\\s*$");
    private static final Pattern SET_HAS_PHYSICS_FALSE =
            Pattern.compile("setHasPhysics\\s*\\(\\s*false\\s*\\)");
    private static final Pattern SEND_ACTION_BAR =
            Pattern.compile("(?<![A-Za-z0-9_])(?:([A-Za-z0-9_]+))?\\.sendActionBar\\s*\\(");
    private static final Pattern LIGHTING_RELIGHT =
            Pattern.compile("LightingChunk\\.relight\\s*\\(");
    private static final Pattern STATIC_IMPORT_RELIGHT =
            Pattern.compile("import\\s+static\\s+net\\.minestom\\.server\\.instance\\.LightingChunk\\.(?:relight|\\*)\\s*;");
    private static final Pattern UNQUALIFIED_RELIGHT =
            Pattern.compile("(?<![A-Za-z0-9_.])relight\\s*\\(");
    private static final Pattern CREATE_INSTANCE_CONTAINER =
            Pattern.compile("\\.createInstanceContainer\\s*\\(");
    private static final Pattern NEW_GRAAL_RUNTIME =
            Pattern.compile("new\\s+(?:[A-Za-z0-9_.]+\\.)?GraalScriptRuntime\\s*\\(");

    private static List<SourceFile> sources;

    private record SourceFile(String relativePath, String strippedContent, String[] strippedLines) {}

    @BeforeAll
    static void loadSources() throws IOException {
        Path mainJava = resolveMainJavaRoot();
        assertTrue(Files.isDirectory(mainJava), "src/main/java が見つかりません: " + mainJava.toAbsolutePath());

        List<Path> javaFiles;
        try (Stream<Path> walk = Files.walk(mainJava)) {
            javaFiles = walk
                    .filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".java"))
                    .sorted(Comparator.comparing(path -> mainJava.relativize(path).toString().replace('\\', '/')))
                    .toList();
        }
        assertFalse(javaFiles.isEmpty(), "走査対象の Java ファイルが 0 件です: " + mainJava.toAbsolutePath());

        List<SourceFile> loaded = new ArrayList<>(javaFiles.size());
        for (Path file : javaFiles) {
            String rel = mainJava.relativize(file).toString().replace('\\', '/');
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            String stripped = stripCommentsPreservingLines(raw);
            loaded.add(new SourceFile(rel, stripped, stripped.split("\n", -1)));
        }
        sources = List.copyOf(loaded);
    }

    @Test
    void legacyColorConversionUsesMessageCatalog() {
        List<String> violations = new ArrayList<>();
        for (SourceFile source : sources) {
            if (source.relativePath().equals(MESSAGE_CATALOG_PATH)) continue;

            String content = source.strippedContent();
            Matcher amp = LEGACY_AMPERSAND.matcher(content);
            while (amp.find()) {
                // Component -> 文字列へのシリアライズ（MobMaster 等）は変換規約の対象外とする。
                if (!LEGACY_AMPERSAND_SERIALIZE.matcher(content.substring(amp.start())).lookingAt()) {
                    violations.add(source.relativePath() + ":" + lineNumberAt(content, amp.start())
                            + " -> legacyAmpersand( を直接呼び出しています。代わりに MessageCatalog.legacy(...) または MessageCatalog.plainText(...) を使用してください。");
                }
            }

            Matcher replace = REPLACE_SECTION.matcher(content);
            int replaceCount = 0;
            while (replace.find()) {
                replaceCount++;
                if (source.relativePath().equals(ITEM_TOOLTIP_PATH)
                        && replaceCount <= ITEM_TOOLTIP_ALLOWED_REPLACE_COUNT) {
                    continue;
                }
                violations.add(source.relativePath() + ":" + lineNumberAt(content, replace.start())
                        + " -> §→& の直接置換を書いています。代わりに MessageCatalog.legacy(...) または MessageCatalog.plainText(...) を使用してください。");
            }
        }
        assertNoViolations("レガシー色コード変換規約違反", violations);
    }

    /**
     * Display / Interaction の直接生成と setHasPhysics(false) の個別初期化ボイラープレートの併記を検知する。
     */
    @Test
    void displayAndInteractionEntitiesUseDisplayEntities() {
        List<String> violations = new ArrayList<>();
        for (SourceFile source : sources) {
            if (source.relativePath().equals(DISPLAY_ENTITIES_PATH)) continue;
            String content = source.strippedContent();
            Matcher physics = SET_HAS_PHYSICS_FALSE.matcher(content);
            if (!physics.find()) continue;
            int physicsLineNo = lineNumberAt(content, physics.start());

            Matcher matcher = DIRECT_DISPLAY_NEW.matcher(content);
            while (matcher.find()) {
                String prefix = content.substring(0, matcher.start());
                if (CONFIGURE_WRAPPER.matcher(prefix).find()) continue;
                violations.add(source.relativePath() + ":" + lineNumberAt(content, matcher.start())
                        + "（setHasPhysics(false) 行 " + physicsLineNo + "）"
                        + " -> Display / Interaction の個別初期化ボイラープレートを直書きしています。代わりに DisplayEntities の共通ファクトリ（blockDisplay / itemDisplay / textDisplay / interaction / configure）を使用してください。");
            }
        }
        assertNoViolations("Display / Interaction 共通部品規約違反", violations);
    }

    @Test
    void actionBarUsesAuthorizedHudComponents() {
        List<String> violations = new ArrayList<>();
        for (SourceFile source : sources) {
            if (ACTION_BAR_ALLOWED_PATHS.contains(source.relativePath())) continue;

            for (int i = 0; i < source.strippedLines().length; i++) {
                Matcher matcher = SEND_ACTION_BAR.matcher(source.strippedLines()[i]);
                while (matcher.find()) {
                    String receiver = matcher.group(1);
                    // スクリプト通知の正規中継入口 ScriptCommandCodec.sendActionBar(...) は CombatDisplay.showScriptActionBar へ委譲する。
                    if ("ScriptCommandCodec".equals(receiver)) continue;
                    String call = (receiver == null ? "" : receiver) + ".sendActionBar(...)";
                    violations.add(source.relativePath() + ":" + (i + 1)
                            + " -> " + call + " を直接呼び出しています。"
                            + "05_minestom/docs/GUIの演出とサウンド規約.md の HUD 振り分け規約に従い、常設 HUD / BossBar / Title / システムチャット（スクリプトからの一時通知は CombatDisplay.showScriptActionBar(...)）を使用してください。");
                }
            }
        }
        assertNoViolations("アクションバー直接送信禁止規約違反", violations);
    }

    @Test
    void relightDoesNotMixWithCreateInstanceContainer() {
        List<String> violations = new ArrayList<>();
        for (SourceFile source : sources) {
            String content = source.strippedContent();
            Matcher relight = LIGHTING_RELIGHT.matcher(content);
            boolean hasRelight = relight.find();
            int relightPos = hasRelight ? relight.start() : -1;
            if (!hasRelight && STATIC_IMPORT_RELIGHT.matcher(content).find()) {
                Matcher unqualified = UNQUALIFIED_RELIGHT.matcher(content);
                if (unqualified.find()) {
                    hasRelight = true;
                    relightPos = unqualified.start();
                }
            }
            if (!hasRelight) continue;

            Matcher createContainer = CREATE_INSTANCE_CONTAINER.matcher(content);
            if (createContainer.find()) {
                int relightLine = lineNumberAt(content, relightPos);
                int createLine = lineNumberAt(content, createContainer.start());
                violations.add(source.relativePath() + ":" + relightLine
                        + "（createInstanceContainer 行 " + createLine + "）"
                        + " -> LightingChunk.relight(...) と createInstanceContainer(...) を同一ファイルで併用しています。"
                        + "ロック競合を防ぐため、未登録の new InstanceContainer(...) 上で relight を完了させてから registerInstance(...) してください。");
            }
        }
        assertNoViolations("LightingChunk.relight ロック競合防止規約違反", violations);
    }

    @Test
    void graalScriptRuntimeOnlyCreatedInScriptingInfrastructure() {
        List<String> violations = new ArrayList<>();
        for (SourceFile source : sources) {
            if (source.relativePath().startsWith(SCRIPTING_INFRA_PREFIX)) continue;

            for (int i = 0; i < source.strippedLines().length; i++) {
                if (NEW_GRAAL_RUNTIME.matcher(source.strippedLines()[i]).find()) {
                    violations.add(source.relativePath() + ":" + (i + 1)
                            + " -> infrastructure/scripting/ 外で new GraalScriptRuntime(...) を直接生成しています。"
                            + "代わりに DynamicContentRuntime の同期/非同期レーンを経由してください。");
                }
            }
        }
        assertNoViolations("スクリプト基盤の共通入口規約違反", violations);
    }

    private static void assertNoViolations(String heading, List<String> violations) {
        if (violations.isEmpty()) return;
        StringBuilder message = new StringBuilder(heading)
                .append("（").append(violations.size()).append(" 件）:\n");
        for (String violation : violations) {
            message.append("  - ").append(violation).append('\n');
        }
        fail(message.toString());
    }

    private static Path resolveMainJavaRoot() {
        Path direct = Path.of("src/main/java");
        if (Files.isDirectory(direct)) return direct;
        return Path.of("05_minestom/src/main/java");
    }

    private static int lineNumberAt(String text, int index) {
        int line = 1;
        for (int i = 0; i < index && i < text.length(); i++) {
            if (text.charAt(i) == '\n') line++;
        }
        return line;
    }

    /**
     * 行番号を維持したまま Java の //・/* コメントだけを空白化する。
     * 文字列リテラル・テキストブロック・文字リテラル内の記号は保持する。
     */
    private static String stripCommentsPreservingLines(String input) {
        int n = input.length();
        StringBuilder out = new StringBuilder(n);
        int i = 0;
        while (i < n) {
            char c = input.charAt(i);
            char next = i + 1 < n ? input.charAt(i + 1) : '\0';

            if (c == '/' && next == '/') {
                i += 2;
                while (i < n && input.charAt(i) != '\n') i++;
                continue;
            }
            if (c == '/' && next == '*') {
                i += 2;
                while (i < n) {
                    char bc = input.charAt(i);
                    if (bc == '*' && i + 1 < n && input.charAt(i + 1) == '/') {
                        i += 2;
                        break;
                    }
                    if (bc == '\n') out.append('\n');
                    i++;
                }
                continue;
            }
            if (c == '"' && next == '"' && i + 2 < n && input.charAt(i + 2) == '"') {
                out.append("\"\"\"");
                i += 3;
                while (i < n) {
                    char tc = input.charAt(i);
                    if (tc == '\\' && i + 1 < n) {
                        out.append(tc).append(input.charAt(i + 1));
                        i += 2;
                        continue;
                    }
                    if (tc == '"' && i + 1 < n && input.charAt(i + 1) == '"'
                            && i + 2 < n && input.charAt(i + 2) == '"') {
                        out.append("\"\"\"");
                        i += 3;
                        break;
                    }
                    out.append(tc);
                    i++;
                }
                continue;
            }
            if (c == '"' || c == '\'') {
                char quote = c;
                out.append(c);
                i++;
                while (i < n) {
                    char sc = input.charAt(i);
                    out.append(sc);
                    i++;
                    if (sc == '\\' && i < n) {
                        out.append(input.charAt(i));
                        i++;
                        continue;
                    }
                    if (sc == quote || sc == '\n') break;
                }
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }
}
