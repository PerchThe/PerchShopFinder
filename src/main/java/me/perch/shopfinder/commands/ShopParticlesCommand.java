package me.perch.shopfinder.commands;

import me.kodysimpson.simpapi.colors.ColorTranslator;
import me.perch.shopfinder.utils.ShopParticlePreferenceManager;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

public class ShopParticlesCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of("on", "off", "toggle");

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ColorTranslator.translateColorCodes("&cOnly players can use this command!"));
            return true;
        }

        boolean enabled;
        if (args.length == 0 || args[0].equalsIgnoreCase("toggle")) {
            enabled = ShopParticlePreferenceManager.toggle(player.getUniqueId());
        } else {
            String arg = args[0].toLowerCase(Locale.ROOT);
            if (arg.equals("on") || arg.equals("enable") || arg.equals("true")) {
                enabled = true;
                ShopParticlePreferenceManager.setEnabled(player.getUniqueId(), true);
            } else if (arg.equals("off") || arg.equals("disable") || arg.equals("false")) {
                enabled = false;
                ShopParticlePreferenceManager.setEnabled(player.getUniqueId(), false);
            } else {
                player.sendMessage(ColorTranslator.translateColorCodes("&8» &eUsage: &f/shopparticles <on|off|toggle>"));
                return true;
            }
        }

        if (enabled) {
            player.sendMessage(ColorTranslator.translateColorCodes("&8» &fShop guidance particles are now &aenabled&f."));
        } else {
            player.sendMessage(ColorTranslator.translateColorCodes("&8» &fShop guidance particles are now &cdisabled&f."));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return SUBCOMMANDS.stream().filter(s -> s.startsWith(prefix)).toList();
        }
        return List.of();
    }
}
