package net.domcraft.domvoucher.menu;

import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/** DomVoucher の GUI の共通親。クリックは MenuListener が全部キャンセルしてから onClick を呼ぶ */
public abstract class VoucherHolder implements InventoryHolder {
    protected Inventory inventory;

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    /** event は既にキャンセル済み */
    abstract void onClick(Player player, InventoryClickEvent event);
}
