package me.perch.shopfinder.commands;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import me.kodysimpson.simpapi.colors.ColorTranslator;
import me.perch.shopfinder.FindItemAddOn;
import me.perch.shopfinder.utils.HighlightColourManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Sound;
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
            player.sendMessage(ColorTranslator.translateColorCodes("&8» &eUsage: &f/highlightcolour <colour|#RRGGBB|custom>"));
            player.sendMessage(ColorTranslator.translateColorCodes("&7Available: &f" + COLOUR_LIST + " &7or any hex code like &f#FF69B4"));
            return true;
        }

        String rawArg = args[0].trim();

        if (rawArg.equalsIgnoreCase("custom")) {
            // Schedule 1 tick later so DeluxeMenus's [close] completes before showing the Paper Dialog
            Bukkit.getScheduler().runTaskLater(FindItemAddOn.getInstance(), () -> {
                if (player.isOnline() && !player.isDead()) {
                    openCustomHexDialog(player);
                }
            }, 1L);
            return true;
        }

        // Check custom hex (#RRGGBB or &#RRGGBB)
        String parsedHex = HighlightColourManager.parseHex(rawArg);
        if (parsedHex != null) {
            applyHexColour(player, parsedHex);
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

    private void applyHexColour(Player player, String parsedHex) {
        HighlightColourManager.setColour(player.getUniqueId(), parsedHex);
        String legacyHex = HighlightColourManager.hexToLegacy(parsedHex);
        player.sendMessage(ColorTranslator.translateColorCodes("&8» &fYour highlight colour is now ")
                + legacyHex + parsedHex + ChatColor.RESET);
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.2f);
    }

    private void openCustomHexDialog(Player player) {
        String current = HighlightColourManager.getColour(player.getUniqueId());
        String initial = HighlightColourManager.isHex(current) ? current : "#48AB76";

        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(Component.text("Custom Highlight Colour", TextColor.color(0x48ab76)))
                        .canCloseWithEscape(true)
                        .inputs(List.of(
                                DialogInput.text("hex_colour", Component.text("Enter a 6-digit hex code (e.g. #FF69B4)"))
                                        .width(240)
                                        .maxLength(12)
                                        .initial(initial)
                                        .build()
                        ))
                        .build()
                )
                .type(DialogType.confirmation(
                        ActionButton.builder(Component.text("Save", NamedTextColor.GREEN))
                                .action(DialogAction.customClick(
                                        (view, audience) -> {
                                            if (!(audience instanceof Player p)) return;
                                            String raw = view.getText("hex_colour");
                                            Bukkit.getScheduler().runTask(FindItemAddOn.getInstance(), () -> {
                                                if (!p.isOnline()) return;
                                                String parsed = HighlightColourManager.parseHex(raw, true);
                                                if (parsed == null) {
                                                    p.sendMessage(ColorTranslator.translateColorCodes(
                                                            "&8» &cInvalid hex colour! Enter a 6-digit hex code like &e#FF69B4"));
                                                    p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.8f, 1.0f);
                                                    return;
                                                }
                                                applyHexColour(p, parsed);
                                            });
                                        },
                                        ClickCallback.Options.builder().uses(1).build()
                                ))
                                .build(),
                        ActionButton.builder(Component.text("Cancel", NamedTextColor.RED))
                                .action(DialogAction.customClick(
                                        (view, audience) -> {},
                                        ClickCallback.Options.builder().uses(1).build()
                                ))
                                .build()
                ))
        );
        player.showDialog(dialog);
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
            if ("custom".startsWith(prefix)) {
                out.add("custom");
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
