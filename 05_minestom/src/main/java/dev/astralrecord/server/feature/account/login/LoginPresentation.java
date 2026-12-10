package dev.astralrecord.server.feature.account.login;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.account.character.CharacterLoad;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/** 通常参加専用。再照会やキャラクター更新では開始せず、ゲームスレッドから完了させる。 */
public final class LoginPresentation {
    private static final LegacyComponentSerializer COLORS = LegacyComponentSerializer.legacyAmpersand();
    private static final Title.Times TITLE_TIME = Title.Times.times(Duration.ZERO, Duration.ofSeconds(6), Duration.ofMillis(500));
    private static final String WEBSITE = "https://astralrecord.com/";
    private final MessageCatalog messages;
    private final MasterData masters;

    public LoginPresentation(Path root, MasterData masters) throws IOException {
        this.masters = masters;
        messages = MessageCatalog.load(root).requireKeys("prefix", "loading", "loaded", "loading_title",
                "joined", "terms", "same_ip", "login_unread", "user_missing", "no_selection", "selected_missing",
                "failure", "class_tag", "unknown_class", "channel", "slot", "level", "max");
    }

    public LoginPresentation(Path root) throws IOException { this(root, null); }

    public static final class Attempt {
        private final Audience player;
        private final UUID id;
        private final Supplier<String> language;
        private final long started;
        private boolean finished;
        private Task reminder;

        private Attempt(Audience player, UUID id, Supplier<String> language, long started) {
            this.player = player;
            this.id = id;
            this.language = language;
            this.started = started;
        }
    }

    public Attempt begin(Player player, Supplier<String> language) {
        Attempt attempt = begin(player, player.getUuid(), language, System.nanoTime());
        attempt.reminder = MinecraftServer.getSchedulerManager().scheduleTask(() -> {
            if (attempt.finished || !player.isOnline()) { cancel(attempt); return; }
            loadingTitle(attempt);
        }, TaskSchedule.tick(100), TaskSchedule.tick(100));
        return attempt;
    }

    Attempt begin(Audience player, UUID id, Supplier<String> language, long started) {
        Attempt a = new Attempt(player, id, language, started);
        String initial = language.get();
        system(a.player, initial, line(initial, "loading"));
        loadingTitle(a);
        return a;
    }

    private void loadingTitle(Attempt a) {
        String language = a.language.get();
        a.player.showTitle(Title.title(line(language,"loading_title"),line(language,"loading"),TITLE_TIME));
    }

    public void ready(Attempt a, CharacterState character, int slotIndex, Boolean sameIp,
                      Consumer<Component> broadcast) {
        if (a == null || a.finished) return;
        if (!a.id.equals(character.playerId()) || slotIndex < 0) {
            failed(a, CharacterLoad.Status.OWNER_MISMATCH);
            return;
        }
        JsonObject job = masters == null ? null : masters.snapshot().characterClass(character.classId());
        Component label = accountLabel(a.language.get(), character.name(), slotIndex, character.mode(),
                character.className(), character.classLevel(), job);
        complete(a, label, sameIp, broadcast, System.nanoTime());
    }

    Component accountLabel(String language, String name, int slotIndex, int mode, String className, int level, JsonObject job) {
        Component result = line(language, "channel", Component.text("Dev2"));
        if (mode != 2) {
            String shortName = job != null && job.has("shortName") && !job.get("shortName").isJsonNull()
                    ? job.get("shortName").getAsString() : className;
            boolean maximum = job != null && job.has("maxLevel") && !job.get("maxLevel").isJsonNull()
                    && level >= job.get("maxLevel").getAsInt();
            Component classLabel = shortName == null || shortName.isBlank() ? line(language,"unknown_class") : COLORS.deserialize(shortName);
            result = result.append(line(language, "class_tag", classLabel,
                    maximum ? line(language,"max") : line(language,"level", Component.text(level)))).appendSpace();
        }
        return result.append(Component.text(name)).append(line(language, "slot", Component.text(slotIndex)).decoration(TextDecoration.BOLD, false));
    }

    void complete(Attempt a, Component label, Boolean sameIp, Consumer<Component> broadcast, long now) {
        if (!finish(a)) return;
        String language = a.language.get();
        broadcast.accept(line(language,"joined",label));
        a.player.clearTitle();
        long elapsed = Math.max(0, TimeUnit.NANOSECONDS.toMillis(now - a.started));
        system(a.player, language, line(language,"loaded",Component.text(elapsed)));
        Component terms = line(language,"terms").replaceText(builder -> builder.matchLiteral(WEBSITE)
                .replacement((match, text) -> text.clickEvent(ClickEvent.openUrl(WEBSITE))));
        system(a.player, language, terms);
        if (Boolean.TRUE.equals(sameIp)) system(a.player, language, line(language,"same_ip"));
    }

    /** 実際に未読メールがある場合だけ、メール一覧への入口を表示する。 */
    public void unread(Audience player, String language, int count) {
        if (count <= 0) return;
        system(player, language, line(language, "login_unread", Component.text(count))
                .clickEvent(ClickEvent.runCommand("/menu mail")));
    }

    public void failed(Attempt a, CharacterLoad.Status status) {
        if (!finish(a)) return;
        a.player.clearTitle();
        String key = status == null ? "failure" : switch (status) {
            case USER_NOT_FOUND -> "user_missing";
            case NO_SELECTION -> "no_selection";
            case SELECTED_UNAVAILABLE, OWNER_MISMATCH -> "selected_missing";
            case READY -> "failure";
        };
        String language = a.language.get();
        system(a.player, language, line(language,key));
    }

    public void cancel(Attempt a) { finish(a); }

    private static boolean finish(Attempt a) {
        if (a == null || a.finished) return false;
        a.finished = true;
        if (a.reminder != null) a.reminder.cancel();
        return true;
    }

    private void system(Audience player, String language, Component message) {
        player.sendMessage(line(language,"prefix").appendSpace().append(message));
    }

    private Component line(String language, String key, Component... values) {
        return MessageCatalog.insert(COLORS.deserialize(messages.text(language, key)), values);
    }
}
