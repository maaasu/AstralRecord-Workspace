package io.github.maaasu.astralrecordproxy;

/** 接続先を一つに固定しつつ、既存の登録名・入場制御設定を保つ。 */
final class SingleGameRoute {
    private SingleGameRoute() {}

    static String gameServer(NetworkSettings settings, String configured) {
        if (settings == null) return "";
        boolean explicit = configured != null && !configured.isBlank();
        String sole = "";
        for (String id : settings.gameServers()) {
            if (id == null || id.isBlank() || id.equalsIgnoreCase(settings.lobbyServer())) continue;
            if (explicit) {
                if (id.equalsIgnoreCase(configured)) return id;
            } else if (sole.isEmpty()) {
                sole = id;
            } else if (!sole.equalsIgnoreCase(id)) {
                return "";
            }
        }
        return sole;
    }

    static boolean isGameTarget(String target, String gameServer) {
        return target != null && gameServer != null && !gameServer.isBlank() && target.equalsIgnoreCase(gameServer);
    }

    static boolean allows(String source, String target, NetworkSettings settings, String gameServer) {
        return allows(source, target, settings, gameServer, "");
    }

    static boolean allows(String source, String target, NetworkSettings settings, String gameServer, String devServer) {
        if (settings == null || target == null) return false;
        if (target.equalsIgnoreCase(settings.lobbyServer())) return true;
        return source != null && source.equalsIgnoreCase(settings.lobbyServer())
            && (isGameTarget(target, gameServer) || isGameTarget(target, devServer));
    }

    static boolean allowsPreConnect(String source, String target, NetworkSettings settings, String gameServer,
                                    boolean pendingGameConnection) {
        return allowsPreConnect(source, target, settings, gameServer, "", pendingGameConnection);
    }

    static boolean allowsPreConnect(String source, String target, NetworkSettings settings, String gameServer,
                                    String devServer, boolean pendingGameConnection) {
        boolean isGameOrDev = isGameTarget(target, gameServer) || isGameTarget(target, devServer);
        return allows(source, target, settings, gameServer, devServer)
            && (!isGameOrDev || pendingGameConnection);
    }
}
