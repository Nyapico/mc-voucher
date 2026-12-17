package net.domcraft.domvoucher.command;

import net.domcraft.domvoucher.DomVoucherPlugin;
import net.domcraft.domvoucher.ItemRules;
import net.domcraft.domvoucher.Msg;
import net.domcraft.domvoucher.menu.AdminMenus;
import net.domcraft.domvoucher.model.Ticket;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** /voucher | /voucher give <ID> <player> [枚数] | /voucher reload */
public final class VoucherCommand implements TabExecutor {
    private static final int MAX_GIVE = 2304;
    private final DomVoucherPlugin plugin;

    public VoucherCommand(DomVoucherPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission(AdminMenus.PERMISSION)) {
            Msg.send(sender, "&c権限がありません。");
            return true;
        }
        if (args.length == 0) {
            if (!(sender instanceof Player p)) {
                Msg.send(sender, "使い方: /voucher give <ID> <player> [枚数] | /voucher reload");
                return true;
            }
            plugin.adminMenus().openList(p, 0);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "give" -> give(sender, args);
            case "reload" -> {
                Msg.send(sender, "&7読み直しています…");
                plugin.reloadAll(() -> Msg.send(sender, plugin.isReady()
                        ? "&a読み直しました（券 " + plugin.cache().all().size() + " 件。数はメインへの反映後の値）"
                        : "&cDB に接続できません。コンソールを見てください。"));
            }
            default -> {
                Msg.send(sender, "&f/voucher &7… 券の一覧・編集");
                Msg.send(sender, "&f/voucher give <ID> <player> [枚数] &7… 券を渡す");
                Msg.send(sender, "&f/voucher reload &7… config と券を読み直す");
            }
        }
        return true;
    }

    private void give(CommandSender sender, String[] args) {
        if (args.length < 3) {
            Msg.send(sender, "使い方: /voucher give <ID> <player> [枚数]");
            return;
        }
        Ticket t = plugin.cache().get(args[1]);
        if (t == null) {
            Msg.send(sender, "&c券「" + args[1] + "」はありません。");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[2]);
        if (target == null) {
            Msg.send(sender, "&c" + args[2] + " はこの台にいません。");
            return;
        }
        int n = 1;
        if (args.length >= 4) {
            try {
                n = Integer.parseInt(args[3]);
            } catch (NumberFormatException e) {
                n = -1;
            }
            if (n < 1 || n > MAX_GIVE) {
                Msg.send(sender, "&c枚数は 1〜" + MAX_GIVE + " で指定してください。");
                return;
            }
        }
        ItemStack one = ItemRules.ticketItem(t, 1);
        int dropped = ItemRules.giveOrDrop(target, one, n);
        Msg.send(sender, "&a" + target.getName() + " に券「" + t.id() + "」を " + n + " 枚渡しました"
                + (dropped > 0 ? "（" + dropped + " 枚は足元）" : "") + (t.enabled() ? "" : " &e※この券は無効です"));
        plugin.getLogger().info("give: " + sender.getName() + " -> " + target.getName() + " " + t.id() + " x" + n);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (!sender.hasPermission(AdminMenus.PERMISSION)) return out;
        if (args.length == 1) {
            for (String s : List.of("give", "reload")) if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(s);
        } else if (args.length == 2 && args[0].equalsIgnoreCase("give")) {
            for (Ticket t : plugin.cache().all()) if (t.id().startsWith(args[1])) out.add(t.id());
        } else if (args.length == 3 && args[0].equalsIgnoreCase("give")) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT))) out.add(p.getName());
            }
        }
        out.sort(String::compareTo);
        return out;
    }
}
