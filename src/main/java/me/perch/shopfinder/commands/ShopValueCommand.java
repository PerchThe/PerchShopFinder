package me.perch.shopfinder.commands;

import com.ghostchu.quickshop.api.shop.Shop;
import me.kodysimpson.simpapi.colors.ColorTranslator;
import me.perch.shopfinder.FindItemAddOn;
import me.perch.shopfinder.utils.enums.PlayerPermsEnum;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.text.DecimalFormat;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

public class ShopValueCommand implements CommandExecutor {

    private static final long COOLDOWN_MS = 5000L;
    private static final DecimalFormat MONEY_FMT = new DecimalFormat("#,##0.##");
    private static final DecimalFormat INT_FMT = new DecimalFormat("#,##0");

    private final Map<UUID, Long> cooldowns = new ConcurrentHashMap<>();

    private record ShopEntry(String name, int units, double totalValue) {}

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Only players can use /shopvalue!");
            return true;
        }
        if (!player.hasPermission(PlayerPermsEnum.FINDITEM_USE.value())) {
            player.sendMessage(ColorTranslator.translateColorCodes(
                    FindItemAddOn.getConfigProvider().PLUGIN_PREFIX + "&cNo permission!"));
            return true;
        }

        var qsApi = FindItemAddOn.getQsApiInstance();
        if (qsApi == null) {
            player.sendMessage(ColorTranslator.translateColorCodes(
                    FindItemAddOn.getConfigProvider().PLUGIN_PREFIX + "&cQuickShop is not ready yet."));
            return true;
        }

        long now = System.currentTimeMillis();
        Long last = cooldowns.get(player.getUniqueId());
        if (last != null && now - last < COOLDOWN_MS) {
            long sec = Math.max(1L, (COOLDOWN_MS - (now - last) + 999L) / 1000L);
            player.sendMessage(ColorTranslator.translateColorCodes(
                    FindItemAddOn.getConfigProvider().PLUGIN_PREFIX + "&cPlease wait " + sec + "s before running /shopvalue again."));
            return true;
        }
        cooldowns.put(player.getUniqueId(), now);

        player.sendMessage(ColorTranslator.translateColorCodes(
                FindItemAddOn.getConfigProvider().PLUGIN_PREFIX + "&7Calculating the total value of your shops..."));

        UUID playerId = player.getUniqueId();
        Bukkit.getScheduler().runTaskAsynchronously(FindItemAddOn.getInstance(), () -> {
            List<Shop> ownedShops = new ArrayList<>(qsApi.getAllShops(playerId));
            if (ownedShops.isEmpty()) {
                Bukkit.getScheduler().runTask(FindItemAddOn.getInstance(), () -> {
                    if (player.isOnline()) {
                        player.sendMessage(ColorTranslator.translateColorCodes(
                                FindItemAddOn.getConfigProvider().PLUGIN_PREFIX + "&7You don't own any chest shops yet."));
                    }
                });
                return;
            }

            int sellShops = 0;
            int sellInStock = 0;
            int sellOutOfStock = 0;
            double totalSellValue = 0.0;
            long totalSellItems = 0L;

            int buyShops = 0;
            int buyOpen = 0;
            int buyFull = 0;
            double totalBuyCommitment = 0.0;

            int unlimitedCount = 0;
            int unknownCount = 0;

            List<ShopEntry> topSellEntries = new ArrayList<>();

            final int batchSize = 16;
            for (int start = 0; start < ownedShops.size(); start += batchSize) {
                int end = Math.min(start + batchSize, ownedShops.size());
                List<Shop> batch = ownedShops.subList(start, end);
                List<CompletableFuture<Integer>> futures = new ArrayList<>(batch.size());
                for (Shop shop : batch) {
                    futures.add(qsApi.getRemainingStockOrSpaceFuture(shop, shop.isSelling()));
                }
                CompletableFuture.allOf(futures.toArray(CompletableFuture<?>[]::new)).join();

                for (int i = 0; i < batch.size(); i++) {
                    Shop shop = batch.get(i);
                    int count = futures.get(i).join();
                    double price = Math.max(0.0, shop.getPrice());

                    if (shop.isSelling()) {
                        sellShops++;
                        if (count == -1) {
                            unlimitedCount++;
                        } else if (count < 0) {
                            unknownCount++;
                        } else if (count == 0) {
                            sellOutOfStock++;
                        } else {
                            sellInStock++;
                            double value = count * price;
                            totalSellValue += value;
                            ItemStack item = shop.getItem();
                            int stackAmount = item != null ? Math.max(1, item.getAmount()) : 1;
                            totalSellItems += (long) count * stackAmount;
                            topSellEntries.add(new ShopEntry(formatItemName(item), count * stackAmount, value));
                        }
                    } else if (shop.isBuying()) {
                        buyShops++;
                        if (count == -1) {
                            unlimitedCount++;
                        } else if (count < 0) {
                            unknownCount++;
                        } else if (count == 0) {
                            buyFull++;
                        } else {
                            buyOpen++;
                            totalBuyCommitment += count * price;
                        }
                    }
                }
            }

            topSellEntries.sort(Comparator.comparingDouble(ShopEntry::totalValue).reversed());
            List<ShopEntry> top3 = topSellEntries.size() > 3 ? topSellEntries.subList(0, 3) : topSellEntries;

            int totalShops = ownedShops.size();
            int fSellShops = sellShops;
            int fSellInStock = sellInStock;
            int fSellOutOfStock = sellOutOfStock;
            double fTotalSellValue = totalSellValue;
            long fTotalSellItems = totalSellItems;
            int fBuyShops = buyShops;
            int fBuyOpen = buyOpen;
            int fBuyFull = buyFull;
            double fTotalBuyCommitment = totalBuyCommitment;
            int fUnlimited = unlimitedCount;
            int fUnknown = unknownCount;

            Bukkit.getScheduler().runTask(FindItemAddOn.getInstance(), () -> {
                if (!player.isOnline()) return;

                player.sendMessage(ColorTranslator.translateColorCodes("&8&m                                                  "));
                player.sendMessage(ColorTranslator.translateColorCodes(
                        "&#48ab76&lYour Shop Value &8(&f" + INT_FMT.format(totalShops) + (totalShops == 1 ? " shop" : " shops") + "&8)"));

                if (fSellShops > 0) {
                    player.sendMessage(ColorTranslator.translateColorCodes(
                            "&8• &fSell Stock Value: &#48ab76$" + MONEY_FMT.format(fTotalSellValue)
                                    + " &8(&7" + INT_FMT.format(fTotalSellItems) + " items · "
                                    + fSellInStock + " stocked, " + fSellOutOfStock + " empty&8)"));
                }

                if (fBuyShops > 0) {
                    player.sendMessage(ColorTranslator.translateColorCodes(
                            "&8• &fBuy Shop Commitment: &#7db597$" + MONEY_FMT.format(fTotalBuyCommitment)
                                    + " &8(&7" + fBuyOpen + " open, " + fBuyFull + " full&8)"));
                }

                if (!top3.isEmpty()) {
                    player.sendMessage(ColorTranslator.translateColorCodes("&8• &fTop Stocked Shops:"));
                    for (int idx = 0; idx < top3.size(); idx++) {
                        ShopEntry e = top3.get(idx);
                        player.sendMessage(ColorTranslator.translateColorCodes(
                                "  &8" + (idx + 1) + ". &f" + e.name()
                                        + " &8(&7×" + INT_FMT.format(e.units()) + "&8) &7— &#48ab76$" + MONEY_FMT.format(e.totalValue())));
                    }
                }

                if (fUnlimited > 0 || fUnknown > 0) {
                    List<String> notes = new ArrayList<>();
                    if (fUnlimited > 0) notes.add(fUnlimited + " unlimited");
                    if (fUnknown > 0) notes.add(fUnknown + " uncached");
                    player.sendMessage(ColorTranslator.translateColorCodes(
                            "&8  (" + String.join(", ", notes) + " excluded from totals)"));
                }
                player.sendMessage(ColorTranslator.translateColorCodes("&8&m                                                  "));
            });
        });

        return true;
    }

    private static String formatItemName(ItemStack item) {
        if (item == null) return "Unknown Item";
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.hasDisplayName()) {
            String stripped = ChatColor.stripColor(meta.getDisplayName());
            if (stripped != null && !stripped.isBlank()) {
                return stripped.length() > 28 ? stripped.substring(0, 27) + "…" : stripped;
            }
        }
        String raw = item.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        StringBuilder sb = new StringBuilder(raw.length());
        boolean cap = true;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == ' ') {
                sb.append(c);
                cap = true;
            } else {
                sb.append(cap ? Character.toUpperCase(c) : c);
                cap = false;
            }
        }
        return sb.toString();
    }
}
