package me.perch.shopfinder.utils;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.DoubleChest;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Shulker;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class ShopHighlighter implements Listener {

    private static final String PDC_KEY = "shop_highlight";
    private static final String TEAM_PREFIX = "shop_highlight_";
    // BlockDisplay viewRange multiplier: 1.0 = 64 blocks, 4.0 = 256 blocks (full render distance)
    private static final float HIGHLIGHT_VIEW_RANGE = 4.0f;

    private record ChunkKey(UUID worldUid, int x, int z) {}

    // Map World+Chunk Key -> Set of active Display entities for O(1) chunk unloading and shutdown cleanup
    private static final Map<ChunkKey, Set<BlockDisplay>> chunkHighlightMap = new ConcurrentHashMap<>();
    private static final Set<BukkitTask> activeHighlightTasks = ConcurrentHashMap.newKeySet();

    // Active per-player guidance task + target location (1 active guide per player)
    private record ActiveGuide(BukkitTask task, Location target) {}
    private static final Map<UUID, ActiveGuide> activeGuides = new ConcurrentHashMap<>();
    private static final double MAX_GUIDE_DISTANCE = 160.0;

    private static Plugin pluginInstance;
    private static NamespacedKey namespacedKey;

    private static final List<Color> RAINBOW_COLORS = List.of(
            Color.fromRGB(0xFF5555),
            Color.fromRGB(0xFFAA00),
            Color.fromRGB(0xFFFF55),
            Color.fromRGB(0x55FF55),
            Color.fromRGB(0x55FFFF),
            Color.fromRGB(0x5555FF),
            Color.fromRGB(0xFF55FF)
    );

    private static final List<String> RAINBOW_CODES = List.of(
            "§c", "§6", "§e", "§a", "§b", "§9", "§d"
    );

    private static final Map<String, String> COLOUR_CODES = Map.ofEntries(
            Map.entry("EVERGREEN", "§x§4§8§a§b§7§6"),
            Map.entry("BLACK", "§0"),
            Map.entry("DARK_BLUE", "§1"),
            Map.entry("DARK_GREEN", "§2"),
            Map.entry("DARK_AQUA", "§3"),
            Map.entry("DARK_RED", "§4"),
            Map.entry("DARK_PURPLE", "§5"),
            Map.entry("GOLD", "§6"),
            Map.entry("ORANGE", "§6"),
            Map.entry("GRAY", "§7"),
            Map.entry("DARK_GRAY", "§8"),
            Map.entry("BLUE", "§9"),
            Map.entry("GREEN", "§a"),
            Map.entry("AQUA", "§b"),
            Map.entry("RED", "§c"),
            Map.entry("LIGHT_PURPLE", "§d"),
            Map.entry("YELLOW", "§e"),
            Map.entry("WHITE", "§f")
    );

    private static final Map<String, Color> COLOUR_RGB = Map.ofEntries(
            Map.entry("EVERGREEN", Color.fromRGB(0x48AB76)),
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
        // Keep exact legacy namespace ("perchshopfinder:shop_highlight") so any pre-restart highlight entities clean up cleanly
        namespacedKey = new NamespacedKey("perchshopfinder", PDC_KEY);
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

    public static void shutdown() {
        for (UUID uuid : new ArrayList<>(activeGuides.keySet())) {
            cancelGuide(uuid);
        }
        activeGuides.clear();

        for (BukkitTask task : new ArrayList<>(activeHighlightTasks)) {
            if (task != null && !task.isCancelled()) {
                task.cancel();
            }
        }
        activeHighlightTasks.clear();

        for (Set<BlockDisplay> displays : chunkHighlightMap.values()) {
            for (BlockDisplay d : new ArrayList<>(displays)) {
                if (d != null && !d.isDead()) {
                    d.remove();
                }
            }
        }
        chunkHighlightMap.clear();
    }

    public static void highlightAndGuide(Player player, Location location, int durationTicks, Plugin plugin, String colour) {
        highlightShop(location, durationTicks, plugin, colour);
        if (player != null && location != null) {
            guidePlayerToShop(player, location, durationTicks, plugin, colour);
        }
    }

    public static void highlightShop(Location location, int durationTicks, Plugin plugin, String colour) {
        if (location == null || location.getWorld() == null) return;
        new BukkitRunnable() {
            @Override
            public void run() {
                if (location.getWorld() == null) return;
                // Never force-load distant unloaded chunks
                if (!location.getWorld().isChunkLoaded(location.getBlockX() >> 4, location.getBlockZ() >> 4)) {
                    return;
                }
                Set<Location> chestLocations = getChestLocations(location);
                for (Location chestLoc : chestLocations) {
                    spawnHighlight(chestLoc, durationTicks, colour);
                }
            }
        }.runTask(plugin);
    }

    public static void highlightShop(Location location, int durationTicks, Plugin plugin) {
        highlightShop(location, durationTicks, plugin, "EVERGREEN");
    }

    /**
     * Guides a single player toward the highlighted shop with sleek per-player Particle.TRAIL wisps.
     * Automatically ends when the player arrives within 3.5 blocks, teleports away, switches worlds, or time runs out.
     */
    public static void guidePlayerToShop(Player player, Location shopLocation, int durationTicks, Plugin plugin, String colour) {
        if (player == null || shopLocation == null || shopLocation.getWorld() == null) return;

        UUID uuid = player.getUniqueId();
        cancelGuide(uuid);

        Location target = shopLocation.getBlock().getLocation().add(0.5, 0.5, 0.5);
        boolean isRainbow = "RAINBOW".equalsIgnoreCase(colour);
        Color fixedColor = getGlowColor(colour);
        String fixedCode = getLegacyCode(colour);

        BukkitTask task = new BukkitRunnable() {
            private int elapsedTicks = 0;
            private int colorIdx = 0;

            @Override
            public void run() {
                Player p = Bukkit.getPlayer(uuid);
                if (p == null || !p.isOnline() || elapsedTicks >= durationTicks) {
                    cancelGuide(uuid);
                    return;
                }

                Location pLoc = p.getLocation();
                if (pLoc.getWorld() == null || !pLoc.getWorld().equals(target.getWorld())) {
                    cancelGuide(uuid);
                    return;
                }

                String accent = isRainbow
                        ? RAINBOW_CODES.get(colorIdx % RAINBOW_CODES.size())
                        : fixedCode;

                double dist = pLoc.distance(target);
                if (dist > MAX_GUIDE_DISTANCE) {
                    p.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(""));
                    cancelGuide(uuid);
                    return;
                }
                if (dist <= 3.5) {
                    p.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(accent + "✔"));
                    p.playSound(pLoc, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.5f, 1.4f);
                    cancelGuide(uuid);
                    return;
                }

                // 1. Minimal directions-only actionbar matched to player's highlight colour
                String arrow = computeDirectionArrow(pLoc, target);
                int blocksAway = (int) Math.round(dist);
                int dy = (int) Math.round(target.getY() - pLoc.getY());
                String vertHint = "";
                if (dy >= 3) {
                    vertHint = " §8· " + accent + "▲" + dy;
                } else if (dy <= -3) {
                    vertHint = " §8· " + accent + "▼" + Math.abs(dy);
                }
                p.spigot().sendMessage(ChatMessageType.ACTION_BAR,
                        TextComponent.fromLegacyText(accent + arrow + " §f" + blocksAway + "m" + vertHint));

                // 2. Per-player sleek gliding trail particles (Particle.TRAIL) every 10 ticks
                if (elapsedTicks % 10 == 0) {
                    Color c = isRainbow ? RAINBOW_COLORS.get(colorIdx++ % RAINBOW_COLORS.size()) : fixedColor;

                    Location startOrigin = p.getEyeLocation().clone().subtract(0, 0.55, 0);
                    Vector dir = target.toVector().subtract(startOrigin.toVector());
                    double len = dir.length();
                    if (len > 3.0) {
                        Vector step = dir.clone().normalize();
                        Location trailStart = startOrigin.clone().add(step.clone().multiply(2.2));
                        double segmentLen = Math.min(len - 2.2, 16.0);
                        Location trailEnd = trailStart.clone().add(step.clone().multiply(segmentLen));
                        int travelTicks = Math.max(12, Math.min(26, (int) Math.round(segmentLen * 1.4)));
                        Particle.Trail trail = new Particle.Trail(trailEnd, c, travelTicks);
                        p.spawnParticle(Particle.TRAIL, trailStart, 2, 0.08, 0.05, 0.08, 0.0, trail);
                    }

                    // Subtle upward wisp above the shop chest
                    if (dist <= 64.0) {
                        Location wispStart = target.clone().add(0, 0.55, 0);
                        Location wispEnd = target.clone().add(0, 2.1, 0);
                        Particle.Trail shopWisp = new Particle.Trail(wispEnd, c, 18);
                        p.spawnParticle(Particle.TRAIL, wispStart, 1, 0.12, 0.05, 0.12, 0.0, shopWisp);
                    }
                }

                elapsedTicks += 5;
            }
        }.runTaskTimer(plugin, 2L, 5L);

        activeGuides.put(uuid, new ActiveGuide(task, target));
    }

    public static void cancelGuide(UUID uuid) {
        ActiveGuide prev = activeGuides.remove(uuid);
        if (prev != null && prev.task() != null && !prev.task().isCancelled()) {
            prev.task().cancel();
        }
    }

    private static String computeDirectionArrow(Location from, Location to) {
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        if (dx * dx + dz * dz < 1.0) {
            return (to.getY() >= from.getY()) ? "▲" : "▼";
        }
        double targetYaw = Math.toDegrees(Math.atan2(-dx, dz));
        double rel = (targetYaw - from.getYaw()) % 360.0;
        if (rel < 0) rel += 360.0;

        if (rel < 22.5 || rel >= 337.5) return "⬆";
        if (rel < 67.5) return "↗";
        if (rel < 112.5) return "➡";
        if (rel < 157.5) return "↘";
        if (rel < 202.5) return "⬇";
        if (rel < 247.5) return "↙";
        if (rel < 292.5) return "⬅";
        return "↖";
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

    private static boolean isChestLike(Material mat) {
        String name = mat.name();
        return mat == Material.CHEST
                || mat == Material.TRAPPED_CHEST
                || mat == Material.ENDER_CHEST
                || name.contains("COPPER_CHEST");
    }

    private static void spawnHighlight(Location blockLocation, int durationTicks, String colour) {
        if (blockLocation == null || blockLocation.getWorld() == null) return;
        if (!blockLocation.getWorld().isChunkLoaded(blockLocation.getBlockX() >> 4, blockLocation.getBlockZ() >> 4)) {
            return;
        }

        Location center = blockLocation.clone().add(0.5, 0.5, 0.5);

        // Clean existing highlights (BlockDisplay or legacy Shulker) at this block
        blockLocation.getWorld().getNearbyEntities(center, 0.75, 0.75, 0.75).stream()
                .filter(e -> e instanceof BlockDisplay || e instanceof Shulker)
                .filter(e -> e.getPersistentDataContainer().has(namespacedKey, PersistentDataType.BYTE))
                .forEach(Entity::remove);

        boolean isRainbow = "RAINBOW".equalsIgnoreCase(colour);
        Color initialColor = isRainbow ? RAINBOW_COLORS.get(0) : getGlowColor(colour);

        // Use a SOLID opaque WHITE_CONCRETE BlockDisplay tucked cleanly INSIDE the container:
        // Chest bounding box is 14/16 (0.875) wide on X/Z (0.0625..0.9375) and 14/16 (0.875) tall on Y (0.0..0.875).
        // Using offsetY = 0.008f and scaleY = 0.855f keeps Y inside 0.008..0.863 so it never protrudes above the lid!
        Material blockType = blockLocation.getBlock().getType();
        final float scaleXZ;
        final float scaleY;
        final float offsetXZ;
        final float offsetY;
        if (isChestLike(blockType)) {
            scaleXZ = 0.86f;
            scaleY = 0.855f;
            offsetXZ = (1.0f - scaleXZ) / 2.0f;
            offsetY = 0.008f;
        } else {
            scaleXZ = 0.996f;
            scaleY = 0.996f;
            offsetXZ = (1.0f - scaleXZ) / 2.0f;
            offsetY = offsetXZ;
        }

        Location spawnLoc = blockLocation.getBlock().getLocation();
        spawnLoc.setYaw(0f);
        spawnLoc.setPitch(0f);

        BlockDisplay display = blockLocation.getWorld().spawn(spawnLoc, BlockDisplay.class, d -> {
            d.setBlock(Material.WHITE_CONCRETE.createBlockData());
            d.setTransformation(new Transformation(
                    new Vector3f(offsetXZ, offsetY, offsetXZ),
                    new AxisAngle4f(),
                    new Vector3f(scaleXZ, scaleY, scaleXZ),
                    new AxisAngle4f()
            ));
            d.setGlowing(true);
            d.setGlowColorOverride(initialColor);
            d.setViewRange(HIGHLIGHT_VIEW_RANGE);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setPersistent(false);
            d.getPersistentDataContainer().set(namespacedKey, PersistentDataType.BYTE, (byte) 1);
        });

        ChunkKey chunkKey = getChunkKey(display.getLocation().getChunk());
        chunkHighlightMap.computeIfAbsent(chunkKey, k -> ConcurrentHashMap.newKeySet()).add(display);

        if (isRainbow) {
            handleRainbow(display, durationTicks, chunkKey);
        } else {
            final BukkitTask[] holder = new BukkitTask[1];
            holder[0] = new BukkitRunnable() {
                @Override
                public void run() {
                    activeHighlightTasks.remove(holder[0]);
                    removeHighlightSafe(display, chunkKey);
                }
            }.runTaskLater(pluginInstance, durationTicks);
            activeHighlightTasks.add(holder[0]);
        }
    }

    private static void handleRainbow(BlockDisplay display, int duration, ChunkKey chunkKey) {
        final int[] index = {0};

        final BukkitTask[] rainbowHolder = new BukkitTask[1];
        rainbowHolder[0] = new BukkitRunnable() {
            @Override
            public void run() {
                if (!display.isValid() || display.isDead()) {
                    activeHighlightTasks.remove(rainbowHolder[0]);
                    this.cancel();
                    return;
                }
                display.setGlowColorOverride(RAINBOW_COLORS.get(index[0]));
                index[0] = (index[0] + 1) % RAINBOW_COLORS.size();
            }
        }.runTaskTimer(pluginInstance, 0, 10);
        activeHighlightTasks.add(rainbowHolder[0]);

        final BukkitTask[] endHolder = new BukkitTask[1];
        endHolder[0] = new BukkitRunnable() {
            @Override
            public void run() {
                if (rainbowHolder[0] != null) {
                    rainbowHolder[0].cancel();
                    activeHighlightTasks.remove(rainbowHolder[0]);
                }
                activeHighlightTasks.remove(endHolder[0]);
                removeHighlightSafe(display, chunkKey);
            }
        }.runTaskLater(pluginInstance, duration);
        activeHighlightTasks.add(endHolder[0]);
    }

    private static void removeHighlightSafe(BlockDisplay entity, ChunkKey chunkKey) {
        if (entity != null && !entity.isDead()) {
            entity.remove();
        }

        if (entity != null) {
            Set<BlockDisplay> chunkSet = chunkHighlightMap.get(chunkKey);
            if (chunkSet != null) {
                chunkSet.remove(entity);
                if (chunkSet.isEmpty()) chunkHighlightMap.remove(chunkKey);
            }
        }
    }

    private static ChunkKey getChunkKey(Chunk chunk) {
        return new ChunkKey(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ());
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        cancelGuide(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        if (activeGuides.containsKey(uuid)) {
            cancelGuide(uuid);
            event.getPlayer().spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(""));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        if (activeGuides.containsKey(uuid)) {
            cancelGuide(uuid);
            event.getPlayer().spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(""));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerTeleport(PlayerTeleportEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        ActiveGuide guide = activeGuides.get(uuid);
        if (guide == null) return;

        Location target = guide.target();
        Location to = event.getTo();
        Location from = event.getFrom();
        if (to == null || to.getWorld() == null || target == null || target.getWorld() == null
                || !to.getWorld().equals(target.getWorld())) {
            cancelGuide(uuid);
            event.getPlayer().spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(""));
            return;
        }

        double toDist = to.distance(target);
        boolean sameFromWorld = from != null && target.getWorld().equals(from.getWorld());
        double fromDist = sameFromWorld ? from.distance(target) : Double.MAX_VALUE;
        boolean teleportedAwayLocally = sameFromWorld && to.distanceSquared(from) > 100.0 && toDist > 10.0;
        if (toDist > MAX_GUIDE_DISTANCE || toDist > fromDist + 16.0 || teleportedAwayLocally) {
            cancelGuide(uuid);
            event.getPlayer().spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(""));
        }
    }

    @EventHandler
    public void onChunkUnload(ChunkUnloadEvent event) {
        ChunkKey key = getChunkKey(event.getChunk());
        Set<BlockDisplay> tracked = chunkHighlightMap.remove(key);
        if (tracked != null) {
            for (BlockDisplay d : tracked) {
                if (d != null && !d.isDead()) d.remove();
            }
        }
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
        if (colour == null) return COLOUR_RGB.get("EVERGREEN");
        if (HighlightColourManager.isHex(colour)) {
            return HighlightColourManager.hexToBukkitColor(colour);
        }
        String upper = colour.toUpperCase(Locale.ROOT);
        if (upper.equals("ORANGE")) upper = "GOLD";
        return COLOUR_RGB.getOrDefault(upper, COLOUR_RGB.get("EVERGREEN"));
    }

    private static String getLegacyCode(String colour) {
        if (colour == null) return "§x§4§8§a§b§7§6";
        if (HighlightColourManager.isHex(colour)) {
            return HighlightColourManager.hexToLegacy(colour);
        }
        return COLOUR_CODES.getOrDefault(colour.toUpperCase(Locale.ROOT), "§x§4§8§a§b§7§6");
    }
}
