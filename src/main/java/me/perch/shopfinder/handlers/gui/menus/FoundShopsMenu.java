package me.perch.shopfinder.handlers.gui.menus;

import me.perch.shopfinder.config.ConfigProvider;
import me.perch.shopfinder.dependencies.EssentialsXPlugin;
import me.perch.shopfinder.dependencies.PlayerWarpsPlugin;
import me.perch.shopfinder.dependencies.WGPlugin;
import me.perch.shopfinder.FindItemAddOn;
import me.perch.shopfinder.handlers.gui.PaginatedMenu;
import me.perch.shopfinder.handlers.gui.PlayerMenuUtility;
import me.perch.shopfinder.models.FoundShopItemModel;
import me.perch.shopfinder.utils.enums.CustomCmdPlaceholdersEnum;
import me.perch.shopfinder.utils.enums.PlayerPermsEnum;
import me.perch.shopfinder.utils.enums.ShopLorePlaceholdersEnum;
import me.perch.shopfinder.utils.json.ShopSearchActivityStorageUtil;
import me.perch.shopfinder.utils.LocationUtils;
import me.perch.shopfinder.utils.log.Logger;
import me.perch.shopfinder.utils.warp.EssentialWarpsUtil;
import me.perch.shopfinder.utils.warp.PlayerWarpsUtil;
import me.perch.shopfinder.utils.warp.WGRegionUtils;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemFlag;
import io.papermc.lib.PaperLib;
import me.kodysimpson.simpapi.colors.ColorTranslator;
import org.apache.commons.lang3.StringUtils;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import me.perch.shopfinder.utils.ShopHighlighter;
import me.perch.shopfinder.utils.HighlightColourManager;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class FoundShopsMenu extends PaginatedMenu {

    public static final String SHOP_STOCK_UNLIMITED = "Unlimited";
    public static final String SHOP_STOCK_UNKNOWN = "Unknown";
    private static final String NAMEDSPACE_KEY_LOCATION_DATA = "locationData";
    private final ConfigProvider configProvider;
    private final List<FoundShopItemModel> currentPageShops = new ArrayList<>();
    private final boolean isBuying;

    // -- Optimization: Caches --
    private static final Map<UUID, String> ownerNameCache = new ConcurrentHashMap<>();

    // Instance-based cache for per-player favorites.
    // Stores: <ShopItem, Data>
    private final Map<FoundShopItemModel, CachedShopData> menuDataCache = new ConcurrentHashMap<>();

    private volatile boolean hasBeenSorted = false;
    private BukkitTask loadingTask;
    private int currentRenderId = 0;

    // Preserves the pre-grouped & stably-shuffled order from CmdExecutorHandler across favorite re-sorts
    private final Map<FoundShopItemModel, Integer> initialOrder = new IdentityHashMap<>();

    // Seed for 10-minute stable randomizer
    private final int playerRandomSeed;

    public FoundShopsMenu(PlayerMenuUtility playerMenuUtility, List<FoundShopItemModel> searchResult, boolean isBuying) {
        this(playerMenuUtility, searchResult, isBuying, null);
    }

    public FoundShopsMenu(PlayerMenuUtility playerMenuUtility, List<FoundShopItemModel> searchResult,
                          boolean isBuying, Map<FoundShopItemModel, CachedShopData> precomputedCache) {
        super(playerMenuUtility, searchResult);
        configProvider = FindItemAddOn.getConfigProvider();
        this.isBuying = isBuying;

        // Create a unique seed for this player that changes exactly every 10 minutes
        long window10Min = System.currentTimeMillis() / TimeUnit.MINUTES.toMillis(10);
        this.playerRandomSeed = Objects.hash(playerMenuUtility.getOwner().getUniqueId(), window10Min);

        List<FoundShopItemModel> list = super.playerMenuUtility.getPlayerShopSearchResult();
        if (list != null && !list.isEmpty()) {
            // Preserve the grouped item order + 10-minute stable per-group shuffle from CmdExecutorHandler
            for (int i = 0; i < list.size(); i++) {
                this.initialOrder.put(list.get(i), i);
            }
            if (precomputedCache != null && !precomputedCache.isEmpty()) {
                this.menuDataCache.putAll(precomputedCache);
                sortShopsByFavourites(list);
                this.hasBeenSorted = true;
            }
        }
    }

    public FoundShopsMenu(PlayerMenuUtility playerMenuUtility, List<FoundShopItemModel> searchResult) {
        this(playerMenuUtility, searchResult, false, null);
    }

    /**
     * Precomputes nearest warp, favourite status, and shop owner name off the main thread
     * before the GUI opens so favourited warps appear immediately on Frame 1 with zero flicker.
     */
    public static Map<FoundShopItemModel, CachedShopData> precomputeShopData(Player viewer, List<FoundShopItemModel> shops) {
        Map<FoundShopItemModel, CachedShopData> out = new ConcurrentHashMap<>();
        if (viewer == null || shops == null || shops.isEmpty()) return out;
        ConfigProvider cfg = FindItemAddOn.getConfigProvider();
        long now = System.currentTimeMillis();
        boolean checkFav = cfg.NEAREST_WARP_MODE == 2 && PlayerWarpsPlugin.getIsEnabled();
        for (FoundShopItemModel shop : shops) {
            String warp = resolveNearestWarpStatic(shop, viewer, cfg);
            boolean isFav = false;
            if (checkFav && isValidWarpName(warp, cfg)) {
                isFav = me.perch.shopfinder.dependencies.EvergreenWarpsSupport.isFavourite(viewer, warp);
            }
            String owner = resolveOwnerNameStatic(shop.getShopOwner());
            out.put(shop, new CachedShopData(warp, isFav, owner, now));
        }
        return out;
    }

    private static boolean isValidWarpName(String warpName, ConfigProvider cfg) {
        return warpName != null
                && !warpName.isEmpty()
                && !warpName.equals("Checking...")
                && !warpName.equals(cfg.NO_WARP_NEAR_SHOP_ERROR_MSG)
                && !warpName.equals(cfg.NO_WG_REGION_NEAR_SHOP_ERROR_MSG);
    }

    private static String resolveNearestWarpStatic(FoundShopItemModel foundShop, Player viewingPlayer, ConfigProvider cfg) {
        switch (cfg.NEAREST_WARP_MODE) {
            case 1 -> {
                if (EssentialsXPlugin.isEnabled()) {
                    String nearestEWarp = EssentialWarpsUtil.findNearestWarp(foundShop.getShopLocation());
                    return (nearestEWarp != null && !StringUtils.isEmpty(nearestEWarp)) ? nearestEWarp
                            : cfg.NO_WARP_NEAR_SHOP_ERROR_MSG;
                }
            }
            case 2 -> {
                if (PlayerWarpsPlugin.getIsEnabled()) {
                    String nearestPlayerWarp = PlayerWarpsUtil.findNearestWarpName(
                            foundShop.getShopLocation(),
                            viewingPlayer,
                            foundShop.getShopOwner()
                    );
                    return (nearestPlayerWarp != null) ? nearestPlayerWarp
                            : cfg.NO_WARP_NEAR_SHOP_ERROR_MSG;
                }
            }
            case 3 -> {
                if (WGPlugin.isEnabled()) {
                    String nearestWGRegion = new WGRegionUtils().findNearestWGRegion(foundShop.getShopLocation());
                    return (nearestWGRegion != null && !StringUtils.isEmpty(nearestWGRegion)) ? nearestWGRegion
                            : cfg.NO_WG_REGION_NEAR_SHOP_ERROR_MSG;
                }
            }
            default -> Logger.logDebugInfo("Invalid value in 'nearest-warp-mode' in config.yml!");
        }
        return cfg.NO_WARP_NEAR_SHOP_ERROR_MSG;
    }

    private static String resolveOwnerNameStatic(UUID ownerId) {
        if (ownerId == null) return "Admin";
        String cached = ownerNameCache.get(ownerId);
        if (cached != null) return cached;

        String name = "Unknown";
        OfflinePlayer op = Bukkit.getOfflinePlayer(ownerId);
        if (op.getName() != null) name = op.getName();

        ownerNameCache.put(ownerId, name);
        return name;
    }

    // Mathematical zero-memory stable randomizer
    private int getStableRandomWeight(FoundShopItemModel shop, int seed) {
        Location loc = shop.getShopLocation();
        if (loc == null) return 0;

        int hash = seed;
        hash = 31 * hash + loc.getBlockX();
        hash = 31 * hash + loc.getBlockY();
        hash = 31 * hash + loc.getBlockZ();
        if (loc.getWorld() != null) {
            hash = 31 * hash + loc.getWorld().getName().hashCode();
        }

        // Tie break identical double-chest items
        hash = 31 * hash + Double.hashCode(shop.getShopPrice());
        if (shop.getItem() != null) {
            hash = 31 * hash + shop.getItem().getType().hashCode();
        }

        // Bitwise scramble to ensure fully shuffled distribution
        hash ^= (hash >>> 20) ^ (hash >>> 12);
        return hash ^ (hash >>> 7) ^ (hash >>> 4);
    }

    private boolean isOutOfStockMode() {
        return "oos".equalsIgnoreCase(playerMenuUtility.getOriginCommand());
    }

    @Override
    public String getMenuName() {
        if (isOutOfStockMode()) {
            return ColorTranslator.translateColorCodes("         &8• &#48ab76Out-of-Stock Shops &8•");
        }
        if (!StringUtils.isEmpty(configProvider.SHOP_SEARCH_GUI_TITLE)) {
            return ColorTranslator.translateColorCodes(configProvider.SHOP_SEARCH_GUI_TITLE);
        } else {
            return ColorTranslator.translateColorCodes("&l» &rShops");
        }
    }

    @Override
    public int getSlots() {
        return 54;
    }

    @Override
    public void handleMenu(@NotNull InventoryClickEvent event) {
        int slot = event.getSlot();
        Player player = (Player) event.getWhoClicked();

        if (handleNavigationClick(event, slot)) {
            return;
        }

        if (slot == 0) {
            String origin = playerMenuUtility.getOriginCommand();
            if ("wtbmenu".equalsIgnoreCase(origin)) {
                player.performCommand("wtbmenu");
            } else if ("wtsmenu".equalsIgnoreCase(origin)) {
                player.performCommand("wtsmenu");
            } else {
                player.closeInventory();
            }
            return;
        }

        if (event.getCurrentItem() == null || event.getCurrentItem().getType().equals(Material.AIR)) {
            return;
        }

        if (slot >= 9 && slot < 45) {
            int shopIndex = slot - 9;
            if (shopIndex >= 0 && shopIndex < currentPageShops.size()) {
                FoundShopItemModel foundShop = currentPageShops.get(shopIndex);

                // --- SHIFT CLICK: TOGGLE FAVORITE ---
                if (event.getClick() == org.bukkit.event.inventory.ClickType.SHIFT_RIGHT
                        || event.getClick() == org.bukkit.event.inventory.ClickType.SHIFT_LEFT) {

                    CachedShopData cached = menuDataCache.get(foundShop);
                    String nearestWarp = (cached != null) ? cached.nearestWarp : getNearestWarpInfo(foundShop);

                    if (isValidWarpName(nearestWarp, configProvider)) {
                        // 1. Toggle in EvergreenWarps synchronously on the main thread (also sends chat confirmation)
                        player.performCommand("w favorite " + nearestWarp);

                        // 2. Read the authoritative favourite state straight from EvergreenWarps so UI never desyncs
                        boolean actualFav = me.perch.shopfinder.dependencies.EvergreenWarpsSupport.isEnabled()
                                ? me.perch.shopfinder.dependencies.EvergreenWarpsSupport.isFavourite(player, nearestWarp)
                                : !((cached != null) && cached.isFav);

                        long now = System.currentTimeMillis();
                        String ownerName = (cached != null) ? cached.ownerName : resolveOwnerName(foundShop.getShopOwner());
                        menuDataCache.put(foundShop, new CachedShopData(nearestWarp, actualFav, ownerName, now));

                        // 3. Sync ALL other shops in this search sharing the same nearest warp
                        List<FoundShopItemModel> allResults = super.playerMenuUtility.getPlayerShopSearchResult();
                        if (allResults != null) {
                            for (FoundShopItemModel other : allResults) {
                                CachedShopData otherData = menuDataCache.get(other);
                                if (otherData != null && otherData.nearestWarp != null
                                        && otherData.nearestWarp.equalsIgnoreCase(nearestWarp)) {
                                    menuDataCache.put(other, new CachedShopData(otherData.nearestWarp, actualFav, otherData.ownerName, now));
                                }
                            }
                            // 4. Re-sort and re-render the current inventory in place (no window close/reopen flicker)
                            sortShopsByFavourites(allResults);
                            hasBeenSorted = true;
                            renderCurrentPage(allResults);
                        }
                    }
                    event.setCancelled(true);
                    return;
                }

                handleShopItemClick(event, player, foundShop);
            }
        }
    }

    private boolean handleNavigationClick(InventoryClickEvent event, int slot) {
        return switch (slot) {
            case 45 -> { handleMenuClickForNavToPrevPage(event); yield true; }
            case 46 -> { handleFirstPageClick(event); yield true; }
            case 52 -> { handleLastPageClick(event); yield true; }
            case 53 -> { handleMenuClickForNavToNextPage(event); yield true; }
            default -> false;
        };
    }

    private void handleShopItemClick(@NotNull InventoryClickEvent event, Player player, FoundShopItemModel foundShop) {
        if (isOutOfStockMode()) {
            handleOutOfStockClick(event, player, foundShop);
            return;
        }
        if (configProvider.TP_PLAYER_DIRECTLY_TO_SHOP) {
            Location directShopLocation = foundShop.getShopLocation();
            handleDirectShopTeleport(player, directShopLocation);
            if (!shouldApplyTeleportDelay(player) && directShopLocation != null) {
                String colour = HighlightColourManager.getColour(player.getUniqueId());
                ShopHighlighter.highlightAndGuide(player, directShopLocation, 600, FindItemAddOn.getInstance(), colour);
            }
        } else if (configProvider.TP_PLAYER_TO_NEAREST_WARP) {
            String nearestWarp = null;
            CachedShopData c = menuDataCache.get(foundShop);
            if (c != null) nearestWarp = c.nearestWarp();
            if (nearestWarp == null) nearestWarp = getNearestWarpInfo(foundShop);

            boolean validWarp = nearestWarp != null
                    && !nearestWarp.isEmpty()
                    && !nearestWarp.equals(configProvider.NO_WARP_NEAR_SHOP_ERROR_MSG)
                    && !nearestWarp.equals(configProvider.NO_WG_REGION_NEAR_SHOP_ERROR_MSG)
                    && !nearestWarp.equals("Checking...");

            if (validWarp) {
                Location preWarpLoc = player.getLocation().clone();
                handleWarpTeleport(player, nearestWarp);
                Location warpShopLocation = foundShop.getShopLocation();
                if (warpShopLocation != null && warpShopLocation.getWorld() != null) {
                    String colour = HighlightColourManager.getColour(player.getUniqueId());
                    Bukkit.getScheduler().runTaskLater(
                            FindItemAddOn.getInstance(),
                            () -> {
                                if (!player.isOnline()) return;
                                Location now = player.getLocation();
                                if (now.getWorld() == null || !now.getWorld().equals(warpShopLocation.getWorld())) return;
                                // Verify warp actually succeeded (player arrived near shop or moved) and chunk is loaded
                                boolean moved = !now.getWorld().equals(preWarpLoc.getWorld())
                                        || now.distanceSquared(preWarpLoc) > 9.0;
                                double distSqToShop = now.distanceSquared(warpShopLocation);
                                if (distSqToShop > 160.0 * 160.0) return;
                                if (!moved && distSqToShop > 128.0 * 128.0) return;
                                if (!warpShopLocation.getWorld().isChunkLoaded(
                                        warpShopLocation.getBlockX() >> 4, warpShopLocation.getBlockZ() >> 4)) {
                                    return;
                                }
                                ShopHighlighter.highlightAndGuide(player, warpShopLocation, 600, FindItemAddOn.getInstance(), colour);
                            },
                            30L
                    );
                }
            }
        }
        handleCustomCommands(player, foundShop.getShopLocation());
        player.closeInventory();
    }

    private void handleOutOfStockClick(@NotNull InventoryClickEvent event, Player player, FoundShopItemModel foundShop) {
        Location shopLoc = foundShop.getShopLocation();
        String colour = HighlightColourManager.getColour(player.getUniqueId());
        String nearestWarp = null;
        CachedShopData c = menuDataCache.get(foundShop);
        if (c != null) nearestWarp = c.nearestWarp();
        if (nearestWarp == null) nearestWarp = getNearestWarpInfo(foundShop);

        boolean validWarp = nearestWarp != null
                && !nearestWarp.isEmpty()
                && !nearestWarp.equals(configProvider.NO_WARP_NEAR_SHOP_ERROR_MSG)
                && !nearestWarp.equals(configProvider.NO_WG_REGION_NEAR_SHOP_ERROR_MSG)
                && !nearestWarp.equals("Checking...");

        boolean sameWorld = shopLoc != null && shopLoc.getWorld() != null
                && player.getWorld().equals(shopLoc.getWorld());
        boolean isNearby = sameWorld && player.getLocation().distanceSquared(shopLoc) <= 160.0 * 160.0;
        boolean highlightOnly = event.isRightClick() || isNearby || !validWarp;

        player.closeInventory();

        if (highlightOnly) {
            if (isNearby && shopLoc.getWorld().isChunkLoaded(shopLoc.getBlockX() >> 4, shopLoc.getBlockZ() >> 4)) {
                ShopHighlighter.highlightAndGuide(player, shopLoc, 600, FindItemAddOn.getInstance(), colour);
                player.sendMessage(ColorTranslator.translateColorCodes(
                        "&#48ab76Shops &8| &fHighlighting your out-of-stock shop at &#7db597"
                                + shopLoc.getBlockX() + ", " + shopLoc.getBlockY() + ", " + shopLoc.getBlockZ() + "&f."));
            } else if (shopLoc != null && shopLoc.getWorld() != null) {
                sendClickableShopCoords(player, shopLoc, validWarp ? nearestWarp : null);
            }
            return;
        }

        // Left Click on a distant OOS shop with a nearby warp -> warp + highlight
        Location preWarpLoc = player.getLocation().clone();
        handleWarpTeleport(player, nearestWarp);
        if (shopLoc != null && shopLoc.getWorld() != null) {
            Bukkit.getScheduler().runTaskLater(FindItemAddOn.getInstance(), () -> {
                if (!player.isOnline()) return;
                Location now = player.getLocation();
                if (now.getWorld() == null || !now.getWorld().equals(shopLoc.getWorld())) return;
                boolean moved = !now.getWorld().equals(preWarpLoc.getWorld())
                        || now.distanceSquared(preWarpLoc) > 9.0;
                double distSq = now.distanceSquared(shopLoc);
                if (distSq > 160.0 * 160.0 || (!moved && distSq > 128.0 * 128.0)) return;
                if (!shopLoc.getWorld().isChunkLoaded(shopLoc.getBlockX() >> 4, shopLoc.getBlockZ() >> 4)) return;
                ShopHighlighter.highlightAndGuide(player, shopLoc, 600, FindItemAddOn.getInstance(), colour);
            }, 30L);
        }
    }

    private void sendClickableShopCoords(Player player, Location shopLoc, String warpName) {
        String world = shopLoc.getWorld() != null ? shopLoc.getWorld().getName() : "world";
        String coords = shopLoc.getBlockX() + " " + shopLoc.getBlockY() + " " + shopLoc.getBlockZ();
        String niceCoords = shopLoc.getBlockX() + ", " + shopLoc.getBlockY() + ", " + shopLoc.getBlockZ();
        var legacy = net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.builder()
                .character('&').hexColors().build();
        net.kyori.adventure.text.Component msg = legacy.deserialize(
                "&#48ab76Shops &8| &fOut-of-stock shop &7(" + world + "): &f" + niceCoords + " ")
                .append(legacy.deserialize("&#7db597[Copy Coords]")
                        .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(
                                legacy.deserialize("&#7db597Click here &fto copy &7" + coords)))
                        .clickEvent(net.kyori.adventure.text.event.ClickEvent.copyToClipboard(coords)));
        if (warpName != null && !warpName.isBlank()) {
            msg = msg.append(legacy.deserialize(" &8• "))
                    .append(legacy.deserialize("&#48ab76[/w " + warpName + "]")
                            .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(
                                    legacy.deserialize("&#7db597Click here &fto warp to &#48ab76" + warpName)))
                            .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/w " + warpName)));
        }
        player.sendMessage(msg);
    }

    private void handleDirectShopTeleport(@NotNull Player player, Location shopLocation) {
        if (!player.hasPermission(PlayerPermsEnum.FINDITEM_SHOPTP.value())) { sendNoPermissionMessage(player); return; }
        if (shopLocation == null) return;
        UUID shopOwner = ShopSearchActivityStorageUtil.getShopOwnerUUID(shopLocation);
        if (player.getUniqueId().equals(shopOwner) && !PlayerPermsEnum.canPlayerTpToOwnShop(player)) {
            player.sendMessage(ColorTranslator.translateColorCodes(configProvider.PLUGIN_PREFIX + configProvider.SHOP_TP_NO_PERMISSION_MSG));
            return;
        }
        Location locToTeleport = LocationUtils.findSafeLocationAroundShop(shopLocation, player);
        if (locToTeleport == null) { sendUnsafeAreaMessage(player); return; }
        ShopSearchActivityStorageUtil.addPlayerVisitEntryAsync(shopLocation, player);
        if (EssentialsXPlugin.isEnabled()) EssentialsXPlugin.setLastLocation(player);
        if (shouldApplyTeleportDelay(player)) {
            long delay = Long.parseLong(configProvider.TP_DELAY_IN_SECONDS);
            String tpDelayMsg = configProvider.TP_DELAY_MESSAGE;
            if (!StringUtils.isEmpty(tpDelayMsg)) {
                player.sendMessage(ColorTranslator.translateColorCodes(configProvider.PLUGIN_PREFIX + replaceDelayPlaceholder(tpDelayMsg, delay)));
            }
            Bukkit.getScheduler().scheduleSyncDelayedTask(FindItemAddOn.getInstance(), () -> {
                PaperLib.teleportAsync(player, locToTeleport, PlayerTeleportEvent.TeleportCause.PLUGIN);
                String colour = HighlightColourManager.getColour(player.getUniqueId());
                ShopHighlighter.highlightAndGuide(player, shopLocation, 600, FindItemAddOn.getInstance(), colour);
            }, delay * 20);
        } else {
            PaperLib.teleportAsync(player, locToTeleport, PlayerTeleportEvent.TeleportCause.PLUGIN);
        }
    }

    private void handleWarpTeleport(Player player, String warpName) {
        switch (configProvider.NEAREST_WARP_MODE) {
            case 1 -> EssentialWarpsUtil.warpPlayer(player, warpName);
            case 2 -> PlayerWarpsUtil.executeWarpPlayer(player, warpName);
        }
    }

    private void handleCustomCommands(Player player, Location shopLocation) {
        if (configProvider.CUSTOM_CMDS_RUN_ENABLED && !configProvider.CUSTOM_CMDS_LIST.isEmpty() && shopLocation != null) {
            for (String cmd : configProvider.CUSTOM_CMDS_LIST) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), replaceCustomCmdPlaceholders(cmd, player, shopLocation));
            }
        }
    }

    public record CachedShopData(String nearestWarp, boolean isFav, String ownerName, long timestamp) {}

    @Override
    public void setMenuItems(List<FoundShopItemModel> foundShops) {
        if (loadingTask != null && !loadingTask.isCancelled()) {
            loadingTask.cancel();
        }

        currentRenderId++;
        final int taskRenderId = currentRenderId;

        ItemStack filler = new ItemStack(Material.ORANGE_STAINED_GLASS_PANE);
        ItemMeta meta = filler.getItemMeta();
        if (meta != null) { meta.setDisplayName(" "); filler.setItemMeta(meta); }
        for (int i = 1; i <= 8; i++) { inventory.setItem(i, filler); }
        addMenuBottomBar();
        updateNavButtonLabels(foundShops != null ? foundShops.size() : 0);

        if (foundShops == null || foundShops.isEmpty()) return;

        // If not yet sorted (fallback path when opened without precompute), run ONE sole async pass
        // and do NOT spawn a competing loadPageDataAsync that could clobber isFav=true with isFav=false.
        boolean willScanAndSort = !hasBeenSorted && configProvider.NEAREST_WARP_MODE == 2 && PlayerWarpsPlugin.getIsEnabled();
        if (willScanAndSort) {
            List<FoundShopItemModel> copyForSort = new ArrayList<>(foundShops);
            scanAndSortAsync(copyForSort, taskRenderId, inventory);
        }

        List<FoundShopItemModel> pageItemsSafeCopy = sliceCurrentPage(foundShops);
        int startIndex = MAX_ITEMS_PER_PAGE * page;
        renderItems(pageItemsSafeCopy, startIndex, true);

        if (!willScanAndSort) {
            boolean anyUncached = false;
            for (FoundShopItemModel shop : pageItemsSafeCopy) {
                if (!menuDataCache.containsKey(shop)) {
                    anyUncached = true;
                    break;
                }
            }
            if (anyUncached) {
                loadPageDataAsync(pageItemsSafeCopy, startIndex, taskRenderId);
            }
        }
    }

    private List<FoundShopItemModel> sliceCurrentPage(List<FoundShopItemModel> foundShops) {
        int maxItemsPerPage = MAX_ITEMS_PER_PAGE;
        int startIndex = maxItemsPerPage * page;
        int endIndex = Math.min(startIndex + maxItemsPerPage, foundShops.size());

        if (startIndex >= foundShops.size()) {
            startIndex = 0;
            page = 0;
            endIndex = Math.min(maxItemsPerPage, foundShops.size());
        }

        this.index = Math.max(0, endIndex - 1);
        return new ArrayList<>(foundShops.subList(startIndex, endIndex));
    }

    private void renderCurrentPage(List<FoundShopItemModel> foundShops) {
        updateNavButtonLabels(foundShops != null ? foundShops.size() : 0);
        if (foundShops == null || foundShops.isEmpty()) return;
        List<FoundShopItemModel> pageItems = sliceCurrentPage(foundShops);
        renderItems(pageItems, MAX_ITEMS_PER_PAGE * page, false);
    }

    private void sortShopsByFavourites(List<FoundShopItemModel> shops) {
        shops.sort((s1, s2) -> {
            CachedShopData c1 = menuDataCache.get(s1);
            CachedShopData c2 = menuDataCache.get(s2);

            boolean f1 = (c1 != null && c1.isFav);
            boolean f2 = (c2 != null && c2.isFav);

            // 1. Favorites always go first
            int favComp = Boolean.compare(f2, f1);
            if (favComp != 0) return favComp;

            // 2. Preserve the grouped item order + 10-minute stable shuffle (or price DESC for /wts)
            Integer o1 = initialOrder.get(s1);
            Integer o2 = initialOrder.get(s2);
            if (o1 != null && o2 != null) {
                int orderComp = Integer.compare(o1, o2);
                if (orderComp != 0) return orderComp;
            }

            if (!isBuying) {
                int priceComp = Double.compare(s2.getShopPrice(), s1.getShopPrice());
                if (priceComp != 0) return priceComp;
            }

            int w1 = getStableRandomWeight(s1, playerRandomSeed);
            int w2 = getStableRandomWeight(s2, playerRandomSeed);
            return Integer.compare(w1, w2);
        });
    }

    private void scanAndSortAsync(List<FoundShopItemModel> shopsToSort, int renderId, org.bukkit.inventory.Inventory targetInv) {
        Player viewer = playerMenuUtility.getOwner();
        if (viewer == null) return;

        loadingTask = Bukkit.getScheduler().runTaskAsynchronously(FindItemAddOn.getInstance(), () -> {
            boolean cacheUpdated = false;

            for (FoundShopItemModel shop : shopsToSort) {
                CachedShopData cached = menuDataCache.get(shop);

                boolean needsCheck = (cached == null) || (cached.timestamp == 0L);

                if (needsCheck) {
                    String nearestWarpName = (cached != null && isValidWarpName(cached.nearestWarp, configProvider))
                            ? cached.nearestWarp : getNearestWarpInfo(shop);
                    boolean isFav = false;

                    if (isValidWarpName(nearestWarpName, configProvider)) {
                        isFav = fetchIsFavouriteSafe(viewer, nearestWarpName);
                    }

                    String ownerName = (cached != null) ? cached.ownerName : resolveOwnerName(shop.getShopOwner());

                    // Mark with current timestamp so we know it's verified
                    menuDataCache.put(shop, new CachedShopData(nearestWarpName, isFav, ownerName, System.currentTimeMillis()));
                    cacheUpdated = true;
                }
            }

            if (cacheUpdated || !hasBeenSorted) {
                sortShopsByFavourites(shopsToSort);
                hasBeenSorted = true;

                Bukkit.getScheduler().runTask(FindItemAddOn.getInstance(), () -> {
                    if (currentRenderId == renderId && viewer.isOnline()
                            && viewer.getOpenInventory().getTopInventory().equals(targetInv)) {
                        playerMenuUtility.setPlayerShopSearchResult(shopsToSort);
                        renderCurrentPage(shopsToSort);
                    }
                });
            }
        });
    }

    private void loadPageDataAsync(List<FoundShopItemModel> pageItems, int startIndex, int renderId) {
        Player viewer = playerMenuUtility.getOwner();
        if (viewer == null) return;
        boolean checkFav = configProvider.NEAREST_WARP_MODE == 2 && PlayerWarpsPlugin.getIsEnabled();
        Bukkit.getScheduler().runTaskAsynchronously(FindItemAddOn.getInstance(), () -> {
            boolean updateNeeded = false;
            long now = System.currentTimeMillis();
            for (FoundShopItemModel shop : pageItems) {
                if (!menuDataCache.containsKey(shop)) {
                    String warp = getNearestWarpInfo(shop);
                    boolean isFav = checkFav && isValidWarpName(warp, configProvider)
                            && fetchIsFavouriteSafe(viewer, warp);
                    String owner = resolveOwnerName(shop.getShopOwner());
                    // putIfAbsent ensures this can NEVER overwrite an authoritative cache entry
                    if (menuDataCache.putIfAbsent(shop, new CachedShopData(warp, isFav, owner, now)) == null) {
                        updateNeeded = true;
                    }
                }
            }

            if (updateNeeded) {
                Bukkit.getScheduler().runTask(FindItemAddOn.getInstance(), () -> {
                    if (currentRenderId == renderId && viewer.isOnline()
                            && viewer.getOpenInventory().getTopInventory() == inventory) {
                        renderItems(pageItems, startIndex, false);
                    }
                });
            }
        });
    }

    private boolean fetchIsFavouriteSafe(Player player, String warpName) {
        AtomicBoolean result = new AtomicBoolean(false);
        CountDownLatch latch = new CountDownLatch(1);

        try {
            PlayerWarpsPlugin.isFavourite(player, warpName, isFav -> {
                result.set(isFav);
                latch.countDown();
            });
            latch.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            // Ignore
        }

        return result.get();
    }

    private void renderItems(List<FoundShopItemModel> pageItems, int startIndex, boolean usePartialData) {
        int shopItemSlot = 9;

        currentPageShops.clear();

        for (int i = 9; i < 45; i++) {
            if (i >= 9 + pageItems.size()) {
                inventory.setItem(i, new ItemStack(Material.AIR));
            }
        }

        for (FoundShopItemModel foundShop : pageItems) {
            if (shopItemSlot >= 45) break;

            CachedShopData data = menuDataCache.get(foundShop);

            String cachedWarp = (data != null) ? data.nearestWarp : (usePartialData ? "Checking..." : null);
            boolean cachedIsFav = (data != null) ? data.isFav : false;
            String cachedOwner = (data != null) ? data.ownerName : (usePartialData ? "Loading..." : "Unknown");

            ItemStack item = createShopItem(foundShop, cachedWarp, cachedIsFav, cachedOwner);

            if (cachedIsFav) {
                item = ensureFavouriteLoreAndGlow(item, true);
            }

            inventory.setItem(shopItemSlot, item);
            currentPageShops.add(foundShop);
            shopItemSlot++;
        }
    }

    private String resolveOwnerName(UUID ownerId) {
        if (ownerId == null) return "Admin";
        if (ownerNameCache.containsKey(ownerId)) return ownerNameCache.get(ownerId);

        String name = "Unknown";
        OfflinePlayer op = Bukkit.getOfflinePlayer(ownerId);
        if (op.getName() != null) name = op.getName();

        ownerNameCache.put(ownerId, name);
        return name;
    }

    private void setButtonName(int slot, String name) {
        ItemStack btn = inventory.getItem(slot);
        if (btn == null || btn.getType() == Material.AIR) return;
        ItemMeta m = btn.getItemMeta();
        if (m == null) return;
        m.setDisplayName(ColorTranslator.translateColorCodes(name));
        btn.setItemMeta(m);
        inventory.setItem(slot, btn);
    }

    private void updateNavButtonLabels(int totalItems) {
        int totalPages = Math.max(1, (int) Math.ceil(totalItems / (double) MAX_ITEMS_PER_PAGE));
        int currentPage = page + 1;
        int prevPage = Math.max(1, currentPage - 1);
        int nextPage = Math.min(totalPages, currentPage + 1);
        setButtonName(45, "&6« Prev &7(" + prevPage + "/" + totalPages + ")");
        setButtonName(46, "&6First &7(1/" + totalPages + ")");
        setButtonName(52, "&6Last &7(" + totalPages + "/" + totalPages + ")");
        setButtonName(53, "&6Next » &7(" + nextPage + "/" + totalPages + ")");
    }

    private @NotNull ItemStack createShopItem(@NotNull FoundShopItemModel foundShop, String cachedWarp, boolean cachedIsFav, String cachedOwnerName) {
        ItemStack item = new ItemStack(foundShop.getItem().getType(), foundShop.getItem().getAmount());
        ItemMeta meta = foundShop.getItem().getItemMeta();
        if (meta == null) {
            meta = Bukkit.getItemFactory().getItemMeta(item.getType());
        }

        List<String> lore = new ArrayList<>();
        addItemLore(lore, foundShop, cachedWarp, cachedIsFav, cachedOwnerName);
        meta.setLore(lore);

        setLocationData(meta, foundShop, cachedWarp);

        if (foundShop.getItem().getItemMeta().hasCustomModelData()) {
            meta.setCustomModelData(foundShop.getItem().getItemMeta().getCustomModelData());
        }

        item.setItemMeta(meta);
        return item;
    }

    private void addItemLore(List<String> lore, FoundShopItemModel foundShop, String cachedWarp, boolean cachedIsFav, String cachedOwnerName) {
        ItemMeta shopItemMeta = foundShop.getItem().getItemMeta();
        if (shopItemMeta != null && shopItemMeta.hasLore()) {
            for (String line : shopItemMeta.getLore()) {
                lore.add(ColorTranslator.translateColorCodes(line));
            }
        }

        List<String> loreTemplate;
        if (isBuying && configProvider.SHOP_GUI_ITEM_LORE_BUY != null) {
            loreTemplate = configProvider.SHOP_GUI_ITEM_LORE_BUY;
        } else if (!isBuying && configProvider.SHOP_GUI_ITEM_LORE_SELL != null) {
            loreTemplate = configProvider.SHOP_GUI_ITEM_LORE_SELL;
        } else {
            loreTemplate = configProvider.SHOP_GUI_ITEM_LORE;
        }

        if (cachedIsFav && !hasFavouriteLore(lore)) {
            lore.add(0, ColorTranslator.translateColorCodes("&6⭐ &7Favourited Warp"));
        }

        for (String loreLine : loreTemplate) {
            String processed;
            if (loreLine.contains(ShopLorePlaceholdersEnum.NEAREST_WARP.value())) {
                String warpDisplay = (cachedWarp != null) ? cachedWarp : configProvider.NO_WARP_NEAR_SHOP_ERROR_MSG;
                processed = loreLine.replace(ShopLorePlaceholdersEnum.NEAREST_WARP.value(), warpDisplay);
            } else {
                processed = replaceLorePlaceholders(loreLine, foundShop, cachedWarp, cachedOwnerName);
            }

            if (processed.contains("{FAV_TOGGLE}") || processed.toLowerCase(Locale.ROOT).contains("(un)favourite")) {
                String toggleWord = cachedIsFav ? "&cunfavourite" : "&afavourite";
                processed = processed
                        .replace("{FAV_TOGGLE}", toggleWord)
                        .replace("(un)favourite", toggleWord);
            }

            lore.add(ColorTranslator.translateColorCodes(processed));
        }

        if (isOutOfStockMode()) {
            boolean hasWarp = cachedWarp != null && !cachedWarp.isEmpty()
                    && !cachedWarp.equals(configProvider.NO_WARP_NEAR_SHOP_ERROR_MSG)
                    && !cachedWarp.equals(configProvider.NO_WG_REGION_NEAR_SHOP_ERROR_MSG)
                    && !cachedWarp.equals("Checking...");
            lore.add("");
            if (hasWarp) {
                lore.add(ColorTranslator.translateColorCodes("&#7db597Left Click &fto warp & highlight"));
                lore.add(ColorTranslator.translateColorCodes("&#7db597Right Click &fto highlight here"));
            } else {
                lore.add(ColorTranslator.translateColorCodes("&#7db597Left Click &fto highlight or copy coords"));
            }
        } else if (configProvider.TP_PLAYER_DIRECTLY_TO_SHOP
                && playerMenuUtility.getOwner().hasPermission(PlayerPermsEnum.FINDITEM_SHOPTP.value())) {
            lore.add(ColorTranslator.translateColorCodes(configProvider.CLICK_TO_TELEPORT_MSG));
        }
    }

    private boolean hasFavouriteLore(List<String> lore) {
        if (lore == null) return false;
        for (String s : lore) {
            String stripped = org.bukkit.ChatColor.stripColor(s == null ? "" : s);
            if (stripped != null && stripped.toLowerCase(Locale.ROOT).contains("favourite")) return true;
        }
        return false;
    }

    private ItemStack ensureFavouriteLoreAndGlow(ItemStack base, boolean alreadyHasFavLore) {
        ItemStack item = base.clone();
        ItemMeta im = item.getItemMeta();
        if (im == null) return base;

        if (!alreadyHasFavLore) {
            List<String> lore = im.hasLore() ? new ArrayList<>(im.getLore()) : new ArrayList<>();
            if (!hasFavouriteLore(lore)) {
                lore.add(0, ColorTranslator.translateColorCodes("&6⭐ &7Favourite"));
            }
            im.setLore(lore);
            item.setItemMeta(im);
        }
        return makeItemGlow(item);
    }

    private ItemStack makeItemGlow(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.addEnchant(Enchantment.UNBREAKING, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
            item.setItemMeta(meta);
        }
        return item;
    }

    private String getNearestWarpInfo(FoundShopItemModel foundShop) {
        int nearestWarpMode = configProvider.NEAREST_WARP_MODE;
        Player viewingPlayer = playerMenuUtility.getOwner();
        switch (nearestWarpMode) {
            case 1:
                if (EssentialsXPlugin.isEnabled()) {
                    String nearestEWarp = EssentialWarpsUtil.findNearestWarp(foundShop.getShopLocation());
                    return (nearestEWarp != null && !StringUtils.isEmpty(nearestEWarp)) ? nearestEWarp
                            : configProvider.NO_WARP_NEAR_SHOP_ERROR_MSG;
                }
                break;
            case 2:
                if (PlayerWarpsPlugin.getIsEnabled()) {
                    String nearestPlayerWarp = PlayerWarpsUtil.findNearestWarpName(
                            foundShop.getShopLocation(),
                            viewingPlayer,
                            foundShop.getShopOwner()
                    );
                    return (nearestPlayerWarp != null) ? nearestPlayerWarp
                            : configProvider.NO_WARP_NEAR_SHOP_ERROR_MSG;
                }
                break;
            case 3:
                if (WGPlugin.isEnabled()) {
                    String nearestWGRegion = new WGRegionUtils().findNearestWGRegion(foundShop.getShopLocation());
                    return (nearestWGRegion != null && !StringUtils.isEmpty(nearestWGRegion)) ? nearestWGRegion
                            : configProvider.NO_WG_REGION_NEAR_SHOP_ERROR_MSG;
                }
                break;
            default:
                Logger.logDebugInfo("Invalid value in 'nearest-warp-mode' in config.yml!");
        }
        return configProvider.NO_WARP_NEAR_SHOP_ERROR_MSG;
    }

    private void setLocationData(ItemMeta meta, FoundShopItemModel foundShop, String cachedWarp) {
        NamespacedKey key = new NamespacedKey("perchshopfinder", NAMEDSPACE_KEY_LOCATION_DATA.toLowerCase(Locale.ROOT));
        String locData = "";
        if (configProvider.TP_PLAYER_DIRECTLY_TO_SHOP) {
            Location shopLoc = foundShop.getShopLocation();
            locData = String.format("%s,%d,%d,%d", shopLoc.getWorld().getName(), shopLoc.getBlockX(),
                    shopLoc.getBlockY(), shopLoc.getBlockZ());
        } else if (configProvider.TP_PLAYER_TO_NEAREST_WARP) {
            locData = (cachedWarp != null) ? cachedWarp : getNearestWarpInfo(foundShop);
        }
        meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, locData);
    }

    private @NotNull String replaceLorePlaceholders(String text, @NotNull FoundShopItemModel shop, String cachedWarp, String cachedOwnerName) {
        String result = text.replace(ShopLorePlaceholdersEnum.ITEM_PRICE.value(), formatNumber(shop.getShopPrice()));

        if (result.contains(ShopLorePlaceholdersEnum.SHOP_STOCK.value())) {
            int stock = shop.getRemainingStockOrSpace();
            String stockText;
            if (stock == -2) {
                int stockOrSpace = processUnknownStockSpace(shop);
                stockText = (stockOrSpace == -2) ? SHOP_STOCK_UNKNOWN
                        : (stockOrSpace == -1 ? SHOP_STOCK_UNLIMITED : String.valueOf(stockOrSpace));
            } else {
                stockText = (stock == Integer.MAX_VALUE) ? SHOP_STOCK_UNLIMITED : String.valueOf(stock);
            }
            result = result.replace(ShopLorePlaceholdersEnum.SHOP_STOCK.value(), stockText);
        }

        result = result.replace(ShopLorePlaceholdersEnum.SHOP_PER_ITEM_QTY.value(),
                String.valueOf(shop.getItem().getAmount()));

        if (result.contains(ShopLorePlaceholdersEnum.SHOP_OWNER.value())) {
            result = result.replace(ShopLorePlaceholdersEnum.SHOP_OWNER.value(), cachedOwnerName);
        }

        if (result.contains(ShopLorePlaceholdersEnum.SHOP_LOCATION.value())) {
            Location loc = shop.getShopLocation();
            String locText = loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ();
            result = result.replace(ShopLorePlaceholdersEnum.SHOP_LOCATION.value(), locText);
        }

        result = result.replace(ShopLorePlaceholdersEnum.SHOP_WORLD.value(),
                Objects.requireNonNull(shop.getShopLocation().getWorld()).getName());

        // --- NEW PW API VISIT FETCHING ---
        String visitsText = "0";
        if (cachedWarp != null && !cachedWarp.equals(configProvider.NO_WARP_NEAR_SHOP_ERROR_MSG) && configProvider.NEAREST_WARP_MODE == 2) {
            visitsText = String.valueOf(PlayerWarpsPlugin.getWarpVisits(cachedWarp));
        } else {
            // Fallback to your internal tracker if PlayerWarps isn't being used
            visitsText = String.valueOf(ShopSearchActivityStorageUtil.getPlayerVisitCount(shop.getShopLocation()));
        }

        result = result.replace(ShopLorePlaceholdersEnum.SHOP_VISITS.value(), visitsText);

        if (result.contains(ShopLorePlaceholdersEnum.WARP_AVG_RATING.value())
                || result.contains(ShopLorePlaceholdersEnum.WARP_TOTAL_RATINGS.value())) {
            String warpName = cachedWarp;
            if (warpName == null && PlayerWarpsPlugin.getIsEnabled() && FindItemAddOn.getConfigProvider().NEAREST_WARP_MODE == 2) {
                warpName = getNearestWarpInfo(shop);
                if (warpName.equals(configProvider.NO_WARP_NEAR_SHOP_ERROR_MSG)) warpName = null;
            }

            double avg = (warpName != null) ? PlayerWarpsPlugin.getWarpAverageRating(warpName) : -1;
            int total = (warpName != null) ? PlayerWarpsPlugin.getWarpTotalRatings(warpName) : -1;
            String avgString = avg >= 0 ? String.format("%.2f", avg) : "N/A";
            String totalString = total >= 0 ? String.valueOf(total) : "N/A";
            result = result.replace(ShopLorePlaceholdersEnum.WARP_AVG_RATING.value(), avgString)
                    .replace(ShopLorePlaceholdersEnum.WARP_TOTAL_RATINGS.value(), "(" + totalString + " ratings)");
        }

        return ColorTranslator.translateColorCodes(result);
    }

    private int processUnknownStockSpace(FoundShopItemModel shop) {
        return FindItemAddOn.getQsApiInstance().processUnknownStockSpace(shop.getShopLocation(), shop.isToBuy());
    }

    private String replaceDelayPlaceholder(String tpDelayMsg, long delay) {
        return tpDelayMsg.replace("{DELAY}", String.valueOf(delay));
    }

    private String formatNumber(double number) {
        if (configProvider.SHOP_GUI_USE_SHORTER_CURRENCY_FORMAT) {
            if (number < 100_000) {
                return String.format("%,.2f", number);
            } else if (number < 1_000_000) {
                return String.format("%.2fK", number / 1_000.0);
            } else if (number < 1_000_000_000) {
                return String.format("%.2fM", number / 1_000_000.0);
            } else if (number < 1_000_000_000_000L) {
                return String.format("%.2fB", number / 1_000_000_000.0);
            } else {
                return String.format("%.2fT", number / 1_000_000_000_000.0);
            }
        } else {
            return String.format("%,.2f", number);
        }
    }

    private String replaceCustomCmdPlaceholders(String cmd, Player player, Location shopLoc) {
        return cmd
                .replace(CustomCmdPlaceholdersEnum.PLAYER_NAME.value(), player.getName())
                .replace(CustomCmdPlaceholdersEnum.SHOP_LOC_X.value(), Double.toString(shopLoc.getX()))
                .replace(CustomCmdPlaceholdersEnum.SHOP_LOC_Y.value(), Double.toString(shopLoc.getY()))
                .replace(CustomCmdPlaceholdersEnum.SHOP_LOC_Z.value(), Double.toString(shopLoc.getZ()));
    }

    private void sendNoPermissionMessage(Player player) {
        if (!StringUtils.isEmpty(configProvider.SHOP_TP_NO_PERMISSION_MSG)) {
            player.sendMessage(ColorTranslator.translateColorCodes(configProvider.PLUGIN_PREFIX
                    + configProvider.SHOP_TP_NO_PERMISSION_MSG));
        }
    }

    private void sendUnsafeAreaMessage(Player player) {
        if (!StringUtils.isEmpty(configProvider.UNSAFE_SHOP_AREA_MSG)) {
            player.sendMessage(ColorTranslator.translateColorCodes(configProvider.PLUGIN_PREFIX
                    + configProvider.UNSAFE_SHOP_AREA_MSG));
        }
    }

    private boolean shouldApplyTeleportDelay(Player player) {
        return StringUtils.isNumeric(configProvider.TP_DELAY_IN_SECONDS)
                && !"0".equals(configProvider.TP_DELAY_IN_SECONDS)
                && !PlayerPermsEnum.hasShopTpDelayBypassPermOrAdmin(player);
    }

    // --- Navigation Handlers ---
    private void handleMenuClickForNavToNextPage(InventoryClickEvent event) {
        List<FoundShopItemModel> results = super.playerMenuUtility.getPlayerShopSearchResult();
        int listSize = (results != null) ? results.size() : 0;
        int totalPages = Math.max(1, (int) Math.ceil(listSize / (double) MAX_ITEMS_PER_PAGE));
        if (page + 1 < totalPages) {
            page = page + 1;
            super.open(results);
        } else {
            if (!StringUtils.isEmpty(configProvider.SHOP_NAV_LAST_PAGE_ALERT_MSG)) {
                event.getWhoClicked().sendMessage(ColorTranslator.translateColorCodes(configProvider.PLUGIN_PREFIX + configProvider.SHOP_NAV_LAST_PAGE_ALERT_MSG));
            }
        }
    }
    private void handleMenuClickForNavToPrevPage(InventoryClickEvent event) {
        if (page == 0) {
            if (!StringUtils.isEmpty(configProvider.SHOP_NAV_FIRST_PAGE_ALERT_MSG)) {
                event.getWhoClicked().sendMessage(ColorTranslator.translateColorCodes(configProvider.PLUGIN_PREFIX + configProvider.SHOP_NAV_FIRST_PAGE_ALERT_MSG));
            }
        } else {
            page = page - 1;
            super.open(super.playerMenuUtility.getPlayerShopSearchResult());
        }
    }
    private void handleFirstPageClick(InventoryClickEvent event) {
        if (page == 0) {
            if (!StringUtils.isEmpty(configProvider.SHOP_NAV_FIRST_PAGE_ALERT_MSG)) {
                event.getWhoClicked().sendMessage(ColorTranslator.translateColorCodes(configProvider.PLUGIN_PREFIX + configProvider.SHOP_NAV_FIRST_PAGE_ALERT_MSG));
            }
        } else {
            page = 0;
            super.open(super.playerMenuUtility.getPlayerShopSearchResult());
        }
    }
    private void handleLastPageClick(InventoryClickEvent event) {
        List<FoundShopItemModel> results = super.playerMenuUtility.getPlayerShopSearchResult();
        int listSize = (results != null) ? results.size() : 0;
        int totalPages = Math.max(1, (int) Math.ceil(listSize / (double) MAX_ITEMS_PER_PAGE));
        if (page + 1 < totalPages) {
            page = totalPages - 1;
            super.open(results);
        } else {
            if (!StringUtils.isEmpty(configProvider.SHOP_NAV_LAST_PAGE_ALERT_MSG)) {
                event.getWhoClicked().sendMessage(ColorTranslator.translateColorCodes(configProvider.PLUGIN_PREFIX + configProvider.SHOP_NAV_LAST_PAGE_ALERT_MSG));
            }
        }
    }
}