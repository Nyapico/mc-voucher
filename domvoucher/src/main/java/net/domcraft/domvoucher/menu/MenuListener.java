package net.domcraft.domvoucher.menu;

import net.domcraft.domvoucher.DomVoucherPlugin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;

import java.util.logging.Level;

/**
 * DomVoucher の GUI を開いている間のクリック・ドラッグは、上下どちらの欄でも全部キャンセルする
 * （取り出し・shift・数字キー・ダブルクリック・オフハンド入れ替え・ドロップを含む）。
 * LOWEST で取り消して処理し、HIGHEST でもう一度取り消す（途中で他プラグインが戻しても通さない）。
 */
public final class MenuListener implements Listener {
    private final DomVoucherPlugin plugin;

    public MenuListener(DomVoucherPlugin plugin) {
        this.plugin = plugin;
    }

    static VoucherHolder holderOf(Inventory top) {
        return top != null && top.getHolder(false) instanceof VoucherHolder h ? h : null;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent event) {
        VoucherHolder h = holderOf(event.getView().getTopInventory());
        if (h == null) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        try {
            h.onClick(player, event);
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "GUI のクリック処理で例外", e);
            player.closeInventory();
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClickGuard(InventoryClickEvent event) {
        if (holderOf(event.getView().getTopInventory()) != null) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent event) {
        if (holderOf(event.getView().getTopInventory()) != null) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDragGuard(InventoryDragEvent event) {
        if (holderOf(event.getView().getTopInventory()) != null) event.setCancelled(true);
    }
}
