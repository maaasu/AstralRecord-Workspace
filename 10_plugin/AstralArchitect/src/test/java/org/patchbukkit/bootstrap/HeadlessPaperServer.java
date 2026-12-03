package org.patchbukkit.bootstrap;

/** サーバー側の任意依存を再現するテスト用の起動状態です。 */
public final class HeadlessPaperServer {
    public static boolean booted;

    public static boolean isBooted() {
        return booted;
    }
}
