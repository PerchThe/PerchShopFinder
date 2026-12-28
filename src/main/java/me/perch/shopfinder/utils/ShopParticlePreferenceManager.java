package me.perch.shopfinder.utils;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class ShopParticlePreferenceManager {
    private static final Map<UUID, Boolean> playerPreferences = new ConcurrentHashMap<>();
    private static File file;
    private static FileConfiguration config;

    public static void init(File dataFolder) {
        if (!dataFolder.exists()) {
            dataFolder.mkdirs();
        }
        file = new File(dataFolder, "shop_particles.yml");
        if (!file.exists()) {
            try {
                file.createNewFile();
            } catch (IOException e) {
                Bukkit.getLogger().warning("Could not create shop_particles.yml!");
            }
        }
        config = YamlConfiguration.loadConfiguration(file);
        load();
    }

    public static boolean isEnabled(UUID uuid) {
        if (uuid == null) return true;
        return playerPreferences.getOrDefault(uuid, true);
    }

    public static void setEnabled(UUID uuid, boolean enabled) {
        if (uuid == null) return;
        if (enabled) {
            playerPreferences.remove(uuid);
            if (config != null) {
                config.set(uuid.toString(), null);
            }
        } else {
            playerPreferences.put(uuid, false);
            if (config != null) {
                config.set(uuid.toString(), false);
            }
        }
        save();
    }

    public static boolean toggle(UUID uuid) {
        boolean next = !isEnabled(uuid);
        setEnabled(uuid, next);
        return next;
    }

    public static void load() {
        playerPreferences.clear();
        if (config == null) return;
        for (String key : config.getKeys(false)) {
            try {
                UUID uuid = UUID.fromString(key);
                boolean enabled = config.getBoolean(key, true);
                if (!enabled) {
                    playerPreferences.put(uuid, false);
                }
            } catch (IllegalArgumentException ignored) {
                // Skip malformed UUID keys
            }
        }
    }

    public static void save() {
        if (config == null || file == null) return;
        try {
            config.save(file);
        } catch (IOException e) {
            Bukkit.getLogger().warning("Could not save shop_particles.yml!");
        }
    }
}
