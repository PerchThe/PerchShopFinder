package me.perch.shopfinder.utils;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class HighlightColourManager {
    private static final Map<UUID, String> playerColours = new HashMap<>();
    private static File file;
    private static FileConfiguration config;

    public static void init(File dataFolder) {
        file = new File(dataFolder, "highlight_colours.yml");
        if (!file.exists()) {
            try {
                file.createNewFile();
            } catch (IOException e) {
                Bukkit.getLogger().warning("Could not create highlight_colours.yml!");
            }
        }
        config = YamlConfiguration.loadConfiguration(file);
        load();
    }

    public static void setColour(UUID uuid, String colour) {
        playerColours.put(uuid, colour);
        config.set(uuid.toString(), colour);
        save();
    }

    public static String getColour(UUID uuid) {
        return playerColours.getOrDefault(uuid, "EVERGREEN");
    }

    public static void load() {
        playerColours.clear();
        for (String key : config.getKeys(false)) {
            playerColours.put(UUID.fromString(key), config.getString(key, "EVERGREEN"));
        }
    }

    public static void save() {
        try {
            config.save(file);
        } catch (IOException e) {
            Bukkit.getLogger().warning("Could not save highlight_colours.yml!");
        }
    }

    /**
     * Normalizes a custom hex input ("#ff69b4" or "&#ff69b4") to uppercase "#RRGGBB", or null if invalid.
     */
    public static String parseHex(String input) {
        return parseHex(input, false);
    }

    /**
     * Normalizes hex input. When allowBare is true, also accepts 6-digit hex without a leading '#' (e.g. "FEC300").
     */
    public static String parseHex(String input, boolean allowBare) {
        if (input == null) return null;
        String s = input.trim();
        if (s.startsWith("&#")) s = s.substring(2);
        else if (s.startsWith("#")) s = s.substring(1);
        else if (!allowBare) return null;
        if (s.length() != 6) return null;
        for (int i = 0; i < 6; i++) {
            char c = s.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex) return null;
        }
        return "#" + s.toUpperCase(java.util.Locale.ROOT);
    }

    public static boolean isHex(String colour) {
        return parseHex(colour) != null;
    }

    public static org.bukkit.Color hexToBukkitColor(String hex) {
        String norm = parseHex(hex);
        if (norm == null) return org.bukkit.Color.fromRGB(0x48AB76);
        int rgb = Integer.parseInt(norm.substring(1), 16);
        return org.bukkit.Color.fromRGB(rgb);
    }

    public static String hexToLegacy(String hex) {
        String norm = parseHex(hex);
        if (norm == null) return "§x§4§8§A§B§7§6";
        String digits = norm.substring(1);
        StringBuilder sb = new StringBuilder("§x");
        for (int i = 0; i < 6; i++) {
            sb.append('§').append(digits.charAt(i));
        }
        return sb.toString();
    }
}