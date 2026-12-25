package dev.astralrecord.server;

import java.io.EOFException;
import java.io.IOException;
import java.io.PrintStream;
import java.net.SocketAddress;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.SocketChannel;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.PacketParser;
import net.minestom.server.network.packet.client.ClientPacket;
import net.minestom.server.network.player.PlayerSocketConnection;

/** Minestom サーバー全体の例外記録と接続切断の診断出力を一元化する。 */
public final class ServerExceptions {
    static final String SUPPRESS_IO_ERRORS_PROPERTY = "minestom.suppress-connection-io-errors";
    static final String KEEP_ALIVE_KICK_PROPERTY = "minestom.keep-alive-kick";
    static final String DEFAULT_KEEP_ALIVE_KICK_MS = "30000";
    static final String DISPATCHER_THREADS_PROPERTY = "minestom.dispatcher-threads";
    static final String CHUNK_VIEW_DISTANCE_PROPERTY = "minestom.chunk-view-distance";
    static final String ENTITY_VIEW_DISTANCE_PROPERTY = "minestom.entity-view-distance";
    static final String DEFAULT_CHUNK_VIEW_DISTANCE = "10";
    static final String DEFAULT_ENTITY_VIEW_DISTANCE = "8";
    static final String MAX_CHUNKS_PER_TICK_PROPERTY = "minestom.chunk-queue.max-per-tick";
    static final String DEFAULT_MAX_CHUNKS_PER_TICK = "12.0";
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    private static volatile Function<Instance, String> worldNameResolver =
            instance -> instance == null ? "none" : instance.getUuid().toString();

    private ServerExceptions() {}

    /**
     * {@link MinecraftServer#init} より前に呼び出し、Minestom 標準システムプロパティの未指定時既定値
     * （ソケット I/O 例外の抑制解除、KeepAlive タイムアウト、ディスパッチャスレッド数、チャンク／エンティティ視野距離、
     * 1 tick あたりチャンク送信上限）を設定する。
     * 既に明示指定がある場合はそちらを尊重する。
     */
    public static void configureSystemProperties() {
        setDefaultProperty(SUPPRESS_IO_ERRORS_PROPERTY, "false");
        setDefaultProperty(KEEP_ALIVE_KICK_PROPERTY, DEFAULT_KEEP_ALIVE_KICK_MS);
        setDefaultProperty(DISPATCHER_THREADS_PROPERTY, Integer.toString(defaultDispatcherThreads()));
        setDefaultProperty(CHUNK_VIEW_DISTANCE_PROPERTY, DEFAULT_CHUNK_VIEW_DISTANCE);
        setDefaultProperty(ENTITY_VIEW_DISTANCE_PROPERTY, DEFAULT_ENTITY_VIEW_DISTANCE);
        setDefaultProperty(MAX_CHUNKS_PER_TICK_PROPERTY, DEFAULT_MAX_CHUNKS_PER_TICK);
    }

    static int defaultDispatcherThreads() {
        return Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 2, 8);
    }

    private static void setDefaultProperty(String key, String defaultValue) {
        if (System.getProperty(key) == null) {
            System.setProperty(key, defaultValue);
        }
    }

    /** 未捕捉例外ハンドラと接続診断ファクトリを Minestom へ登録する。 */
    public static void install() {
        MinecraftServer.getExceptionManager().setExceptionHandler(ServerExceptions::handleUncaught);
        Thread.setDefaultUncaughtExceptionHandler((thread, failure) ->
                writeReport(System.err, "uncaught/" + thread.getName(), failure));
        var server = MinecraftServer.getServer();
        if (server != null) {
            server.setConnectionFactory(DiagnosticSocketConnection::new);
        }
    }

    /** 接続診断ログにワールド ID を表示するための解決関数を登録する。 */
    public static void setWorldNameResolver(Function<Instance, String> resolver) {
        worldNameResolver = Objects.requireNonNull(resolver);
    }

    /** 捕捉した例外をコンテキスト・スレッド情報付きで標準エラーへ記録する。 */
    public static void report(String context, Throwable failure) {
        if (failure == null) return;
        writeReport(System.err, context, failure);
    }

    /** 非同期処理で捕捉した失敗を記録する（通常のキャンセルは除外）。 */
    public static void reportAsync(String context, Throwable failure) {
        if (failure == null) return;
        Throwable unwrapped = unwrapCompletion(failure);
        if (unwrapped instanceof CancellationException) return;
        report(context, unwrapped);
    }

    /** 非同期処理の未捕捉失敗を記録する（通常のキャンセルは除外）。 */
    public static <T> CompletableFuture<T> observe(String context, CompletableFuture<T> future) {
        if (future == null) return null;
        if (future.isDone() && !future.isCompletedExceptionally()) return future;
        future.whenComplete((ignored, failure) -> reportAsync(context, failure));
        return future;
    }

    /** 定期タスクや非同期処理で未捕捉例外を握りつぶさず記録するラッパーを返す。 */
    public static Runnable guarded(String context, Runnable task) {
        Objects.requireNonNull(task);
        return () -> {
            try {
                task.run();
            } catch (Throwable failure) {
                report(context, failure);
                if (failure instanceof Error error) throw error;
            }
        };
    }

    private static void handleUncaught(Throwable failure) {
        writeReport(System.err, "minestom", failure);
    }

    static void writeReport(PrintStream out, String context, Throwable failure) {
        if (failure == null) return;
        String label = context == null || context.isBlank() ? "unknown" : context;
        String thread = Thread.currentThread().getName();
        String message = failure.getMessage();
        String detail = message == null || message.isBlank()
                ? failure.getClass().getName()
                : failure.getClass().getName() + ": " + message;
        synchronized (out) {
            out.printf(Locale.ROOT, "[例外] [%s] [thread=%s] %s%n", label, thread, detail);
            failure.printStackTrace(out);
        }
    }

    private static Throwable unwrapCompletion(Throwable failure) {
        Throwable current = failure;
        while (current instanceof java.util.concurrent.CompletionException && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    static String describeConnection(PlayerSocketConnection connection) {
        Player player = connection.getPlayer();
        String name = player != null ? player.getUsername()
                : connection.getLoginUsername() != null ? connection.getLoginUsername()
                : String.valueOf(connection.getRemoteAddress());
        String world = "none";
        String pos = "none";
        if (player != null) {
            Instance instance = player.getInstance();
            if (instance != null) {
                try {
                    String resolved = worldNameResolver.apply(instance);
                    world = resolved != null && !resolved.isBlank() ? resolved : instance.getUuid().toString();
                } catch (RuntimeException ignored) {
                    // ログ整形中の二次例外で切断処理自体を妨げない。
                    world = instance.getUuid().toString();
                }
            }
            var at = player.getPosition();
            pos = String.format(Locale.ROOT, "(%.1f, %.1f, %.1f)", at.x(), at.y(), at.z());
        }
        return String.format(Locale.ROOT, "player=%s world=%s pos=%s state=%s/%s remote=%s",
                name, world, pos, connection.getClientState(), connection.getServerState(),
                connection.getRemoteAddress());
    }

    static String summarizeCaller() {
        return StackWalker.getInstance().walk(frames -> frames
                .dropWhile(frame -> frame.getClassName().startsWith(ServerExceptions.class.getName())
                        || frame.getClassName().equals("net.minestom.server.network.player.PlayerConnection")
                        || frame.getClassName().equals("net.minestom.server.entity.Player"))
                .limit(3)
                .map(frame -> frame.getClassName() + "#" + frame.getMethodName() + ":" + frame.getLineNumber())
                .reduce((a, b) -> a + " <- " + b)
                .orElse("unknown"));
    }

    /** KeepAlive タイムアウトによる kick かどうかを判定する。 */
    static boolean isKeepAliveTimeoutKick(String caller) {
        return caller != null && caller.startsWith("net.minestom.server.network.ConnectionManager#handleKeepAlive:");
    }

    /** クライアント側の応答途絶や正常停止など、サーバー障害ではない kick かどうかを判定する。 */
    static boolean isNonErrorKick(String caller) {
        if (caller == null || caller.isBlank()) return false;
        return isKeepAliveTimeoutKick(caller)
                || caller.startsWith("net.minestom.server.listener.common.KeepAliveListener#")
                || caller.startsWith("net.minestom.server.network.ConnectionManager#shutdown:")
                || caller.startsWith("dev.astralrecord.server.core.PlayerProfiles#kickDuringShutdown:");
    }

    /** KeepAlive タイムアウト切断時に、全通信途絶か KeepAlive 未応答のみかを切り分ける補足情報を整形する。 */
    static String describeKeepAliveTimeout(Player player, long lastReadNano, long nowNano) {
        long lastReadAgoMs = Math.max(0L, (nowNano - lastReadNano) / 1_000_000L);
        if (player == null) {
            return String.format(Locale.ROOT, " lastReadAgoMs=%d", lastReadAgoMs);
        }
        long lastKeepAlive = player.getLastKeepAlive();
        long keepAliveAgoMs = lastKeepAlive == 0L ? -1L : Math.max(0L, (nowNano - lastKeepAlive) / 1_000_000L);
        return String.format(Locale.ROOT, " lastReadAgoMs=%d keepAliveAgoMs=%d answered=%s latencyMs=%d",
                lastReadAgoMs, keepAliveAgoMs, player.didAnswerKeepAlive(), player.getLatency());
    }

    /** ソケット I/O 失敗・kick・予期しない切断の診断コンテキストを残す接続実装。 */
    static final class DiagnosticSocketConnection extends PlayerSocketConnection {
        private final AtomicReference<String> closeCause = new AtomicReference<>("unknown");
        private final AtomicBoolean disconnectLogged = new AtomicBoolean();
        private volatile long lastReadNano = System.nanoTime();

        DiagnosticSocketConnection(SocketChannel channel, SocketAddress remoteAddress,
                                   Thread readThread, Thread writeThread) {
            super(channel, remoteAddress, readThread, writeThread);
        }

        @Override
        public void read(PacketParser<ClientPacket> packetParser) throws IOException {
            try {
                super.read(packetParser);
                lastReadNano = System.nanoTime();
            } catch (EOFException | ClosedChannelException eof) {
                closeCause.compareAndSet("unknown", "read_" + eof.getClass().getSimpleName());
                throw eof;
            } catch (IOException error) {
                closeCause.compareAndSet("unknown", "read_io:" + error.getClass().getSimpleName());
                if (isOnline()) {
                    System.err.printf(Locale.ROOT, "[接続I/O] 方向=read %s error=%s: %s%n",
                            describeConnection(this), error.getClass().getName(), error.getMessage());
                }
                throw error;
            } catch (RuntimeException | Error error) {
                closeCause.compareAndSet("unknown", "read_" + error.getClass().getSimpleName());
                throw error;
            }
        }

        @Override
        public void flushSync() throws IOException {
            try {
                super.flushSync();
            } catch (EOFException | ClosedChannelException eof) {
                closeCause.compareAndSet("unknown", "write_" + eof.getClass().getSimpleName());
                throw eof;
            } catch (IOException error) {
                closeCause.compareAndSet("unknown", "write_io:" + error.getClass().getSimpleName());
                if (isOnline()) {
                    System.err.printf(Locale.ROOT, "[接続I/O] 方向=write %s error=%s: %s%n",
                            describeConnection(this), error.getClass().getName(), error.getMessage());
                }
                throw error;
            } catch (RuntimeException | Error error) {
                closeCause.compareAndSet("unknown", "write_" + error.getClass().getSimpleName());
                throw error;
            }
        }

        @Override
        public void kick(Component message) {
            String reason = message == null ? "" : PLAIN.serialize(message)
                    .replace('\r', ' ').replace('\n', ' ');
            closeCause.compareAndSet("unknown", "kick:" + reason);
            String caller = summarizeCaller();
            String extra = isKeepAliveTimeoutKick(caller)
                    ? describeKeepAliveTimeout(getPlayer(), lastReadNano, System.nanoTime())
                    : "";
            PrintStream out = isNonErrorKick(caller) ? System.out : System.err;
            out.printf(Locale.ROOT, "[接続切断] kick %s reason=\"%s\"%s caller=%s%n",
                    describeConnection(this), reason, extra, caller);
            super.kick(message);
        }

        @Override
        public void disconnect() {
            boolean wasPlay = getServerState() == ConnectionState.PLAY || getClientState() == ConnectionState.PLAY;
            if (isOnline() && wasPlay && disconnectLogged.compareAndSet(false, true)) {
                System.out.printf(Locale.ROOT, "[接続終了] cause=%s %s%n",
                        closeCause.get(), describeConnection(this));
            }
            super.disconnect();
        }
    }
}
