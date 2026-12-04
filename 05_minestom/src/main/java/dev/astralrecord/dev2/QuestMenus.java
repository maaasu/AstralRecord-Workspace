package dev.astralrecord.dev2;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

final class QuestMenus {
    @FunctionalInterface interface Work { Runnable run(UUID player, UUID account, UUID lease, int limit, String language) throws IOException; }
    @FunctionalInterface interface Dispatch { void submit(Player player, Work work); }
    private record BoardVisit(String board, String npc, BooleanSupplier near) {}
    private enum Change { ACCEPT, ABANDON, REPORT }
    private final QuestService quests;
    private final Dispatch dispatch;
    private final JsonObject ja, en;

    QuestMenus(Path root, QuestService quests, Dispatch dispatch) throws IOException {
        this.quests = quests;
        this.dispatch = dispatch;
        Path dir = root.resolve("config/lang");
        ja = new Gson().fromJson(Files.readString(dir.resolve("quest-ja.json")), JsonObject.class);
        Path english = dir.resolve("quest-en.json");
        en = Files.exists(english) ? new Gson().fromJson(Files.readString(english),JsonObject.class) : new JsonObject();
    }
    void openList(Player player) { open(player,null); }
    void openBoard(Player player, String boardId, String npcId, BooleanSupplier stillNear) {
        open(player,new BoardVisit(boardId,npcId,stillNear));
    }
    private void open(Player p, BoardVisit visit) {
        var old = p.getOpenInventory();
        dispatch.submit(p,(owner,account,lease,limit,lang) -> {
            var page = quests.load(account,limit);
            return () -> {
                if (p.getOpenInventory() == old && near(p,visit,lang)) overview(p,page,lang,visit,1);
            };
        });
    }

    private boolean near(Player p, BoardVisit visit, String lang) {
        if (visit == null || visit.near.getAsBoolean()) return true;
        p.sendMessage(component(msg(lang,"away")));
        return false;
    }

    private void overview(Player p, QuestService.Page page, String lang, BoardVisit visit, int index) {
        var board = visit == null ? null : page.catalog().boards.get(visit.board);
        if (visit != null && board == null) { p.sendMessage(component(msg(lang,"board_missing"))); return; }
        List<QuestCatalog.Entry> entries = new ArrayList<>();
        if (board != null) entries.addAll(board.entries());
        else {
            for (JsonElement value : page.state().getAsJsonArray("activeQuests")) {
                String id = value.getAsJsonObject().get("questId").getAsString();
                if (page.catalog().quests.containsKey(id)) {
                    int n = entries.size();
                    entries.add(new QuestCatalog.Entry(id, n / 28 + 1, n % 28));
                }
            }
        }
        int max = entries.stream().mapToInt(QuestCatalog.Entry::page).max().orElse(1);
        int shown = Math.min(index,max);
        String title = board == null ? msg(lang,"list") : board.name();
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_6_ROW,component(title + (max > 1 ? " ("+shown+"/"+max+")" : "")));
        Set<Integer> placed = new HashSet<>();
        for (var entry : entries) {
            if (entry.page() != shown) continue;
            int logical = entry.slot();
            if (logical < 0 || logical >= 28 || placed.contains(logical)) {
                logical = 0;
                while (placed.contains(logical) && logical < 28) logical++;
                if (logical == 28) continue;
            }
            placed.add(logical);
            int slot = 10 + logical / 7 * 9 + logical % 7;
            var quest = page.catalog().quests.get(entry.quest());
            var state = page.status(quest);
            Runnable click = () -> {
                if (visit != null && state == QuestService.Status.AVAILABLE)
                    change(p,page,lang,visit,shown,quest,Change.ACCEPT);
                else if (visit != null && state == QuestService.Status.READY)
                    change(p,page,lang,visit,shown,quest,Change.REPORT);
                else detail(p,page,lang,visit,shown,quest);
            };
            menu.button(slot,card(page,lang,quest),click);
            if (visit == null) menu.onDrop(slot,() -> confirm(p,page,lang,visit,shown,quest));
        }
        if (entries.isEmpty()) menu.setItemStack(22,item(Material.PAPER,msg(lang,"empty")));
        menu.setItemStack(4,item(Material.BOOK,msg(lang,"count","current",page.count(),"limit",page.limit())));
        if (shown > 1) menu.button(45,item(Material.ARROW,msg(lang,"previous")),() -> overview(p,page,lang,visit,shown-1));
        if (shown < max) menu.button(53,item(Material.ARROW,msg(lang,"next")),() -> overview(p,page,lang,visit,shown+1));
        p.openInventory(menu);
    }

    private void detail(Player p, QuestService.Page page,String lang, BoardVisit visit,int index,QuestCatalog.Quest quest) {
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_3_ROW,component(msg(lang,"detail")));
        menu.setItemStack(13,card(page,lang,quest));
        menu.button(18,item(Material.ARROW,msg(lang,"back")),() -> overview(p,page,lang,visit,index));
        if (page.active(quest.id()) != null)
            menu.button(26,item(Material.BARRIER,msg(lang,"discard")),() -> confirm(p,page,lang,visit,index,quest));
        p.openInventory(menu);
    }

    private void confirm(Player p,QuestService.Page page,String lang,BoardVisit visit,int index,QuestCatalog.Quest quest) {
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_3_ROW,component(msg(lang,"confirm")));
        menu.setItemStack(13,card(page,lang,quest));
        menu.button(11,item(Material.LIME_DYE,msg(lang,"cancel")),() -> detail(p,page,lang,visit,index,quest));
        menu.button(15,item(Material.RED_DYE,msg(lang,"discard")),() -> change(p,page,lang,visit,index,quest,Change.ABANDON));
        p.openInventory(menu);
    }

    private void change(Player p,QuestService.Page old,String language,BoardVisit visit,int index,QuestCatalog.Quest quest,Change change) {
        if (!near(p,visit,language)) return;
        var inventory = p.getOpenInventory();
        dispatch.submit(p,(owner,account,lease,limit,lang) -> {
            if (!account.toString().equalsIgnoreCase(old.state().get("accountId").getAsString()))
                return () -> { if (p.getOpenInventory()==inventory) openList(p); };
            if (lease == null) return () -> p.sendMessage(component(msg(lang,"read_only")));
            QuestService.Page result = switch(change) {
                case ACCEPT -> quests.accept(owner,account,lease,limit,old.version(),visit.board,visit.npc,quest.id());
                case ABANDON -> quests.abandon(owner,account,lease,limit,old.version(),quest.id());
                case REPORT -> quests.report(owner,account,lease,limit,old.version(),visit.board,visit.npc,quest.id());
            };
            return () -> {
                if (result.notice()!=null) p.sendMessage(component(msg(lang,result.notice())));
                if (p.getOpenInventory()==inventory && near(p,visit,lang)) overview(p,result,lang,visit,index);
            };
        });
    }

    private ItemStack card(QuestService.Page page,String lang,QuestCatalog.Quest quest) {
        List<Component> lore = new ArrayList<>();
        quest.description().forEach(line -> lore.add(component(line)));
        String state = msg(lang,"status_"+page.status(quest).name().toLowerCase(Locale.ROOT),"seconds",page.remaining(quest.id()));
        lore.add(component(msg(lang,"state","status",state)));
        JsonObject active = page.active(quest.id());
        for (var o : quest.objectives()) {
            lore.add(component(msg(lang,"objective","label",o.label(),"current",QuestService.progress(active,o.id()),"required",o.amount())));
            if (o.level()!=null) lore.add(component(msg(lang,"target_level","level",o.level())));
        }
        if (!quest.requirements().isEmpty()) lore.add(component(msg(lang,"requirements")));
        for (var item : quest.requirements())
            lore.add(component(msg(lang,item.consume()?"consume":"keep","name",item.name(),"amount",item.amount())));
        if (quest.hasRewards()) lore.add(component(msg(lang,"rewards")));
        if (quest.exp()>0) lore.add(component(msg(lang,"exp","amount",quest.exp())));
        if (quest.gold()>0) lore.add(component(msg(lang,"gold","amount",quest.gold())));
        for (var item : quest.rewards()) lore.add(component(msg(lang,"item","name",item.name(),"amount",item.amount())));
        Material icon = Material.fromKey(quest.icon().toLowerCase(Locale.ROOT));
        return item(icon == null ? Material.PAPER : icon,quest.name()).withLore(lore);
    }

    private String msg(String lang,String key,Object... args) {
        String template = ("en".equals(lang) && en.has(key) ? en : ja).get(key).getAsString();
        for (int i=0; i<args.length; i+=2) template = template.replace("{"+args[i]+"}",String.valueOf(args[i+1]));
        return template;
    }
    private static Component component(String text) {
        return LegacyComponentSerializer.legacyAmpersand().deserialize(text.replace('§','&')).decoration(TextDecoration.ITALIC,false);
    }
    private static ItemStack item(Material material,String name) { return ItemStack.of(material).withCustomName(component(name)); }
}
