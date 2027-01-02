package me.perch.shopfinder.dependencies;

import me.perch.shopfinder.FindItemAddOn;
import me.perch.shopfinder.utils.ExcludedWarpsUtil;
import me.perch.shopfinder.utils.log.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Reflection bridge to EvergreenWarps so EvergreenShopFinder works seamlessly with
 * EvergreenWarps without requiring Olzie's PlayerWarps.jar at runtime or compile time.
 */
public final class EvergreenWarpsSupport {

    private static volatile boolean enabled = false;
    private static volatile Plugin hookedPlugin;
    private static Object warpManager;
    private static Method mGetAllWarps;
    private static Method mGetWarp;
    private static Method mGetWarpsByOwner;
    private static Method mTeleportByName;

    private static volatile Class<?> warpCls;
    private static Method wName, wOwnerUuid, wWorld, wX, wY, wZ, wLocked, wWhitelistEnabled, wVisits, wAvgRating, wRatingCount;
    private static Method wIsBanned, wIsWhitelisted, wIsFavouritedBy;

    private EvergreenWarpsSupport() {}

    public static synchronized void setup() {
        Plugin ew = Bukkit.getPluginManager().getPlugin("EvergreenWarps");
        if (ew == null || !ew.isEnabled()) {
            enabled = false;
            hookedPlugin = null;
            warpManager = null;
            warpCls = null;
            return;
        }
        try {
            Object mgr = ew.getClass().getMethod("getWarpManager").invoke(ew);
            if (mgr == null) return;
            Class<?> cls = mgr.getClass();
            Method getAll = cls.getMethod("getAllWarps");
            Method getWarp = cls.getMethod("getWarp", String.class);
            Method getByOwner = cls.getMethod("getWarpsByOwner", UUID.class);
            Method tpByName = cls.getMethod("teleportPlayer", Player.class, String.class);

            warpManager = mgr;
            mGetAllWarps = getAll;
            mGetWarp = getWarp;
            mGetWarpsByOwner = getByOwner;
            mTeleportByName = tpByName;
            warpCls = null;
            hookedPlugin = ew;
            enabled = true;
            Logger.logInfo("Found EvergreenWarps (native warp backend enabled)");
        } catch (Throwable t) {
            enabled = false;
            hookedPlugin = null;
            warpCls = null;
            Logger.logError("Failed hooking EvergreenWarps: " + t.getMessage());
        }
    }

    public static boolean isEnabled() {
        Plugin ew = Bukkit.getPluginManager().getPlugin("EvergreenWarps");
        if (ew == null || !ew.isEnabled()) {
            enabled = false;
            hookedPlugin = null;
            return false;
        }
        if (!enabled || hookedPlugin != ew) {
            setup();
        }
        return enabled;
    }

    private static void ensureWarpMethods(Class<?> cls) throws NoSuchMethodException {
        if (warpCls == cls) return;
        synchronized (EvergreenWarpsSupport.class) {
            if (warpCls == cls) return;
            wName = cls.getMethod("getName");
            wOwnerUuid = cls.getMethod("getOwnerUuid");
            wWorld = cls.getMethod("getWorld");
            wX = cls.getMethod("getX");
            wY = cls.getMethod("getY");
            wZ = cls.getMethod("getZ");
            wLocked = cls.getMethod("isLocked");
            wWhitelistEnabled = cls.getMethod("isWhitelistEnabled");
            wVisits = cls.getMethod("getVisits");
            wAvgRating = cls.getMethod("getAverageRating");
            wRatingCount = cls.getMethod("getRatingCount");
            wIsBanned = cls.getMethod("isBanned", UUID.class);
            wIsWhitelisted = cls.getMethod("isWhitelisted", UUID.class);
            wIsFavouritedBy = cls.getMethod("isFavouritedBy", UUID.class);
            // Publish volatile class reference LAST so no thread observes null/stale Method fields
            warpCls = cls;
        }
    }

    public static String findNearestWarpName(Location shopLocation, Player player, UUID shopOwner) {
        if (!isEnabled() || shopLocation == null || shopLocation.getWorld() == null) return null;
        try {
            Object raw = mGetAllWarps.invoke(warpManager);
            if (!(raw instanceof Collection<?> col)) return null;

            String worldName = shopLocation.getWorld().getName();
            UUID playerId = player.getUniqueId();
            boolean onlyOwned = FindItemAddOn.getConfigProvider().ONLY_SHOW_PLAYER_OWNDED_WARPS;
            boolean checkLocked = FindItemAddOn.getConfigProvider().DO_NOT_TP_IF_PLAYER_WARP_LOCKED;

            double minDistSq = 16384.0;
            String nearest = null;
            double sx = shopLocation.getX(), sy = shopLocation.getY(), sz = shopLocation.getZ();

            for (Object w : col) {
                if (w == null) continue;
                ensureWarpMethods(w.getClass());
                String wWorldName = (String) wWorld.invoke(w);
                if (wWorldName == null || !wWorldName.equals(worldName)) continue;

                String name = (String) wName.invoke(w);
                if (ExcludedWarpsUtil.isExcluded(name)) continue;

                UUID ownerUuid = (UUID) wOwnerUuid.invoke(w);
                if (onlyOwned && (ownerUuid == null || !ownerUuid.equals(shopOwner))) continue;
                if (checkLocked && (boolean) wLocked.invoke(w) && (ownerUuid == null || !ownerUuid.equals(playerId))) continue;
                if ((boolean) wIsBanned.invoke(w, playerId)) continue;
                if ((boolean) wWhitelistEnabled.invoke(w) && !(boolean) wIsWhitelisted.invoke(w, playerId)) continue;

                double dx = sx - (double) wX.invoke(w);
                if (Math.abs(dx) > 128) continue;
                double dz = sz - (double) wZ.invoke(w);
                if (Math.abs(dz) > 128) continue;
                double dy = sy - (double) wY.invoke(w);

                double distSq = dx * dx + dy * dy + dz * dz;
                if (distSq <= minDistSq) {
                    minDistSq = distSq;
                    nearest = name;
                }
            }
            return nearest;
        } catch (Throwable t) {
            return null;
        }
    }

    public static void teleportPlayer(Player player, String warpName) {
        if (!isEnabled() || player == null || warpName == null) return;
        try {
            player.closeInventory();
            mTeleportByName.invoke(warpManager, player, warpName);
        } catch (Throwable t) {
            Logger.logError("Failed teleporting " + player.getName() + " to EvergreenWarp " + warpName + ": " + t.getMessage());
        }
    }

    private static Object getWarpObj(String warpName) {
        if (!isEnabled() || warpName == null || warpName.isEmpty()) return null;
        try {
            Object opt = mGetWarp.invoke(warpManager, warpName);
            if (opt instanceof Optional<?> o) return o.orElse(null);
        } catch (Throwable ignored) {}
        return null;
    }

    public static boolean isOwner(Player player, String warpName) {
        Object w = getWarpObj(warpName);
        if (w == null || player == null) return false;
        try {
            ensureWarpMethods(w.getClass());
            UUID owner = (UUID) wOwnerUuid.invoke(w);
            return player.getUniqueId().equals(owner);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isWarpLocked(String warpName) {
        Object w = getWarpObj(warpName);
        if (w == null) return false;
        try {
            ensureWarpMethods(w.getClass());
            return (boolean) wLocked.invoke(w);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static int getWarpVisits(String warpName) {
        Object w = getWarpObj(warpName);
        if (w == null) return 0;
        try {
            ensureWarpMethods(w.getClass());
            return (int) wVisits.invoke(w);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    public static double getWarpAverageRating(String warpName) {
        Object w = getWarpObj(warpName);
        if (w == null) return -1;
        try {
            ensureWarpMethods(w.getClass());
            int count = (int) wRatingCount.invoke(w);
            return count > 0 ? (double) wAvgRating.invoke(w) : -1;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    public static int getWarpTotalRatings(String warpName) {
        Object w = getWarpObj(warpName);
        if (w == null) return -1;
        try {
            ensureWarpMethods(w.getClass());
            return (int) wRatingCount.invoke(w);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    public static boolean isFavourite(Player player, String warpName) {
        Object w = getWarpObj(warpName);
        if (w == null || player == null) return false;
        try {
            ensureWarpMethods(w.getClass());
            return (boolean) wIsFavouritedBy.invoke(w, player.getUniqueId());
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static List<String> getPlayerWarpNames(Player player) {
        if (!isEnabled() || player == null) return Collections.emptyList();
        try {
            Object raw = mGetWarpsByOwner.invoke(warpManager, player.getUniqueId());
            if (!(raw instanceof Collection<?> col)) return Collections.emptyList();
            List<String> out = new ArrayList<>(col.size());
            for (Object w : col) {
                if (w == null) continue;
                ensureWarpMethods(w.getClass());
                out.add((String) wName.invoke(w));
            }
            return out;
        } catch (Throwable ignored) {
            return Collections.emptyList();
        }
    }
}
