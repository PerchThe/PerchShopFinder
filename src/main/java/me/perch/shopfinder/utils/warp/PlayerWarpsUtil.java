package me.perch.shopfinder.utils.warp;

import lombok.experimental.UtilityClass;
import me.perch.shopfinder.dependencies.EvergreenWarpsSupport;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

@UtilityClass
public class PlayerWarpsUtil {

    @Nullable
    public static String findNearestWarpName(Location shopLocation, Player player, UUID shopOwner) {
        return EvergreenWarpsSupport.findNearestWarpName(shopLocation, player, shopOwner);
    }

    public static boolean isOwner(Player player, String warpName) {
        return EvergreenWarpsSupport.isOwner(player, warpName);
    }

    public static void executeWarpPlayer(Player player, String warpName) {
        EvergreenWarpsSupport.teleportPlayer(player, warpName);
    }
}
