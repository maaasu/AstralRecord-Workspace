package dev.astralrecord.server.feature.economy.mail;

import dev.astralrecord.server.feature.economy.mail.MailMenus.ClaimResult;
import dev.astralrecord.server.feature.quest.service.QuestService.RewardUnavailable;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.minestom.server.entity.Player;
import dev.astralrecord.server.core.DialogMainMenus;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.InventoryActions;

public final class MailActions {
    private record ClaimKey(UUID account, String mailId) {}

    @FunctionalInterface
    public interface GuideSignal { void record(Player player, String type, String id); }

    private final AstralApi api;
    private final PlayerSessions sessions;
    private final MailMenus menus;
    private final Set<ClaimKey> claimsInFlight = ConcurrentHashMap.newKeySet();
    private final Set<ClaimKey> completedClaims = ConcurrentHashMap.newKeySet();
    private GuideSignal guideSignal = (player, type, id) -> {};
    public InventoryActions inventories;

    public MailActions(Path root, AstralApi api, PlayerSessions sessions, MasterData masters) throws IOException {
        this.api = api;
        this.sessions = sessions;
        this.menus = new MailMenus(root, api.mailService(), this::submit, id -> masters.snapshot().item(id),
                player -> {
                    var session = sessions.get(player);
                    return session != null && session.guiPackReady;
                }, this::claim,
                player -> DialogMainMenus.prefersSubDialogs(player, sessions.get(player)));
    }

    public void guideSignals(GuideSignal signal) { this.guideSignal = signal; }

    public void open(Player player) {
        open(player, null);
    }

    public void open(Player player, Runnable back) {
        var session = sessions.get(player);
        if (session == null || session.reloading || session.transferring) return;
        var character = session.character;
        if (session.joining || character == null) {
            player.sendMessage(Component.text(api.message(session.language, "inventory_loading")));
            return;
        }
        if (!character.gameplay()) {
            player.sendMessage(Component.text(api.message(session.language, "mail_gameplay_required")));
            return;
        }
        long generation = session.characterGeneration;
        var context = new MailMenus.Context(
                character.accountId(),
                character.playerId(),
                session.language,
                () -> {
                    var current = session.character;
                    return sessions.isCurrent(player, session) && session.characterGeneration == generation
                            && current != null && current.gameplay() && character.accountId().equals(current.accountId())
                            && !session.joining && !session.reloading && !session.transferring;
                });
        menus.openList(player, context, back);
    }

    public ClaimResult claim(Player player, MailMenus.Context context, MailService.Entry mail, Consumer<ClaimResult> settled) {
        var session = sessions.get(player);
        if (session == null || !context.current().getAsBoolean()) return ClaimResult.FAILED;
        var key = new ClaimKey(context.accountId(), mail.id());
        if (completedClaims.contains(key)) return ClaimResult.READ;
        if (!claimsInFlight.add(key)) return ClaimResult.BUSY;
        try {
            // 本文を開くワーカーが再取得した最新行を使う。
            if (mail.read() || completedClaims.contains(key)) {
                completedClaims.add(key);
                return ClaimResult.READ;
            }
            var operation = UUID.randomUUID();
            var outcome = new CompletableFuture<ClaimResult>();
            try {
                inventories.saveMailClaim(player, session, context, operation, mail, granted -> {
                    completedClaims.add(key);
                    if (outcome.complete(granted ? ClaimResult.CLAIMED : ClaimResult.READ) && granted) {
                        sessions.onTick(player, session, () -> {
                            if (context.current().getAsBoolean()) guideSignal.record(player, "MAIL_RECEIVED", mail.id());
                        });
                    }
                }, () -> outcome.complete(ClaimResult.FAILED));
                return outcome.join();
            } catch (RewardUnavailable unavailable) {
                return switch (unavailable.getMessage()) {
                    case "claim_unsupported" -> ClaimResult.UNSUPPORTED;
                    case "reward_no_space" -> ClaimResult.NO_SPACE;
                    case "reward_pending" -> ClaimResult.BUSY;
                    default -> ClaimResult.FAILED;
                };
            } catch (IOException failure) {
                if (!session.inventory.rewardPending(operation)) return ClaimResult.FAILED;
                outcome.thenAccept(result -> sessions.onTick(player, session, () -> settled.accept(result)));
                return ClaimResult.CONFIRMING;
            }
        } finally {
            claimsInFlight.remove(key);
        }
    }

    private boolean submit(Player player, MailMenus.Work work) {
        var session = sessions.get(player);
        if (session == null || session.joining || session.reloading || session.transferring) return false;
        return sessions.submit(session, () -> {
            if (!sessions.isCurrent(player, session)) return;
            Runnable display = work.run();
            if (display != null) sessions.onTick(player, session, display);
        });
    }
}
