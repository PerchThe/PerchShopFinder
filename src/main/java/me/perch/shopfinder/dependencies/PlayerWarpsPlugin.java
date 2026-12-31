package me.perch.shopfinder.dependencies;

import lombok.experimental.UtilityClass;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.function.Consumer;

/**
 * Facade for player-warp lookups backed natively by EvergreenWarps.
 */
@UtilityClass
public class PlayerWarpsPlugin {

    public static void setup() {
        EvergreenWarpsSupport.setup();
    }

    public static boolean getIsEnabled() {
        return EvergreenWarpsSupport.isEnabled();
    }

    public static boolean isWarpLocked(Player player, String warpName) {
        return EvergreenWarpsSupport.isWarpLocked(warpName);
    }

    /**
     * Returns the average rating for a given warp name, or -1 if not available.
     */
    public static double getWarpAverageRating(String warpName) {
        return EvergreenWarpsSupport.getWarpAverageRating(warpName);
    }

    /**
     * Returns the total number of ratings for a given warp name, or -1 if not available.
     */
    public static int getWarpTotalRatings(String warpName) {
        return EvergreenWarpsSupport.getWarpTotalRatings(warpName);
    }

    public static int getWarpVisits(String warpName) {
        return EvergreenWarpsSupport.getWarpVisits(warpName);
    }

    /**
     * Checks if a warp is a favourite for the given player and invokes the callback.
     */
    public static void isFavourite(Player player, String warpName, Consumer<Boolean> callback) {
        callback.accept(EvergreenWarpsSupport.isFavourite(player, warpName));
    }

    /**
     * Returns a list of warp names owned by the given player.
     */
    public static List<String> getPlayerWarpNames(Player player) {
        return EvergreenWarpsSupport.getPlayerWarpNames(player);
    }
}
