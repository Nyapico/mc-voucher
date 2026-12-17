package net.domcraft.domvoucher.listener;

import net.domcraft.domvoucher.DomVoucherPlugin;
import net.domcraft.domvoucher.ItemRules;
import net.domcraft.domvoucher.menu.RedeemMenu;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 券の右クリック（メイン/オフハンド）で交換 GUI を開く。
 * 券としての使用・ブロック設置・エンティティへの使用・クラフト素材としての利用は止める。
 */
public final class TicketUseListener implements Listener {
    private final DomVoucherPlugin plugin;
    /** 同じ tick にメインとオフハンドの両方で開かないように */
    private final Map<UUID, Integer> lastOpenTick = new ConcurrentHashMap<>();

    public TicketUseListener(DomVoucherPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent event) {
        Action a = event.getAction();
        if (a != Action.RIGHT_CLICK_AIR && a != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack item = event.getItem();
        if (ItemRules.ticketId(item) == null) return;
        event.setUseItemInHand(Event.Result.DENY);
        event.setUseInteractedBlock(Event.Result.DENY);
        event.setCancelled(true);
        EquipmentSlot hand = event.getHand();
        if (hand == null) return;
        tryOpen(event.getPlayer(), hand);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        EquipmentSlot hand = event.getHand();
        ItemStack item = event.getPlayer().getInventory().getItem(hand);
        if (ItemRules.ticketId(item) == null) return;
        event.setCancelled(true);
        tryOpen(event.getPlayer(), hand);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlace(BlockPlaceEvent event) {
        if (ItemRules.ticketId(event.getItemInHand()) != null) event.setCancelled(true);
    }

    @EventHandler
    public void onCraft(PrepareItemCraftEvent event) {
        for (ItemStack in : event.getInventory().getMatrix()) {
            if (ItemRules.ticketId(in) != null) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        lastOpenTick.remove(id);
        plugin.chatInput().clear(event.getPlayer());
        plugin.adminMenus().forget(id);
    }

    private void tryOpen(Player player, EquipmentSlot hand) {
        if (hand != EquipmentSlot.HAND && hand != EquipmentSlot.OFF_HAND) return;
        int tick = Bukkit.getCurrentTick();
        Integer last = lastOpenTick.put(player.getUniqueId(), tick);
        if (last != null && last == tick) return;
        if (RedeemMenu.isOpen(player)) return;
        plugin.redeemMenu().open(player, hand);
    }
}
