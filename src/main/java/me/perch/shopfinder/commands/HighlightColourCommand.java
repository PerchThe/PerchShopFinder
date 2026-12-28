package me.perch.shopfinder.commands;

import me.kodysimpson.simpapi.colors.ColorTranslator;
import me.perch.shopfinder.utils.HighlightColourManager;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.chat.hover.content.Text;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

public class HighlightColourCommand implements CommandExecutor, TabCompleter {

    private static final Set<String> VALID_COLOURS = Set.of(
            "EVERGREEN", "BLACK", "DARK_BLUE", "DARK_GREEN", "DARK_AQUA", "DARK_RED", "DARK_PURPLE",
            "GOLD", "GRAY", "DARK_GRAY", "BLUE", "GREEN", "AQUA", "RED", "LIGHT_PURPLE",
            "YELLOW", "WHITE", "RAINBOW"
    );
    private static final String COLOUR_LIST = VALID_COLOURS.stream().sorted().collect(Collectors.joining(", "));

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ColorTranslator.translateColorCodes("&cOnly players can use this command!"));
            return true;
        }

        if (args.length == 0) {
            player.sendMessage(ColorTranslator.translateColorCodes("&8» &eUsage: &f/highlightcolour <colour|#RRGGBB>"));
            player.sendMessage(ColorTranslator.translateColorCodes("&7Available: &f" + COLOUR_LIST + " &7or any hex code like &f#FF69B4"));
            return true;
        }

        String rawArg = args[0].trim();

        if (rawArg.equalsIgnoreCase("custom")) {
            TextComponent line = new TextComponent(ColorTranslator.translateColorCodes("&8» &fClick here to enter any custom hex colour: "));
            TextComponent btn = new TextComponent(ColorTranslator.translateColorCodes("&#48ab76[Type #RRGGBB]"));
            btn.setClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/highlightcolour #"));
            btn.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                    new Text(ColorTranslator.translateColorCodes("&7Click to auto-fill &f/highlightcolour #&7\n&7Examples: &#FF69B4#FF69B4&7, &#7DF9FF#7DF9FF&7, &#48AB76#48AB76"))));
            line.addExtra(btn);
            player.spigot().sendMessage(line);
            return true;
        }

        // Check custom hex (#RRGGBB or &#RRGGBB)
        String parsedHex = HighlightColourManager.parseHex(rawArg);
        if (parsedHex != null) {
            HighlightColourManager.setColour(player.getUniqueId(), parsedHex);
            String legacyHex = HighlightColourManager.hexToLegacy(parsedHex);
            player.sendMessage(ColorTranslator.translateColorCodes("&8» &fYour highlight colour is now ")
                    + legacyHex + parsedHex + ChatColor.RESET);
            return true;
        }

        String colour = rawArg.toUpperCase(Locale.ROOT);
        if (!VALID_COLOURS.contains(colour)) {
            player.sendMessage(ColorTranslator.translateColorCodes("&8» &cInvalid colour! Use a preset or any hex code like &e#FF69B4"));
            return true;
        }

        HighlightColourManager.setColour(player.getUniqueId(), colour);
        String displayPrefix = colour.equals("EVERGREEN") ? "&#48ab76" : getChatColor(colour).toString();
        player.sendMessage(ColorTranslator.translateColorCodes("&8» &fYour highlight colour is now "
                + displayPrefix + colour.replace('_', ' ') + ChatColor.RESET));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (String c : VALID_COLOURS) {
                if (c.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                    out.add(c);
                }
            }
            if ("#ff69b4".startsWith(prefix) || prefix.startsWith("#")) {
                out.add(prefix.startsWith("#") ? prefix : "#RRGGBB");
            }
            out.sort(String::compareToIgnoreCase);
            return out;
        }
        return List.of();
    }

    private ChatColor getChatColor(String colour) {
        return switch (colour.toUpperCase(Locale.ROOT)) {
            case "BLACK" -> ChatColor.BLACK;
            case "DARK_BLUE" -> ChatColor.DARK_BLUE;
            case "DARK_GREEN" -> ChatColor.DARK_GREEN;
            case "DARK_AQUA" -> ChatColor.DARK_AQUA;
            case "DARK_RED" -> ChatColor.DARK_RED;
            case "DARK_PURPLE" -> ChatColor.DARK_PURPLE;
            case "GOLD" -> ChatColor.GOLD;
            case "GRAY" -> ChatColor.GRAY;
            case "DARK_GRAY" -> ChatColor.DARK_GRAY;
            case "BLUE" -> ChatColor.BLUE;
            case "GREEN" -> ChatColor.GREEN;
            case "AQUA" -> ChatColor.AQUA;
            case "RED" -> ChatColor.RED;
            case "LIGHT_PURPLE" -> ChatColor.LIGHT_PURPLE;
            case "YELLOW" -> ChatColor.YELLOW;
            case "WHITE" -> ChatColor.WHITE;
            case "RAINBOW" -> ChatColor.LIGHT_PURPLE;
            default -> ChatColor.GREEN;
        };
    }
}
