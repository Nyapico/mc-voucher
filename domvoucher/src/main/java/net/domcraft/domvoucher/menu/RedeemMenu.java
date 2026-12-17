package net.domcraft.domvoucher.menu;

import io.papermc.paper.datacomponent.DataComponentTypes;
import net.domcraft.domvoucher.DomVoucherPlugin;
import net.domcraft.domvoucher.ItemRules;
import net.domcraft.domvoucher.Msg;
import net.domcraft.domvoucher.model.Reward;
import net.domcraft.domvoucher.model.Ticket;
import net.domcraft.domvoucher.mpb.MpbSyncGuard;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.List;
import java.util.UUID;
import java.util.logging.Level;

/**
 * プレイヤーの交換 GUI。券を右クリックすると、その券の報酬を並べて開く。
 * 1回目のクリックで「もう一度クリックで交換」の確認状態、同じ報酬の2回目で確定。
 * 確定時にメインスレッドで「同じ手（スロット）に同じ券がある / revision が同じ / MPB 同期中でない」を確認し、
 * 券を1枚減らしてから報酬を渡す。1回の確定で使う券は1枚だけ。
 */
public final class RedeemMenu {
    /** PlayerInventory でのオフハンドの番号 */
    static final int OFFHAND_SLOT = 40;

    private final DomVoucherPlugin plugin;

    public RedeemMenu(DomVoucherPlugin plugin) {
        this.plugin = plugin;
    }

    final class RedeemHolder extends VoucherHolder {
        final String ticketId;
        final long revision;
        final int invSlot;
        final List<Reward> rewards;
        final String title;
        int pending = -1;
        boolean done;

        RedeemHolder(Ticket t, int invSlot) {
            this.ticketId = t.id();
            this.revision = t.revision();
            this.invSlot = invSlot;
            this.rewards = t.rewards();
            this.title = t.name();
        }

        @Override
        void onClick(Player player, InventoryClickEvent e) {
            if (done) return;
            int raw = e.getRawSlot();
            if (raw < 0 || raw >= inventory.getSize() || raw >= rewards.size()) return;
            // 確定は「別々の2回のクリック」だけ。ダブルクリック・shift・数字キー等は数えない
            if (e.getClick() != ClickType.LEFT && e.getClick() != ClickType.RIGHT) return;
            if (pending == raw) {
                confirm(player, this, raw);
            } else {
                pending = raw;
                render(this);
            }
        }
    }

    /** 券の右クリックから呼ぶ。hand は券を持っている手 */
    public void open(Player player, EquipmentSlot hand) {
        PlayerInventory inv = player.getInventory();
        int invSlot = hand == EquipmentSlot.OFF_HAND ? OFFHAND_SLOT : inv.getHeldItemSlot();
        String id = ItemRules.ticketId(inv.getItem(invSlot));
        if (id == null) return;
        Ticket t = plugin.isReady() ? plugin.cache().get(id) : null;
        if (t == null || !t.enabled() || t.rewards().isEmpty()) {
            Msg.send(player, "&cこの券は現在使えません。");
            return;
        }
        if (MpbSyncGuard.isLocked(player)) {
            Msg.send(player, "&cデータの同期中です。少し待ってからもう一度使ってください。");
            return;
        }
        RedeemHolder h = new RedeemHolder(t, invSlot);
        int rows = Math.max(1, Math.min(6, (t.rewards().size() + 8) / 9));
        h.inventory = Bukkit.createInventory(h, rows * 9, Msg.c("&8" + t.name()));
        render(h);
        player.openInventory(h.inventory);
    }

    private void render(RedeemHolder h) {
        h.inventory.clear();
        for (int i = 0; i < h.rewards.size() && i < h.inventory.getSize(); i++) {
            h.inventory.setItem(i, icon(h.rewards.get(i), i == h.pending));
        }
    }

    private ItemStack icon(Reward r, boolean pending) {
        ItemStack icon;
        if (r.kind() == Reward.Kind.ITEM) {
            icon = r.item();
            icon.setAmount(Math.max(1, Math.min(r.amount(), icon.getMaxStackSize())));
        } else {
            icon = AdminMenus.button(Material.PAPER, "&f" + r.label());
        }
        AdminMenus.appendLore(icon, Msg.lines(
                "&8――――――――",
                (r.kind() == Reward.Kind.ITEM ? "&7数量: &f" : "&7回数: &f") + r.amount(),
                pending ? "&e&l▶ もう一度クリックで交換" : "&7クリックで選択"));
        if (pending) icon.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
        return icon;
    }

    /** メインスレッド。ここで最終確認してから券を1枚減らし、報酬を渡す */
    private void confirm(Player player, RedeemHolder h, int idx) {
        h.done = true;
        PlayerInventory inv = player.getInventory();
        ItemStack held = inv.getItem(h.invSlot);
        String reason = null;
        Ticket t = plugin.cache().get(h.ticketId);
        if (!ItemRules.isTicket(held, h.ticketId)) {
            reason = "開いたときの手に券がありません。";
        } else if (t == null || !t.enabled()) {
            reason = "この券は現在使えません。";
        } else if (t.revision() != h.revision) {
            reason = "券の内容が変更されました。もう一度開いてください。";
        } else if (idx >= t.rewards().size()) {
            reason = "報酬が見つかりません。もう一度開いてください。";
        } else if (MpbSyncGuard.isLocked(player)) {
            reason = "データの同期中です。少し待ってからもう一度使ってください。";
        }
        if (reason != null) {
            player.closeInventory();
            Msg.send(player, "&c" + reason);
            return;
        }

        // 券を先に1枚減らす
        int amount = held.getAmount();
        if (amount <= 1) {
            inv.setItem(h.invSlot, null);
        } else {
            held.setAmount(amount - 1);
            inv.setItem(h.invSlot, held);
        }

        Reward r = t.rewards().get(idx);
        player.closeInventory();
        String summary = r.summary();
        try {
            if (r.kind() == Reward.Kind.ITEM) {
                int dropped = ItemRules.giveOrDrop(player, r.item(), r.amount());
                Msg.send(player, "&a交換しました: &f" + r.label() + " × " + r.amount());
                if (dropped > 0) {
                    Msg.send(player, "&e持ち物がいっぱいだったので " + dropped + " 個を足元に落としました。");
                    summary += " (drop " + dropped + ")";
                }
            } else {
                String cmd = r.command()
                        .replace("%player%", player.getName())
                        .replace("%uuid%", player.getUniqueId().toString());
                for (int i = 0; i < r.amount(); i++) {
                    boolean ok = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
                    if (!ok) plugin.getLogger().warning("コマンド報酬が失敗を返しました: " + cmd);
                }
                Msg.send(player, "&a交換しました: &f" + Msg.plain(Msg.c(r.label())));
            }
        } catch (RuntimeException e) {
            // 券は既に減っている。ログに残して運営が補填できるようにする
            plugin.getLogger().log(Level.SEVERE, "報酬の付与中に例外（券は消費済み）: " + player.getName()
                    + " ticket=" + h.ticketId + " idx=" + idx, e);
            summary += " (EXCEPTION " + e.getClass().getSimpleName() + ")";
            Msg.send(player, "&c報酬の付与でエラーが起きました。運営に連絡してください。");
        }

        // 交換ログ（非同期。失敗しても交換は取り消さない）
        UUID uuid = player.getUniqueId();
        String name = player.getName();
        String server = plugin.serverName();
        long rev = h.revision;
        String sum = summary;
        plugin.getLogger().info("交換: " + name + " ticket=" + h.ticketId + " rev=" + rev + " idx=" + idx + " " + sum);
        plugin.runDb(() -> {
            try {
                plugin.storage().log(server, uuid, name, h.ticketId, rev, idx, sum);
            } catch (Exception e) {
                plugin.getLogger().warning("交換ログを DB に書けませんでした（交換は成立済み）: " + e.getMessage()
                        + " / " + name + " " + h.ticketId + " idx=" + idx);
            }
        });
    }

    public void closeAll() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (MenuListener.holderOf(p.getOpenInventory().getTopInventory()) instanceof RedeemHolder) p.closeInventory();
        }
    }

    public static boolean isOpen(Player p) {
        return MenuListener.holderOf(p.getOpenInventory().getTopInventory()) instanceof RedeemHolder;
    }
}
