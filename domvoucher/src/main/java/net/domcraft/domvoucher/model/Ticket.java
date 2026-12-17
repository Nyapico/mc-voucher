package net.domcraft.domvoucher.model;

import org.bukkit.inventory.ItemStack;

import java.util.List;

/** 券1種類。キャッシュに載る不変オブジェクト。template は PDC を付ける前の見た目（1個）。 */
public final class Ticket {
    private final String id;
    private final String name;
    private final ItemStack template;
    private final boolean enabled;
    private final long revision;
    private final List<Reward> rewards;

    public Ticket(String id, String name, ItemStack template, boolean enabled, long revision, List<Reward> rewards) {
        this.id = id;
        this.name = name;
        this.template = template.asOne();
        this.enabled = enabled;
        this.revision = revision;
        this.rewards = List.copyOf(rewards);
    }

    public String id() { return id; }
    public String name() { return name; }
    public ItemStack template() { return template.clone(); }
    public boolean enabled() { return enabled; }
    public long revision() { return revision; }
    public List<Reward> rewards() { return rewards; }
}
