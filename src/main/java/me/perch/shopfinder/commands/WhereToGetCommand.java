package me.perch.shopfinder.commands;

import me.perch.shopfinder.FindItemAddOn;
import me.perch.shopfinder.models.FoundShopItemModel;
import me.perch.shopfinder.utils.CustomItemMatchers;
import me.perch.shopfinder.utils.HighlightColourManager;
import me.perch.shopfinder.utils.ShopHighlighter;
import me.perch.shopfinder.utils.ShopSearchResolver;
import me.kodysimpson.simpapi.colors.ColorTranslator;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffectType;

import java.util.*;
import java.util.stream.Collectors;

public class WhereToGetCommand implements CommandExecutor {

    private static final int SEARCH_RADIUS = 100;

    private static final Map<String, PotionEffectType> FRIENDLY_POTION_EFFECTS = buildFriendlyPotionEffectMap();
    private static final Map<String, Enchantment> BOOK_NAME_TO_ENCHANTMENT = buildBookNameToEnchantmentMap();

    private static Map<String, PotionEffectType> buildFriendlyPotionEffectMap() {
        Map<String, PotionEffectType> map = new HashMap<>();
        map.put("HASTE", PotionEffectType.HASTE);
        map.put("MININGFATIGUE", PotionEffectType.MINING_FATIGUE);
        map.put("STRENGTH", PotionEffectType.STRENGTH);
        map.put("INSTANTHEALTH", PotionEffectType.INSTANT_HEALTH);
        map.put("INSTANTHARM", PotionEffectType.INSTANT_DAMAGE);
        map.put("HARM", PotionEffectType.INSTANT_DAMAGE);
        map.put("JUMPBOOST", PotionEffectType.JUMP_BOOST);
        map.put("JUMP", PotionEffectType.JUMP_BOOST);
        map.put("REGENERATION", PotionEffectType.REGENERATION);
        map.put("RESISTANCE", PotionEffectType.RESISTANCE);
        map.put("FIRERESISTANCE", PotionEffectType.FIRE_RESISTANCE);
        map.put("WATERBREATHING", PotionEffectType.WATER_BREATHING);
        map.put("NIGHTVISION", PotionEffectType.NIGHT_VISION);
        map.put("SLOWFALLING", PotionEffectType.SLOW_FALLING);
        map.put("BADOMEN", PotionEffectType.BAD_OMEN);
        map.put("HEROOFTHEVILLAGE", PotionEffectType.HERO_OF_THE_VILLAGE);
        map.put("CONDUITPOWER", PotionEffectType.CONDUIT_POWER);
        map.put("DOLPHINSGRACE", PotionEffectType.DOLPHINS_GRACE);
        map.put("LUCK", PotionEffectType.LUCK);
        map.put("BADLUCK", PotionEffectType.UNLUCK);
        map.put("ABSORPTION", PotionEffectType.ABSORPTION);
        map.put("INVISIBILITY", PotionEffectType.INVISIBILITY);
        map.put("POISON", PotionEffectType.POISON);
        map.put("SLOWNESS", PotionEffectType.SLOWNESS);
        map.put("SWIFTNESS", PotionEffectType.SPEED);
        map.put("SPEED", PotionEffectType.SPEED);
        map.put("WEAKNESS", PotionEffectType.WEAKNESS);
        map.put("WITHER", PotionEffectType.WITHER);
        map.put("LEVITATION", PotionEffectType.LEVITATION);
        map.put("GLOW", PotionEffectType.GLOWING);
        map.put("BLINDNESS", PotionEffectType.BLINDNESS);
        map.put("OOZING", PotionEffectType.OOZING);
        map.put("INFESTATION", PotionEffectType.INFESTED);
        map.put("WEAVING", PotionEffectType.WEAVING);
        map.put("WINDCHARGING", PotionEffectType.WIND_CHARGED);
        map.put("NAUSEA", PotionEffectType.NAUSEA);
        map.put("CONFUSION", PotionEffectType.NAUSEA);

        // Missing Aliases Added
        map.put("HARMING", PotionEffectType.INSTANT_DAMAGE);
        map.put("LEAPING", PotionEffectType.JUMP_BOOST);
        map.put("REGEN", PotionEffectType.REGENERATION);
        map.put("HEALING", PotionEffectType.INSTANT_HEALTH);
        map.put("DECAY", PotionEffectType.WITHER);
        map.put("DULLNESS", PotionEffectType.MINING_FATIGUE);

        return map;
    }

    private static Map<String, Enchantment> buildBookNameToEnchantmentMap() {
        Map<String, String> special = new HashMap<>();
        special.put("BINDING_CURSE", "CURSEOFBINDING");
        special.put("VANISHING_CURSE", "CURSEOFVANISHING");
        Map<String, Enchantment> map = new HashMap<>();
        for (Enchantment ench : Registry.ENCHANTMENT) {
            String key = ench.getKey().getKey().toUpperCase(Locale.ROOT);
            String bookName = special.getOrDefault(key, key.replace("_", ""));
            map.put(bookName.toLowerCase(Locale.ROOT), ench);
            if (bookName.equals("CURSEOFBINDING")) map.put("bindingcurse", ench);
            if (bookName.equals("CURSEOFVANISHING")) map.put("vanishingcurse", ench);
        }
        return map;
    }

    private static String[] remapArtAliases(String[] args) {
        if (args == null || args.length == 0) return args;
        String a0 = args[0].toLowerCase(Locale.ROOT);
        switch (a0) {
            case "art":
                return new String[]{"lore:copyright", "lore:artwork"};
            case "artmap":
                return new String[]{"lore:artwork"};
            case "playtime":
                return new String[] { "lore:playtime" };
            case "mapart":
                return new String[]{"lore:copyright"};
            case "claimblocks":
                return new String[]{"lore:claims"};
            case "bottleoenchanting":
            case "bottle_o'_enchanting":
                return new String[] { "experience_bottle" };
            case "custom_tag":
                return new String[]{"lore:ticket"};
            default:
                return args;
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ColorTranslator.translateColorCodes("&cOnly players can use this command!"));
            return true;
        }
        if (args.length == 0) {
            player.sendMessage(ColorTranslator.translateColorCodes("&eUsage: &f/where <item|lore:...|enchant|effect>"));
            return true;
        }

        // Normalize multi-word / underscore-free / plural queries before alias remap
        args = ShopSearchResolver.preprocessArgs(args);
        for (int i = 0; i < args.length; i++) {
            ShopSearchResolver.ResolvedQuery norm = ShopSearchResolver.resolveNormalized(args[i]);
            if (norm != null) {
                args[i] = norm.token();
            }
        }

        // Apply alias remap and work with all tokens
        args = remapArtAliases(args);
        final String[] searchArgs = Arrays.stream(args)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toArray(String[]::new);

        if (searchArgs.length == 0) {
            player.sendMessage(ColorTranslator.translateColorCodes("&cInvalid item!"));
            return true;
        }

        Bukkit.getScheduler().runTaskAsynchronously(FindItemAddOn.getInstance(), () -> {
            List<FoundShopItemModel> foundShops = new ArrayList<>();

            for (String singleItem : searchArgs) {
                if (singleItem.equalsIgnoreCase("unbreakable")) {
                    foundShops.addAll(FindItemAddOn.getQsApiInstance()
                            .findItemsMatchingFromAllShops(CustomItemMatchers::isUnbreakable, true, player));
                    continue;
                }

                if (singleItem.equalsIgnoreCase("voucher") || singleItem.equalsIgnoreCase("vouchers")) {
                    foundShops.addAll(FindItemAddOn.getQsApiInstance()
                            .findItemsMatchingFromAllShops(CustomItemMatchers::isVoucher, true, player));
                    continue;
                }

                if (singleItem.equalsIgnoreCase("tracker") || singleItem.equalsIgnoreCase("trackers")) {
                    foundShops.addAll(FindItemAddOn.getQsApiInstance()
                            .findItemsMatchingFromAllShops(CustomItemMatchers::isTracker, true, player));
                    continue;
                }

                if (singleItem.equalsIgnoreCase("mob_egg")) {
                    Material brownEgg = Material.getMaterial("BROWN_EGG");
                    if (brownEgg != null) {
                        List<FoundShopItemModel> eggItems = (List<FoundShopItemModel>) FindItemAddOn.getQsApiInstance()
                                .findItemBasedOnTypeFromAllShops(new ItemStack(brownEgg), true, player);
                        for (FoundShopItemModel shopItem : eggItems) {
                            ItemStack item = shopItem.getItemStack();
                            if (item == null || !item.hasItemMeta() || !item.getItemMeta().hasLore()) continue;
                            List<String> lore = item.getItemMeta().getLore();
                            if (lore != null && lore.stream().anyMatch(l -> {
                                String low = l.toLowerCase(Locale.ROOT);
                                return low.contains("contains") || low.contains("catch");
                            })) {
                                foundShops.add(shopItem);
                            }
                        }
                    }
                    continue;
                }

                if (singleItem.toLowerCase(Locale.ROOT).startsWith("lore:")) {
                    String loreSearch = singleItem.substring(5);
                    boolean isArtQuery = loreSearch.equalsIgnoreCase("copyright") || loreSearch.equalsIgnoreCase("artwork");
                    foundShops.addAll(FindItemAddOn.getQsApiInstance()
                            .findItemsMatchingFromAllShops(
                                    item -> isArtQuery
                                            ? CustomItemMatchers.isMapArtMatching(item, loreSearch)
                                            : CustomItemMatchers.loreContains(item, loreSearch),
                                    true,
                                    player
                            ));
                    continue;
                }

                Enchantment enchantment = getEnchantmentByName(singleItem);
                if (enchantment != null) {
                    foundShops.addAll(FindItemAddOn.getQsApiInstance()
                            .findItemsMatchingFromAllShops(
                                    item -> CustomItemMatchers.hasStoredEnchantment(item, enchantment),
                                    true,
                                    player
                            ));
                    continue;
                }

                PotionEffectType effect = getPotionEffectByName(singleItem);
                boolean isTurtleMaster = singleItem.equalsIgnoreCase("TURTLEMASTER");

                if (effect != null || isTurtleMaster) {
                    foundShops.addAll(FindItemAddOn.getQsApiInstance()
                            .findItemsMatchingFromAllShops(
                                    item -> CustomItemMatchers.hasPotionEffect(item, effect, isTurtleMaster),
                                    true,
                                    player
                            ));
                    continue;
                }

                if (singleItem.equalsIgnoreCase("tags") || singleItem.equalsIgnoreCase("tag")) {
                    foundShops.addAll(FindItemAddOn.getQsApiInstance()
                            .findItemsMatchingFromAllShops(CustomItemMatchers::isTagItem, true, player));
                    continue;
                }

                if (singleItem.equalsIgnoreCase("shulker_box")) {
                    foundShops.addAll(FindItemAddOn.getQsApiInstance()
                            .findItemsMatchingFromAllShops(CustomItemMatchers::isShulkerBox, true, player));
                    continue;
                }

                if (singleItem.equalsIgnoreCase("banner")) {
                    List<Material> bannerVariants = Arrays.stream(Material.values())
                            .filter(m -> m.name().endsWith("_BANNER") && !m.name().endsWith("_WALL_BANNER"))
                            .collect(Collectors.toList());
                    for (Material variant : bannerVariants) {
                        List<FoundShopItemModel> variantMatches = (List<FoundShopItemModel>) FindItemAddOn.getQsApiInstance()
                                .findItemBasedOnTypeFromAllShops(new ItemStack(variant), true, player);
                        foundShops.addAll(variantMatches);
                    }
                    continue;
                }

                String potentialMatName = singleItem.toUpperCase(Locale.ROOT);
                if (potentialMatName.equals("BOOK_AND_QUILL") || potentialMatName.equals("BOOKANDQUILL")) {
                    potentialMatName = "WRITABLE_BOOK";
                } else if (potentialMatName.equals("BOTTLE_O'_ENCHANTING")) {
                    potentialMatName = "EXPERIENCE_BOTTLE";
                }

                Material mat = Material.getMaterial(potentialMatName);
                if (mat != null && mat.isItem()) {
                    List<FoundShopItemModel> foundItems;
                    if (CustomItemMatchers.requiresUnnamedVariantFilter(mat)) {
                        foundItems = FindItemAddOn.getQsApiInstance()
                                .findItemsMatchingFromAllShops(
                                        item -> CustomItemMatchers.isUnnamedMaterial(item, mat)
                                                || CustomItemMatchers.isFullShulkerOfUnnamedMaterial(item, mat),
                                        true,
                                        player
                                );
                    } else {
                        foundItems = (List<FoundShopItemModel>) FindItemAddOn.getQsApiInstance()
                                .findItemBasedOnTypeFromAllShops(new ItemStack(mat), true, player);
                    }
                    foundShops.addAll(foundItems);
                } else {
                    List<FoundShopItemModel> byName = (List<FoundShopItemModel>) FindItemAddOn.getQsApiInstance()
                            .findItemBasedOnDisplayNameFromAllShops(singleItem, true, player);
                    foundShops.addAll(byName);
                }
            }

            Map<String, FoundShopItemModel> byLocKey = new HashMap<>();
            for (FoundShopItemModel m : foundShops) {
                Location l = m.getShopLocation();
                if (l == null || l.getWorld() == null) continue;
                String key = l.getWorld().getName() + ":" + l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ();
                byLocKey.putIfAbsent(key, m);
            }
            List<FoundShopItemModel> uniqueShops = new ArrayList<>(byLocKey.values());

            final String queryEcho = String.join(" ", searchArgs);

            Bukkit.getScheduler().runTask(FindItemAddOn.getInstance(), () -> {
                int highlighted = 0;
                String colour = HighlightColourManager.getColour(player.getUniqueId());
                Location playerLoc = player.getLocation();
                Location nearestShopLoc = null;
                double nearestDistSq = Double.MAX_VALUE;
                for (FoundShopItemModel shop : uniqueShops) {
                    Location shopLoc = shop.getShopLocation();
                    if (shopLoc != null && shopLoc.getWorld() != null &&
                            shopLoc.getWorld().equals(playerLoc.getWorld())) {
                        double distSq = shopLoc.distanceSquared(playerLoc);
                        if (distSq <= (double) SEARCH_RADIUS * SEARCH_RADIUS) {
                            ShopHighlighter.highlightShop(shopLoc, 600, FindItemAddOn.getInstance(), colour);
                            highlighted++;
                            if (distSq < nearestDistSq) {
                                nearestDistSq = distSq;
                                nearestShopLoc = shopLoc;
                            }
                        }
                    }
                }
                if (nearestShopLoc != null) {
                    ShopHighlighter.guidePlayerToShop(player, nearestShopLoc, 600, FindItemAddOn.getInstance(), colour);
                }
                player.sendMessage(ColorTranslator.translateColorCodes(
                        "&8» &fHighlighted &e" + highlighted + " &fnearby shop(s) matching &e" + queryEcho + "&a."
                ));
            });
        });

        return true;
    }

    private static Enchantment getEnchantmentByName(String name) {
        String key = name.toLowerCase(Locale.ROOT).replace("_", "").replace(" ", "");
        if (BOOK_NAME_TO_ENCHANTMENT.containsKey(key)) return BOOK_NAME_TO_ENCHANTMENT.get(key);
        for (Enchantment ench : Registry.ENCHANTMENT) {
            String enchKey = ench.getKey().getKey().toLowerCase(Locale.ROOT).replace("_", "").replace(" ", "");
            if (enchKey.equals(key) || ench.getKey().getKey().equalsIgnoreCase(name)) return ench;
        }
        return null;
    }

    private static PotionEffectType getPotionEffectByName(String name) {
        String key = name.toUpperCase(Locale.ROOT).replace("_", "").replace(" ", "");
        if (FRIENDLY_POTION_EFFECTS.containsKey(key)) return FRIENDLY_POTION_EFFECTS.get(key);
        for (PotionEffectType effect : Registry.EFFECT) {
            String effectKey = effect.getKey().getKey().toUpperCase(Locale.ROOT).replace("_", "").replace(" ", "");
            if (effectKey.equals(key)) return effect;
        }
        return null;
    }
}