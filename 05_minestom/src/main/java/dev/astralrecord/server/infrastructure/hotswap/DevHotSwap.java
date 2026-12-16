package dev.astralrecord.server.infrastructure.hotswap;

import com.google.gson.Gson;
import dev.astralrecord.server.ServerExceptions;
import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodTransform;
import java.lang.instrument.ClassDefinition;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;

/** 起動時に組み込まれた自プロセスのエージェント。ローカルの管理コンソールからだけ呼び出す。 */
public final class DevHotSwap {
    private static final String PACKAGE = "dev/astralrecord/server/";
    private static final String AGENT = DevHotSwap.class.getName().replace('.', '/');
    private static final Map<String,String> definedBytes = new ConcurrentHashMap<>();
    private static final ThreadLocal<Boolean> ownRedefinition = new ThreadLocal<>();
    private static Instrumentation instrumentation;
    private static Path runningJar;
    private static String bootHash;
    private static String activeHash;
    private static Map<String,String> languages;
    private static volatile boolean outOfSync;

    private DevHotSwap() {}

    public static void premain(String options, Instrumentation agent) throws Exception {
        instrumentation = agent;
        runningJar = imagePath(DevHotSwap.class).toRealPath();
        bootHash = digest(runningJar);
        activeHash = bootHash;
        languages = languageHashes(runningJar.getParent());
        agent.addTransformer(new ClassFileTransformer() {
            @Override public byte[] transform(ClassLoader loader, String name, Class<?> previous, ProtectionDomain domain, byte[] bytes) {
                if (name != null && name.startsWith(PACKAGE) && loader == DevHotSwap.class.getClassLoader()) {
                    if (previous == null) definedBytes.put(name, digest(bytes));
                    else if (!Boolean.TRUE.equals(ownRedefinition.get())) outOfSync = true;
                }
                return null;
            }
        });
    }

    /** result.json が既にある操作は再実行しない。結果自体を書けないときだけ IOException を呼出元に返す。 */
    public static synchronized void apply(Path directory, UUID operationId) throws IOException {
        Path root = directory.toRealPath();
        Path expectedRoot = runningJar != null ? runningJar.getParent() : Path.of("").toRealPath();
        if (!root.equals(expectedRoot)) throw new IOException("起動中の Dev 以外には更新できません。");
        Path store = realChild(root, ".minestom-hotswap");
        Path work = realChild(store, operationId.toString());
        Path result = work.resolve("result.json");
        if (Files.exists(result, LinkOption.NOFOLLOW_LINKS)) {
            regular(work, "result.json");
            return;
        }
        try {
            applyChecked(root, work, operationId);
        } catch (Exception | LinkageError failure) {
            ServerExceptions.report("DevHotSwap#apply", failure);
            String reason = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
            saveResult(work, new Receipt(operationId, "REJECTED", reason, activeHash));
        }
    }

    private static void applyChecked(Path root, Path work, UUID id) throws Exception {
        if (instrumentation == null || !instrumentation.isRedefineClassesSupported()) throw new IOException("起動時の Dev エージェントが必要です。");
        if (outOfSync) throw new IOException("実行中のクラスを照合できません。通常再起動してください。");
        Path disk = regular(root, "server.jar");
        if (!runningJar.getParent().equals(root) || Files.isSameFile(disk,runningJar)) {
            throw new IOException("Dev ディレクトリ内の起動専用 JAR から実行してください。");
        }
        assertBaseline(root,disk);
        Path candidate = regular(work, "candidate.jar");
        Path next = Files.createTempFile(root, ".dev-next-", ".jar");
        try {
            Files.copy(candidate, next, StandardCopyOption.REPLACE_EXISTING);
            String proposed = digest(next);
            if (proposed.equals(activeHash)) {
                saveResult(work, new Receipt(id,"UNCHANGED","稼働版と同一です。",proposed));
                return;
            }
            Path old = Files.createTempFile(root, ".dev-prior-", ".jar");
            try {
                Files.copy(disk, old, StandardCopyOption.REPLACE_EXISTING);
                if (!activeHash.equals(digest(old))) throw new IOException("検証中に配布 JAR が変わりました。");
                List<Change> changes = changes(old,next);
                assertBaseline(root,disk);
                persistAndApply(work, id, changes, proposed, old, next, disk);
            } finally {
                if (!outOfSync) discard(old);
            }
        } finally { discard(next); }
    }

    private static void assertBaseline(Path root, Path disk) throws IOException {
        if (!bootHash.equals(digest(runningJar))) throw new IOException("起動専用 JAR が置換されています。通常再起動してください。");
        if (Files.exists(root.resolve(".minestom-deploy/plan")) || !activeHash.equals(digest(disk))) {
            throw new IOException("稼働版と server.jar が一致しないか通常配布中です。");
        }
        if (!languages.equals(languageHashes(root))) throw new IOException("言語資材が変わっています。通常配布が必要です。");
    }

    private record Change(Class<?> type, String internalName, byte[] before, byte[] after) {}
    private record Receipt(UUID operationId, String status, String message, String sha256) {}

    private static List<Change> changes(Path old, Path next) throws Exception {
        Map<String,Class<?>> loaded = new HashMap<>();
        for (Class<?> type : instrumentation.getAllLoadedClasses()) {
            if (type.getClassLoader() == DevHotSwap.class.getClassLoader() && type.getName().startsWith("dev.astralrecord.server.")) {
                loaded.put(type.getName().replace('.', '/'), type);
            }
        }
        List<Change> changes = new ArrayList<>();
        try (JarFile before = new JarFile(old.toFile()); JarFile after = new JarFile(next.toFile())) {
            Map<String,ZipEntry> left = entries(before), right = entries(after);
            if (!left.keySet().equals(right.keySet())) throw new IOException("JAR のクラスまたは資材の追加・削除があります。");
            for (var item : left.entrySet()) {
                String name = item.getKey();
                byte[] a,b;
                try (InputStream prior = before.getInputStream(item.getValue()); InputStream fresh = after.getInputStream(right.get(name))) {
                    a = prior.readAllBytes(); b = fresh.readAllBytes();
                }
                if (Arrays.equals(a,b)) continue;
                if (!name.startsWith(PACKAGE) || !name.endsWith(".class")) throw new IOException("依存関係または資材が変わっています: " + name);
                String internal = name.substring(0, name.length()-6);
                if (internal.equals(AGENT) || internal.startsWith(AGENT + "$")) throw new IOException("更新機構自身は通常配布してください。");
                Class<?> type = loaded.get(internal);
                if (type == null) throw new IOException("未ロードのクラスは通常配布してください: " + name);
                if (!instrumentation.isModifiableClass(type) || !runningJar.equals(imagePath(type).toRealPath()) ||
                        !digest(a).equals(definedBytes.get(internal))) throw new IOException("実行中のクラスと旧版の定義が一致しません: " + name);
                if (!Arrays.equals(schema(a,internal), schema(b,internal))) throw new IOException("クラス構造または初期化処理が変わっています: " + name);
                changes.add(new Change(type,internal,a,b));
            }
        }
        return changes;
    }

    /** 定数プールを新規生成し、通常メソッドの Code 属性だけを取り除いて構造と初期化子を比較する。 */
    private static byte[] schema(byte[] bytes, String internalName) throws IOException {
        ClassFile format = ClassFile.of(ClassFile.ConstantPoolSharingOption.NEW_POOL,
                ClassFile.DebugElementsOption.DROP_DEBUG, ClassFile.LineNumbersOption.DROP_LINE_NUMBERS);
        var model = format.parse(bytes);
        if (!model.thisClass().asInternalName().equals(internalName)) throw new IOException("クラス名とエントリが一致しません。");
        return format.transformClass(model, ClassTransform.transformingMethods(
                m -> !m.methodName().stringValue().startsWith("<"), MethodTransform.dropping(e -> e instanceof CodeModel)));
    }

    private static Map<String,ZipEntry> entries(JarFile jar) throws IOException {
        Map<String,ZipEntry> entries = new HashMap<>();
        for (ZipEntry entry : Collections.list(jar.entries())) {
            if (!entry.isDirectory() && entries.putIfAbsent(entry.getName(),entry) != null)
                throw new IOException("JAR に重複エントリがあります: " + entry.getName());
        }
        return entries;
    }

    private static void persistAndApply(Path work, UUID id, List<Change> changes, String proposed,
                                        Path old, Path next, Path disk) throws Exception {
        String status = changes.isEmpty() ? "UNCHANGED" : "APPLIED";
        Path confirmation = receiptFile(work,new Receipt(id,status,"変更したクラス: " + changes.size(),proposed));
        boolean redefined=false, moved=false;
        try {
            if (!changes.isEmpty()) { redefine(changes,true); redefined=true; }
            atomicReplace(next,disk);
            moved=true;
            atomicReplace(confirmation,work.resolve("result.json"));
            activeHash=proposed;
            for (Change c : changes) definedBytes.put(c.internalName(),digest(c.after()));
        } catch (Exception | LinkageError failure) {
            try {
                if (redefined) redefine(changes,false);
                if (moved) atomicReplace(old,disk);
            } catch (Exception | LinkageError undo) {
                outOfSync=true;
                throw new IOException("更新の復元を完了できません。通常再起動と退避 JAR の確認が必要です: " + old.getFileName(),undo);
            }
            throw failure;
        } finally { discard(confirmation); }
    }

    private static void redefine(List<Change> changes, boolean forward) throws Exception {
        ClassDefinition[] group = changes.stream().map(c -> new ClassDefinition(c.type(),forward ? c.after() : c.before()))
                .toArray(ClassDefinition[]::new);
        ownRedefinition.set(true);
        try { instrumentation.redefineClasses(group); } finally { ownRedefinition.remove(); }
    }

    private static void saveResult(Path work, Receipt receipt) throws IOException {
        Path temp = receiptFile(work,receipt);
        try { atomicReplace(temp,work.resolve("result.json")); } finally { discard(temp); }
    }

    private static Path receiptFile(Path work, Receipt receipt) throws IOException {
        Path temp = Files.createTempFile(work,"result-",".tmp");
        try {
            Files.writeString(temp,new Gson().toJson(receipt),StandardCharsets.UTF_8);
            return temp;
        } catch (IOException failure) {
            Files.deleteIfExists(temp);
            throw failure;
        }
    }

    private static void discard(Path temp) {
        try { Files.deleteIfExists(temp); }
        catch (IOException error) {
            System.getLogger(DevHotSwap.class.getName()).log(System.Logger.Level.WARNING, "更新作業ファイルの削除を保留しました: " + temp.getFileName());
        }
    }

    private static void atomicReplace(Path source, Path destination) throws IOException {
        Files.move(source,destination,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }

    private static Path realChild(Path parent, String name) throws IOException {
        Path child = parent.resolve(name);
        if (!child.toRealPath().equals(child) || Files.isSymbolicLink(child)) throw new IOException("リンクを含む更新パスは使用できません。");
        return child;
    }

    private static Path regular(Path parent, String name) throws IOException {
        Path path = realChild(parent,name);
        if (!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) throw new IOException("必要な通常ファイルがありません: " + name);
        return path;
    }

    private static Map<String,String> languageHashes(Path root) throws IOException {
        Path folder=realChild(realChild(root,"config"),"lang");
        Map<String,String> hashes = new TreeMap<>();
        try (var files=Files.newDirectoryStream(folder,"*.json")) {
            for (Path path : files) hashes.put(path.getFileName().toString(),digest(regular(folder,path.getFileName().toString())));
        }
        return Map.copyOf(hashes);
    }

    private static Path imagePath(Class<?> type) throws URISyntaxException {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    private static String digest(Path path) throws IOException {
        MessageDigest digest = sha256();
        try (InputStream input = Files.newInputStream(path)) {
            byte[] block = new byte[64 * 1024];
            for (int n; (n=input.read(block)) >= 0;) digest.update(block,0,n);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static String digest(byte[] bytes) { return HexFormat.of().formatHex(sha256().digest(bytes)); }
    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
