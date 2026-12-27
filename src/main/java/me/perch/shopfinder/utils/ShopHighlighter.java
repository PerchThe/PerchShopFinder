package me.perch.shopfinder.utils;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.DoubleChest;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Shulker;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.*;

public class ShopHighlighter implements Listener {

    private static final String PDC_KEY = "shop_highlight";
    private static final String TEAM_PREFIX = "shop_highlight_";
    // BlockDisplay viewRange multiplier: 1.0 = 64 blocks, 4.0 = 256 blocks (full render distance)
    private static final float HIGHLIGHT_VIEW_RANGE = 4.0f;

    // Map Chunk Key -> Set of Display UUIDs for O(1) chunk unloading cleanup
    private static final Map<Long, Set<UUID>> chunkHighlightMap = new HashMap<>();

    private static Plugin pluginInstance;
    private static NamespacedKey namespacedKey;

    private static final Map<String, Color> COLOUR_RGB = Map.ofEntries(
            Map.entry("BLACK", Color.fromRGB(0x000000)),
            Map.entry("DARK_BLUE", Color.fromRGB(0x0000AA)),
            Map.entry("DARK_GREEN", Color.fromRGB(0x00AA00)),
            Map.entry("DARK_AQUA", Color.fromRGB(0x00AAAA)),
            Map.entry("DARK_RED", Color.fromRGB(0xAA0000)),
            Map.entry("DARK_PURPLE", Color.fromRGB(0xAA00AA)),
            Map.entry("GOLD", Color.fromRGB(0xFFAA00)),
            Map.entry("GRAY", Color.fromRGB(0xAAAAAA)),
            Map.entry("DARK_GRAY", Color.fromRGB(0x555555)),
            Map.entry("BLUE", Color.fromRGB(0x5555FF)),
            Map.entry("GREEN", Color.fromRGB(0x55FF55)),
            Map.entry("AQUA", Color.fromRGB(0x55FFFF)),
            Map.entry("RED", Color.fromRGB(0xFF5555)),
            Map.entry("LIGHT_PURPLE", Color.fromRGB(0xFF55FF)),
            Map.entry("YELLOW", Color.fromRGB(0xFFFF55)),
            Map.entry("WHITE", Color.fromRGB(0xFFFFFF))
    );

    public static void init(Plugin plugin) {
        pluginInstance = plugin;
        namespacedKey = new NamespacedKey(pluginInstance, PDC_KEY);
        PluginManager pm = Bukkit.getPluginManager();
        pm.registerEvents(new ShopHighlighter(), plugin);

        // Clean up any leftover legacy scoreboard teams from old shulker-based highlights
        cleanupOldTeams();
    }

    public static void cleanupOldTeams() {
        Scoreboard scoreboard = Bukkit.getScoreboardManager().getMainScoreboard();
        for (Team team : new ArrayList<>(scoreboard.getTeams())) {
            if (team.getName().startsWith(TEAM_PREFIX)) {
                team.unregister();
            }
        }
    }

    public static void highlightShop(Location location, int durationTicks, Plugin plugin, String colour) {
        new BukkitRunnable() {
            @Override
            public void run() {
                Set<Location> chestLocations = getChestLocations(location);
                for (Location chestLoc : chestLocations) {
                    spawnHighlight(chestLoc, durationTicks, colour);
                }
            }
        }.runTask(plugin);
    }

    public static void highlightShop(Location location, int durationTicks, Plugin plugin) {
        highlightShop(location, durationTicks, plugin, "YELLOW");
    }

    private static Set<Location> getChestLocations(Location location) {
        Set<Location> locations = new HashSet<>(2);
        Block block = location.getBlock();

        if (block.getType() != Material.CHEST && block.getType() != Material.TRAPPED_CHEST) {
            locations.add(block.getLocation());
            return locations;
        }

        BlockState state = block.getState();
        if (state instanceof Chest chest) {
            if (chest.getInventory().getHolder() instanceof DoubleChest doubleChest) {
                if (doubleChest.getLeftSide() instanceof Chest left) locations.add(left.getLocation());
                if (doubleChest.getRightSide() instanceof Chest right) locations.add(right.getLocation());
            } else {
                locations.add(block.getLocation());
            }
        } else {
            locations.add(block.getLocation());
        }
        return locations;
    }

    private static void spawnHighlight(Location blockLocation, int durationTicks, String colour) {
        if (blockLocation.getWorld() == null) return;

        Location center = blockLocation.clone().add(0.5, 0.5, 0.5);

        // Clean existing highlights (BlockDisplay or legacy Shulker) at this block
        blockLocation.getWorld().getNearbyEntities(center, 0.75, 0.75, 0.75).stream()
                .filter(e -> e instanceof BlockDisplay || e instanceof Shulker)
                .filter(e -> e.getPersistentDataContainer().has(namespacedKey, PersistentDataType.BYTE))
                .forEach(Entity::remove);

        boolean isRainbow = "RAINBOW".equalsIgnoreCase(colour);
        Color initialColor = isRainbow ? COLOUR_RGB.get("RED") : getGlowColor(colour);

        // Spawn slightly larger transparent GLASS BlockDisplay so its glowing outline wraps the shop
        // cleanly from up to 256 blocks away without obscuring the container or blocking clicks.
        Location spawnLoc = blockLocation.clone();
        spawnLoc.setYaw(0f);
        spawnLoc.setPitch(0f);

        BlockDisplay display = blockLocation.getWorld().spawn(spawnLoc, BlockDisplay.class, d -> {
            d.setBlock(Material.GLASS.createBlockData());
            d.setTransformation(new Transformation(
                    new Vector3f(-0.002f, -0.002f, -0.002f),
                    new AxisAngle4f(),
                    new Vector3f(1.004f, 1.004f, 1.004f),
                    new AxisAngle4f()
            ));
            d.setGlowing(true);
            d.setGlowColorOverride(initialColor);
            d.setViewRange(HIGHLIGHT_VIEW_RANGE);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setPersistent(false);
            d.getPersistentDataContainer().set(namespacedKey, PersistentDataType.BYTE, (byte) 1);
        });

        long chunkKey = getChunkKey(display.getLocation().getChunk());
        chunkHighlightMap.computeIfAbsent(chunkKey, k -> new HashSet<>()).add(display.getUniqueId());

        if (isRainbow) {
            handleRainbow(display, durationTicks, chunkKey);
        } else {
            new BukkitRunnable() {
                @Override
                public void run() {
                    removeHighlightSafe(display, chunkKey);
                }
            }.runTaskLater(pluginInstance, durationTicks);
        }
    }

    private static void handleRainbow(BlockDisplay display, int duration, long chunkKey) {
        List<Color> rainbowColors = List.of(
                COLOUR_RGB.get("RED"),
                COLOUR_RGB.get("GOLD"),
                COLOUR_RGB.get("YELLOW"),
                COLOUR_RGB.get("GREEN"),
                COLOUR_RGB.get("AQUA"),
                COLOUR_RGB.get("BLUE"),
                COLOUR_RGB.get("LIGHT_PURPLE")
        );
        final int[] index = {0};

        BukkitRunnable rainbowTask = new BukkitRunnable() {
            @Override
            public void run() {
                if (!display.isValid() || display.isDead()) {
                    this.cancel();
                    return;
                }
                display.setGlowColorOverride(rainbowColors.get(index[0]));
                index[0] = (index[0] + 1) % rainbowColors.size();
            }
        };
        rainbowTask.runTaskTimer(pluginInstance, 0, 10);

        new BukkitRunnable() {
            @Override
            public void run() {
                rainbowTask.cancel();
                removeHighlightSafe(display, chunkKey);
            }
        }.runTaskLater(pluginInstance, duration);
    }

    private static void removeHighlightSafe(Entity entity, long chunkKey) {
        if (entity != null && !entity.isDead()) {
            entity.remove();
        }

        if (entity != null) {
            Set<UUID> chunkSet = chunkHighlightMap.get(chunkKey);
            if (chunkSet != null) {
                chunkSet.remove(entity.getUniqueId());
                if (chunkSet.isEmpty()) chunkHighlightMap.remove(chunkKey);
            }
        }
    }

    private static long getChunkKey(Chunk chunk) {
        return (long) chunk.getX() << 32 | (chunk.getZ() & 0xFFFFFFFFL);
    }

    @EventHandler
    public void onChunkUnload(ChunkUnloadEvent event) {
        long key = getChunkKey(event.getChunk());
        chunkHighlightMap.remove(key);
        for (Entity entity : event.getChunk().getEntities()) {
            if ((entity instanceof BlockDisplay || entity instanceof Shulker)
                    && entity.getPersistentDataContainer().has(namespacedKey, PersistentDataType.BYTE)) {
                entity.remove();
            }
        }
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        for (Entity entity : event.getChunk().getEntities()) {
            if ((entity instanceof BlockDisplay || entity instanceof Shulker)
                    && entity.getPersistentDataContainer().has(namespacedKey, PersistentDataType.BYTE)) {
                entity.remove();
            }
        }
    }

    private static Color getGlowColor(String colour) {
        if (colour == null) return COLOUR_RGB.get("YELLOW");
        return COLOUR_RGB.getOrDefault(colour.toUpperCase(Locale.ROOT), COLOUR_RGB.get("YELLOW"));
    }
}
