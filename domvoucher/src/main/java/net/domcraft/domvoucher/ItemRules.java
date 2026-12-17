package net.domcraft.domvoucher;

import io.papermc.paper.datacomponent.DataComponentType;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.BundleContents;
import io.papermc.paper.datacomponent.item.ItemContainerContents;
import net.domcraft.domvoucher.model.Ticket;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 券アイテムの判定・生成と、報酬に入れてよいアイテムかの判定 */
public final class ItemRules {
    private ItemRules() {}

    public static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9_]{1,32}");

    /** domvoucher:ticket。券の判定はこのキーだけで行う（名前・lore は見ない） */
    public static final NamespacedKey TICKET_KEY = new NamespacedKey("domvoucher", "ticket");

    /** 券のテンプレートへ写す見た目の部品。PDC（custom_data）やエンチャント等は写さない */
    private static final Set<DataComponentType> LOOK = Set.of(
            DataComponentTypes.CUSTOM_NAME,
            DataComponentTypes.ITEM_NAME,
            DataComponentTypes.LORE,
            DataComponentTypes.CUSTOM_MODEL_DATA,
            DataComponentTypes.ITEM_MODEL,
            DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE,
            DataComponentTypes.DYED_COLOR,
            DataComponentTypes.PROFILE,
            DataComponentTypes.TOOLTIP_DISPLAY);

    public static boolean isEmpty(ItemStack item) {
        return item == null || item.getType().isAir() || item.getAmount() <= 0;
    }

    /** 券なら ID、そうでなければ null */
    public static String ticketId(ItemStack item) {
        if (isEmpty(item)) return null;
        String id = item.getPersistentDataContainer().get(TICKET_KEY, PersistentDataType.STRING);
        return id == null || id.isEmpty() ? null : id;
    }

    public static boolean isTicket(ItemStack item, String id) {
        return id != null && id.equals(ticketId(item));
    }

    /** 手に持ったアイテムの見た目だけを写したテンプレート（1個、PDC なし） */
    public static ItemStack templateFrom(ItemStack held) {
        ItemStack t = ItemStack.of(held.getType());
        t.copyDataFrom(held, LOOK::contains);
        return t;
    }

    /** テンプレートに名前が無ければ表示名を付ける */
    public static ItemStack withNameIfMissing(ItemStack template, String displayName) {
        ItemStack t = template.clone();
        if (!t.hasData(DataComponentTypes.CUSTOM_NAME)) {
            t.setData(DataComponentTypes.CUSTOM_NAME, Msg.c(displayName));
        }
        return t;
    }

    /** 券アイテム（PDC 付き）を amount 個 */
    public static ItemStack ticketItem(String id, ItemStack template, int amount) {
        ItemStack s = template.clone();
        s.editPersistentDataContainer(pdc -> pdc.set(TICKET_KEY, PersistentDataType.STRING, id));
        s.setAmount(Math.max(1, amount));
        return s;
    }

    public static ItemStack ticketItem(Ticket t, int amount) {
        return ticketItem(t.id(), t.template(), amount);
    }

    /**
     * 他プラグインの PDC を持つか（namespace が minecraft 以外のキーが1つでもあれば true）。
     * シュルカーボックス・バンドルの中身も見る。
     */
    public static boolean hasForeignData(ItemStack item) {
        return hasForeignData(item, 0);
    }

    private static boolean hasForeignData(ItemStack item, int depth) {
        if (isEmpty(item)) return false;
        if (depth > 8) return true;
        for (NamespacedKey k : item.getPersistentDataContainer().getKeys()) {
            if (!NamespacedKey.MINECRAFT.equals(k.getNamespace())) return true;
        }
        ItemContainerContents container = item.getData(DataComponentTypes.CONTAINER);
        if (container != null) {
            for (ItemStack in : container.contents()) if (hasForeignData(in, depth + 1)) return true;
        }
        BundleContents bundle = item.getData(DataComponentTypes.BUNDLE_CONTENTS);
        if (bundle != null) {
            for (ItemStack in : bundle.contents()) if (hasForeignData(in, depth + 1)) return true;
        }
        return false;
    }

    /** total 個を最大スタック数で割って渡す。入りきらない分は足元に落とす。落とした個数を返す */
    public static int giveOrDrop(Player player, ItemStack one, int total) {
        int max = Math.max(1, one.getMaxStackSize());
        int dropped = 0;
        int left = total;
        while (left > 0) {
            int n = Math.min(max, left);
            left -= n;
            Map<Integer, ItemStack> over = player.getInventory().addItem(one.asQuantity(n));
            for (ItemStack rest : over.values()) {
                dropped += rest.getAmount();
                Item drop = player.getWorld().dropItem(player.getLocation(), rest);
                drop.setOwner(player.getUniqueId());
                drop.setPickupDelay(0);
            }
        }
        return dropped;
    }
}
