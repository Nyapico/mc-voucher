package net.domcraft.domvoucher;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.List;

/** 文字列（&色コード）→ Component の変換と送信 */
public final class Msg {
    private Msg() {}

    public static final String PREFIX = "&6[引換券]&r ";

    public static Component c(String legacy) {
        return LegacyComponentSerializer.legacyAmpersand().deserialize(legacy == null ? "" : legacy)
                .decoration(TextDecoration.ITALIC, false);
    }

    public static List<Component> lines(String... legacy) {
        List<Component> out = new ArrayList<>(legacy.length);
        for (String s : legacy) out.add(c(s));
        return out;
    }

    public static void send(CommandSender to, String legacy) {
        if (to != null) to.sendMessage(c(PREFIX + legacy));
    }

    public static String plain(Component c) {
        return c == null ? "" : PlainTextComponentSerializer.plainText().serialize(c);
    }
}
