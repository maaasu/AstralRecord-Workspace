package dev.astralrecord.server.feature.economy.loginbonus;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.quest.service.QuestService.RewardUnavailable;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import dev.astralrecord.server.core.GameEvents;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.quest.guide.GuideActions;
import dev.astralrecord.server.feature.inventory.InventoryActions;

public final class LoginBonusActions {
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final InventoryActions inventories;
    private final GuideActions guide;
    private final Clock clock = Clock.systemUTC();
    private final java.util.Set<UUID> claiming = ConcurrentHashMap.newKeySet();

    public LoginBonusActions(AstralApi api, PlayerSessions sessions, InventoryActions inventories, GuideActions guide) {
        this.api = api;
        this.sessions = sessions;
        this.inventories = inventories;
        this.guide = guide;
    }

    public void open(Player player) {
        open(player, YearMonth.from(LoginBonusRewards.today(clock)), () -> true, true);
    }

    public void visit(Worlds worlds, MasterData masters, Player player, Entity entity, String click) {
        var npc = worlds.npc(entity);
        if (npc != null && npc.has("template") && GameEvents.economyNpcInRange(player, entity)
                && masters.snapshot().loginBonusForNpc(npc.get("template").getAsString(), click))
            openFromNpc(player, () -> worlds.npc(entity) == npc && GameEvents.economyNpcInRange(player, entity));
    }

    public void openFromNpc(Player player, BooleanSupplier reachable) {
        open(player, YearMonth.from(LoginBonusRewards.today(clock)), reachable, true);
    }

    private void open(Player player, YearMonth month) {
        open(player, month, () -> true, false);
    }

    private void open(Player player, YearMonth month, BooleanSupplier reachable, boolean initial) {
        if (!reachable.getAsBoolean()) return;
        var session = sessions.get(player);
        if (session == null || session.character == null) return;
        var account = session.character.accountId();
        var current = currentCharacter(player, session, account);
        if (!current.getAsBoolean()) return;
        var page = BedrockInventoryBridge.watchPageRequest(player);
        if (!sessions.submit(session, () -> {
            if (!current.getAsBoolean()) return;
            try {
                var dates = api.loginBonusClaimDates(account, month);
                sessions.onTick(player, session, () -> {
                    if (!current.getAsBoolean() || !page.getAsBoolean() || !reachable.getAsBoolean()) return;
                    var source = new ActionMenu[1];
                    var names = inventories.definitions(session);
                    var rendered = LoginBonusCalendar.render(month, LoginBonusRewards.today(clock), dates,
                            session.character.level(), id -> {
                                var item = names.item(id);
                                var name = item == null ? null : item.get("name");
                                return rewardLabel(id, name, key -> api.messages().component(session.language, key));
                            }, next -> {
                                if (!menuCurrent(player, current, source[0])) return;
                                GuiSound.PAGE.play(player);
                                open(player, next);
                            }, date -> claim(player, session, account, current, source[0], date), date -> {
                                if (!menuCurrent(player, current, source[0])) return;
                                GuiSound.DENY.play(player);
                                if (date.equals(LoginBonusRewards.today(clock)) && dates.contains(date))
                                    message(player, session, "P_5075");
                            },
                            () -> LoginBonusRewards.today(clock));
                    source[0] = rendered;
                    var previous = BedrockInventoryBridge.page(player.getOpenInventory());
                    if (!BedrockInventoryBridge.isBedrock(player) && previous instanceof ActionMenu same
                            && same.refreshFrom(rendered)) source[0] = same;
                    else if (BedrockInventoryBridge.open(player, rendered) != null && initial) GuiSound.OPEN.play(player);
                });
            } catch (IOException | RuntimeException failure) {
                ServerExceptions.report("LoginBonusActions#open", failure);
                sessions.onTick(player, session, () -> {
                    if (current.getAsBoolean() && page.getAsBoolean() && reachable.getAsBoolean())
                        message(player, session, "P_5074");
                });
            }
        })) message(player, session, "request_pending");
    }

    public static Component rewardLabel(String id, com.google.gson.JsonElement masterName,
                                 java.util.function.Function<String, Component> translate) {
        if (masterName != null && masterName.isJsonPrimitive() && !masterName.getAsString().isBlank())
            return LegacyComponentSerializer.legacyAmpersand().deserialize(masterName.getAsString().replace('§', '&'));
        return switch (id) {
            case "99a00001" -> translate.apply("currency_name_99a00001");
            case "99a00008" -> translate.apply("currency_name_astrald");
            case LoginBonusRewards.FREYA_ORB -> translate.apply("login_bonus_freya");
            default -> Component.text(id);
        };
    }

    public static Component fridayStorageNotice(MessageCatalog messages, String language,
                                        com.google.gson.JsonElement masterName, int amount) {
        Component name = rewardLabel(LoginBonusRewards.FREYA_ORB, masterName, key -> {
            try {
                return messages.component(language, key);
            } catch (IllegalArgumentException missing) {
                return Component.text("フレイヤのオーブ");
            }
        });
        try {
            return messages.system(language, "P_5078", name, Component.text(amount));
        } catch (IllegalArgumentException missing) {
            // 報酬は確定済み。旧辞書で表示だけに失敗しても案内とカレンダー更新を止めない。
            var colors = LegacyComponentSerializer.legacyAmpersand();
            return colors.deserialize("&8[&6AstralRecord&8]&r &aログインボーナスの").append(name)
                    .append(colors.deserialize("&aを&f" + amount + "個&aストレージに送りました。"));
        }
    }

    private void claim(Player player, PlayerSessions.Session session, UUID account, BooleanSupplier current,
                       ActionMenu source, LocalDate date) {
        if (!menuCurrent(player, current, source)) return;
        if (!date.equals(LoginBonusRewards.today(clock))) {
            open(player);
            return;
        }
        if (!claiming.add(account)) {
            GuiSound.DENY.play(player);
            return;
        }
        var month = YearMonth.from(date);
        var page = BedrockInventoryBridge.watchPageRequest(player);
        var operation = UUID.randomUUID();
        var rejectionReported = new AtomicBoolean();
        Runnable rejected = () -> {
            if (rejectionReported.compareAndSet(false, true))
                feedback(player, session, current, page, month, "P_5074");
        };
        if (!sessions.submit(session, () -> {
            try {
                if (!current.getAsBoolean()) return;
                if (api.loginBonusClaimDates(account, month).contains(date)) {
                    feedback(player, session, current, page, month, "P_5075");
                    return;
                }
                inventories.saveLoginBonus(player, session, account, operation, date, clock, current, storedFreya ->
                        sessions.onTick(player, session, () -> {
                            if (!current.getAsBoolean()) return;
                            if (storedFreya > 0) {
                                var item = inventories.definitions(session).item(LoginBonusRewards.FREYA_ORB);
                                player.sendMessage(fridayStorageNotice(api.messages(), session.language,
                                        item == null ? null : item.get("name"), storedFreya));
                            }
                            guide.record(player, "LOGIN_BONUS_CLAIMED", null);
                            GuiSound.SUCCESS.play(player);
                            if (page.getAsBoolean()) open(player, month);
                        }), rejected);
            } catch (RewardUnavailable unavailable) {
                if ("login_date_changed".equals(unavailable.getMessage())) {
                    sessions.onTick(player, session, () -> {
                        if (current.getAsBoolean() && page.getAsBoolean()) open(player);
                    });
                } else {
                    feedback(player, session, current, page, month, claimFailureMessage(unavailable.getMessage()));
                }
            } catch (IOException | RuntimeException failed) {
                ServerExceptions.report("LoginBonusActions#claim", failed);
                if (!session.inventory.rewardPending(operation)) rejected.run();
                else sessions.onTick(player, session, () -> {
                    if (current.getAsBoolean()) message(player, session, "request_pending");
                });
            } finally {
                claiming.remove(account);
            }
        })) {
            claiming.remove(account);
            message(player, session, "request_pending");
        }
    }

    public static String claimFailureMessage(String reason) {
        if ("reward_pending".equals(reason)) return "request_pending";
        if ("reward_no_space".equals(reason)) return "login_bonus_no_space";
        return "P_5074";
    }

    private void feedback(Player player, PlayerSessions.Session session, BooleanSupplier current, BooleanSupplier page,
                          YearMonth month, String key) {
        sessions.onTick(player, session, () -> deliverClaimFailure(current, page, () -> {
            GuiSound.DENY.play(player);
            if (key != null) message(player, session, key);
        }, () -> open(player, month)));
    }

    public static void deliverClaimFailure(BooleanSupplier current, BooleanSupplier page, Runnable feedback, Runnable refresh) {
        if (!current.getAsBoolean()) return;
        feedback.run();
        if (page.getAsBoolean()) refresh.run();
    }

    private static boolean menuCurrent(Player player, BooleanSupplier current, ActionMenu source) {
        return source != null && current.getAsBoolean()
                && BedrockInventoryBridge.page(player.getOpenInventory()) == source;
    }

    private BooleanSupplier currentCharacter(Player player, PlayerSessions.Session session, UUID account) {
        long generation = session.characterGeneration;
        return () -> {
            var character = session.character;
            return sessions.isCurrent(player, session) && player.isOnline() && !session.reloading
                    && !session.joining && !session.transferring && session.characterGeneration == generation
                    && character != null && character.gameplay() && account.equals(character.accountId())
                    && player.getGameMode() == GameMode.ADVENTURE;
        };
    }

    private void message(Player player, PlayerSessions.Session session, String key) {
        api.messages().sendSystem(player, session.language, key);
    }
}
