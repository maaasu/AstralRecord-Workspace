package dev.astralrecord.dev2.core;

import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.effect.DiagnosticParticles;
import dev.astralrecord.dev2.feature.effect.ParticlePreview;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandContext;
import net.minestom.server.command.builder.CommandExecutor;
import net.minestom.server.command.builder.arguments.ArgumentWord;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.sound.SoundEvent;

/** 共有 API で許可された管理者へ、パーティクルとサウンドの確認操作を提供する。 */
final class DiagnosticEffectCommands {
    private static final int MAX_PARTICLES = 256;
    private static final int MAX_SECONDS = 300;
    private static final float MIN_VOLUME = 0f;
    private static final float MAX_VOLUME = 10f;
    private static final float MIN_PITCH = 0.5f;
    private static final float MAX_PITCH = 2f;
    private static final float DEFAULT_SOUND_PARAMETER = 1f;
    private static final Map<String, SoundEvent> SOUNDS = SoundEvent.values().stream()
            .collect(Collectors.toUnmodifiableMap(DiagnosticEffectCommands::soundName, Function.identity()));
    private static final List<String> SOUND_NAMES = SOUNDS.keySet().stream().sorted().toList();

    private final PlayerSessions sessions;
    private final AstralApi api;

    private DiagnosticEffectCommands(PlayerSessions sessions, AstralApi api) {
        this.sessions = sessions;
        this.api = api;
    }

    static DiagnosticEffectCommands register(PlayerSessions sessions, AstralApi api) {
        var commands = new DiagnosticEffectCommands(sessions, api);
        MinecraftServer.getCommandManager().register(commands.particleCommand(), commands.soundCommand());
        return commands;
    }

    /** 初回参加時に候補公開用の権限を取得する。実行時の権限判定には使わない。 */
    void refreshAccess(Player player, Session session) {
        requestAccess(player, session, failure -> {});
    }

    private Command particleCommand() {
        var id = suggestedWord("id", 1, input -> DiagnosticParticles.ids());
        var amount = suggestedWord("amount", 2, input -> DiagnosticParticles.find(input[1]) != null
                ? List.of("1", "8", "16", "32", "64", "128", "256") : List.of());
        var seconds = suggestedWord("seconds", 3, input ->
                DiagnosticParticles.find(input[1]) != null && particleInteger(input[2], MAX_PARTICLES) != null
                        ? List.of("1", "5", "10", "30", "60", "300") : List.of());
        return configure(new Command("particle", "p"), "command_particle_usage", this::particle, id, amount, seconds);
    }

    private Command soundCommand() {
        var sound = suggestedWord("sound", 1, input -> SOUND_NAMES);
        var volume = suggestedWord("volume", 2, input -> findSound(input[1]) != null
                ? List.of("0.0", "0.25", "0.5", "1.0", "2.0", "5.0", "10.0") : List.of());
        var pitch = suggestedWord("pitch", 3, input ->
                findSound(input[1]) != null && between(finiteFloat(input[2]), MIN_VOLUME, MAX_VOLUME)
                        ? List.of("0.5", "0.75", "1.0", "1.25", "1.5", "2.0") : List.of());
        return configure(new Command("sound"), "command_sound_usage", this::sound, sound, volume, pitch);
    }

    private Command configure(Command command, String usage, Effect effect,
                              ArgumentWord first, ArgumentWord second, ArgumentWord third) {
        // コマンドツリーの構築時だけキャッシュで絞り、手入力は最新の権限を確認する。
        command.setCondition((sender, input) ->
                sender instanceof Player player && (input != null || canSeeCommands(player)));
        CommandExecutor run = (sender, context) -> execute(sender, context, usage, effect);
        command.setDefaultExecutor(run);
        command.addSyntax(run, first);
        command.addSyntax(run, first, second);
        command.addSyntax(run, first, second, third);
        return command;
    }

    private ArgumentWord suggestedWord(String name, int index, Function<String[], List<String>> candidates) {
        var argument = Word(name);
        argument.setSuggestionCallback((sender, context, suggestion) -> {
            if (!(sender instanceof Player player) || !canSeeCommands(player)) return;
            String input = suggestion.getInput();
            String[] tokens = input.split(" +");
            if (tokens.length != index + 1) return;
            // Minestom は末尾の空引数を NUL に置き換えて補完する。
            String partial = tokens[index].replace("\0", "");
            String prefix = partial.replace('-', '_').toLowerCase(Locale.ROOT);
            suggestion.setLength(partial.length());
            candidates.apply(tokens).stream()
                    .filter(candidate -> candidate.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .forEach(candidate -> suggestion.addEntry(new SuggestionEntry(candidate)));
        });
        return argument;
    }

    private boolean canSeeCommands(Player player) {
        var session = sessions.get(player);
        return session != null && player.isOnline() && !session.transferring && session.diagnosticEffectsAuthorized;
    }

    private void execute(CommandSender sender, CommandContext context, String usage, Effect effect) {
        if (!(sender instanceof Player player)) return;
        var session = sessions.get(player);
        var instance = player.getInstance();
        if (session == null || session.transferring || !player.isOnline() || instance == null) return;
        if (session.joining) {
            send(player, session, "inventory_loading");
            return;
        }
        var origin = new Origin(instance, player.getPosition(), player.getEyeHeight(), session.diagnosticWorldChanges);
        String[] input = context.getInput().strip().split("\\s+");
        boolean accepted = requestAccess(player, session, failure -> {
            if (!origin.isCurrent(player, session)) {
                send(player, session, "command_effect_world_changed");
            } else if (failure != null) {
                send(player, session, failure);
            } else if (input.length < 2 || input.length > 4) {
                send(player, session, usage);
            } else {
                effect.run(player, session, origin, input);
            }
        });
        if (!accepted) send(player, session, "request_pending");
    }

    /** API 照会は接続キューで直列に行い、現行接続への適用だけを tick へ戻す。 */
    private boolean requestAccess(Player player, Session session, Consumer<String> result) {
        return sessions.submit(session, () -> {
            if (!sessions.isCurrent(player, session) || session.transferring) return;
            String failure = permissionFailure(player);
            sessions.onTick(player, session, () -> {
                if (session.transferring) return;
                boolean authorized = failure == null;
                if (session.diagnosticEffectsAuthorized != authorized) {
                    session.diagnosticEffectsAuthorized = authorized;
                    player.sendPacket(MinecraftServer.getCommandManager().createDeclareCommandsPacket(player));
                }
                result.accept(failure);
            });
        });
    }

    private String permissionFailure(Player player) {
        try {
            return api.hasAdministratorPermission(player.getUuid()) ? null : "command_effect_denied";
        } catch (IOException | RuntimeException unavailable) {
            return "command_effect_permission_unavailable";
        }
    }

    private void particle(Player player, Session session, Origin origin, String[] input) {
        var definition = DiagnosticParticles.find(input[1]);
        if (definition == null) {
            send(player, session, "P_6901", Component.text(input[1]));
            return;
        }
        Integer amount = input.length > 2 ? particleInteger(input[2], MAX_PARTICLES) : Integer.valueOf(1);
        if (amount == null) {
            send(player, session, "P_6902", Component.text(MAX_PARTICLES));
            return;
        }
        Integer seconds = input.length > 3 ? particleInteger(input[3], MAX_SECONDS) : Integer.valueOf(0);
        if (seconds == null) {
            send(player, session, "P_6904", Component.text(MAX_SECONDS));
            return;
        }

        Pos center = origin.position().add(0, origin.eyeHeight(), 0).add(origin.position().direction().mul(3));
        ParticlePreview.show(origin.instance(), center, definition, amount, seconds,
                () -> sessions.isCurrent(player, session) && player.isOnline() && !session.transferring
                        && session.diagnosticEffectsAuthorized && origin.isCurrent(player, session));
        send(player, session, "P_6900", Component.text(definition.id()), Component.text(amount), Component.text(seconds));
    }

    private void sound(Player player, Session session, Origin origin, String[] input) {
        SoundEvent event = findSound(input[1]);
        if (event == null) {
            send(player, session, "P_6931", Component.text(input[1]));
            return;
        }
        Float volume = input.length > 2
                ? soundParameter(player, session, input[2], "音量", MIN_VOLUME, MAX_VOLUME)
                : Float.valueOf(DEFAULT_SOUND_PARAMETER);
        if (volume == null) return;
        Float pitch = input.length > 3
                ? soundParameter(player, session, input[3], "ピッチ", MIN_PITCH, MAX_PITCH)
                : Float.valueOf(DEFAULT_SOUND_PARAMETER);
        if (pitch == null) return;
        Pos position = origin.position();
        double distance = 16 * Math.max(1f, volume);
        var packet = new SoundEffectPacket(event, Sound.Source.PLAYER, position, volume, pitch,
                ThreadLocalRandom.current().nextLong());
        origin.instance().getEntityTracker().nearbyEntities(position, distance, EntityTracker.Target.PLAYERS, viewer -> {
            if (viewer.isOnline() && viewer.getInstance() == origin.instance()
                    && viewer.getPosition().distanceSquared(position) < distance * distance) {
                viewer.sendPacket(packet);
            }
        });
        send(player, session, "P_6930", Component.text(soundName(event)),
                Component.text(Float.toString(volume)), Component.text(Float.toString(pitch)));
    }

    private static Integer particleInteger(String input, int max) {
        try {
            int value = Integer.parseInt(input);
            return value >= 1 && value <= max ? value : null;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private static SoundEvent findSound(String name) {
        return SOUNDS.get(name.toUpperCase(Locale.ROOT));
    }

    private static String soundName(SoundEvent event) {
        return event.key().value().replace('.', '_').replace('-', '_').toUpperCase(Locale.ROOT);
    }

    private Float soundParameter(Player player, Session session, String input, String label, float min, float max) {
        Float value = finiteFloat(input);
        if (value == null) {
            send(player, session, "P_6932", Component.text(label));
        } else if (!between(value, min, max)) {
            send(player, session, "P_6933", Component.text(label),
                    Component.text(Float.toString(min)), Component.text(Float.toString(max)));
        } else {
            return value;
        }
        return null;
    }

    private static Float finiteFloat(String input) {
        try {
            float value = Float.parseFloat(input);
            return Float.isFinite(value) ? value : null;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private static boolean between(Float value, float min, float max) {
        return value != null && value >= min && value <= max;
    }

    private void send(Player player, Session session, String key, Component... values) {
        api.messages().sendSystem(player, session.language, key, values);
    }

    @FunctionalInterface
    private interface Effect {
        void run(Player player, Session session, Origin origin, String[] input);
    }

    private record Origin(Instance instance, Pos position, double eyeHeight, long worldChanges) {
        boolean isCurrent(Player player, Session session) {
            return player.getInstance() == instance && session.diagnosticWorldChanges == worldChanges;
        }
    }
}
