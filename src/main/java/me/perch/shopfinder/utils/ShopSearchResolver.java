package me.perch.shopfinder.utils;

import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.potion.PotionEffectType;

import java.util.*;

/**
 * Smart resolver for /wtb and /wts queries:
 * 1. Preserves multi-item space-separated searches (e.g. DeluxeMenus wool lists) when every arg is already exact.
 * 2. Joins multi-word item queries ("diamond sword", "netherite ingot", "silk touch", "fire resistance").
 * 3. Handles underscore-free, hyphenated, pluralized, and common shorthand queries ("diamondsword", "elytras", "mending book", "gapple").
 * 4. Provides Damerau-Levenshtein fuzzy matching as a fallback ONLY after exact + shop display-name searches miss.
 */
public final class ShopSearchResolver {

    public record ResolvedQuery(String token, String displayName, boolean fuzzy) {}

    private static final Map<String, String> SPECIAL_ALIASES = buildSpecialAliases();
    private static final Map<String, Material> NORMALIZED_MATERIALS = buildNormalizedMaterials();
    private static final Map<String, String> NORMALIZED_ENCHANTS = buildNormalizedEnchants();
    private static final Map<String, String> NORMALIZED_POTIONS = buildNormalizedPotions();

    // Candidate pool for fuzzy fallback: normalizedKey -> (canonicalToken, prettyName)
    private static final Map<String, String[]> FUZZY_CANDIDATES = buildFuzzyCandidates();

    private ShopSearchResolver() {}

    public static String normalizeKey(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (Character.isLetterOrDigit(ch)) {
                sb.append(Character.toLowerCase(ch));
            }
        }
        return sb.toString();
    }

    private static Map<String, String> buildSpecialAliases() {
        Map<String, String> m = new HashMap<>();
        m.put("art", "art");
        m.put("artmap", "artmap");
        m.put("artmaps", "artmap");
        m.put("mapart", "mapart");
        m.put("maparts", "mapart");
        m.put("playtime", "playtime");
        m.put("claimblock", "claimblocks");
        m.put("claimblocks", "claimblocks");
        m.put("customtag", "custom_tag");
        m.put("customtags", "custom_tag");
        m.put("voucher", "voucher");
        m.put("vouchers", "voucher");
        m.put("tracker", "tracker");
        m.put("trackers", "tracker");
        m.put("mobegg", "mob_egg");
        m.put("mobeggs", "mob_egg");
        m.put("safarinet", "mob_egg");
        m.put("safarinets", "mob_egg");
        m.put("tag", "tags");
        m.put("tags", "tags");
        m.put("shulker", "shulker_box");
        m.put("shulkers", "shulker_box");
        m.put("shulkerbox", "shulker_box");
        m.put("shulkerboxes", "shulker_box");
        m.put("banner", "banner");
        m.put("banners", "banner");
        m.put("bookandquill", "WRITABLE_BOOK");
        m.put("bookquill", "WRITABLE_BOOK");
        m.put("bottleoenchanting", "EXPERIENCE_BOTTLE");
        m.put("xpbottle", "EXPERIENCE_BOTTLE");
        m.put("expbottle", "EXPERIENCE_BOTTLE");
        m.put("enchantingbottle", "EXPERIENCE_BOTTLE");
        m.put("gap", "GOLDEN_APPLE");
        m.put("gapple", "GOLDEN_APPLE");
        m.put("goldapple", "GOLDEN_APPLE");
        m.put("egap", "ENCHANTED_GOLDEN_APPLE");
        m.put("egapple", "ENCHANTED_GOLDEN_APPLE");
        m.put("notchapple", "ENCHANTED_GOLDEN_APPLE");
        m.put("godapple", "ENCHANTED_GOLDEN_APPLE");
        m.put("elytras", "ELYTRA");
        m.put("fireres", "FIRE_RESISTANCE");
        m.put("turtlemaster", "TURTLEMASTER");

        // Froglights by color name
        m.put("greenfroglight", "VERDANT_FROGLIGHT");
        m.put("limefroglight", "VERDANT_FROGLIGHT");
        m.put("purplefroglight", "PEARLESCENT_FROGLIGHT");
        m.put("pinkfroglight", "PEARLESCENT_FROGLIGHT");
        m.put("magentafroglight", "PEARLESCENT_FROGLIGHT");
        m.put("yellowfroglight", "OCHRE_FROGLIGHT");
        m.put("orangefroglight", "OCHRE_FROGLIGHT");
        m.put("goldfroglight", "OCHRE_FROGLIGHT");

        // Common vanilla colloquial names
        m.put("totem", "TOTEM_OF_UNDYING");
        m.put("rocket", "FIREWORK_ROCKET");
        m.put("firework", "FIREWORK_ROCKET");
        m.put("lapis", "LAPIS_LAZULI");
        m.put("cobble", "COBBLESTONE");
        m.put("mossycobble", "MOSSY_COBBLESTONE");
        m.put("echest", "ENDER_CHEST");
        m.put("workbench", "CRAFTING_TABLE");
        m.put("goldcarrot", "GOLDEN_CARROT");
        m.put("witherskull", "WITHER_SKELETON_SKULL");
        m.put("netheriteupgrade", "NETHERITE_UPGRADE_SMITHING_TEMPLATE");
        m.put("netheritetemplate", "NETHERITE_UPGRADE_SMITHING_TEMPLATE");
        m.put("upgradetemplate", "NETHERITE_UPGRADE_SMITHING_TEMPLATE");
        m.put("smithingtemplate", "NETHERITE_UPGRADE_SMITHING_TEMPLATE");
        m.put("xp", "EXPERIENCE_BOTTLE");
        m.put("exp", "EXPERIENCE_BOTTLE");
        m.put("clayball", "CLAY_BALL");
        m.put("glowink", "GLOW_INK_SAC");
        m.put("ink", "INK_SAC");
        m.put("turtlehelmet", "TURTLE_HELMET");
        m.put("turtleshell", "TURTLE_HELMET");
        m.put("dragonbreath", "DRAGON_BREATH");
        m.put("dragonsbreath", "DRAGON_BREATH");
        m.put("ominouskey", "OMINOUS_TRIAL_KEY");
        m.put("gunpowder", "GUNPOWDER");
        m.put("creeperhead", "CREEPER_HEAD");
        m.put("zombiehead", "ZOMBIE_HEAD");
        m.put("skeletonskull", "SKELETON_SKULL");
        m.put("piglinhead", "PIGLIN_HEAD");
        m.put("pearl", "ENDER_PEARL");
        m.put("enderpearls", "ENDER_PEARL");
        m.put("eyeofender", "ENDER_EYE");
        m.put("endereyes", "ENDER_EYE");
        m.put("blazepowder", "BLAZE_POWDER");
        m.put("blazerods", "BLAZE_ROD");
        m.put("breezerods", "BREEZE_ROD");
        m.put("windcharges", "WIND_CHARGE");
        m.put("hardenedclay", "TERRACOTTA");
        return m;
    }

    private static Map<String, Material> buildNormalizedMaterials() {
        Map<String, Material> map = new HashMap<>();
        for (Material mat : Material.values()) {
            if (!mat.isItem() || mat.isLegacy()) continue;
            map.put(normalizeKey(mat.name()), mat);
        }
        return map;
    }

    private static Map<String, String> buildNormalizedEnchants() {
        Map<String, String> map = new HashMap<>();
        for (Enchantment ench : Registry.ENCHANTMENT) {
            String key = ench.getKey().getKey();
            String norm = normalizeKey(key);
            map.put(norm, key);
            if (key.equalsIgnoreCase("binding_curse")) {
                map.put("curseofbinding", key);
                map.put("bindingcurse", key);
            } else if (key.equalsIgnoreCase("vanishing_curse")) {
                map.put("curseofvanishing", key);
                map.put("vanishingcurse", key);
            }
        }
        return map;
    }

    private static Map<String, String> buildNormalizedPotions() {
        Map<String, String> map = new HashMap<>();
        for (PotionEffectType eff : Registry.EFFECT) {
            String key = eff.getKey().getKey();
            map.put(normalizeKey(key), key);
        }
        String[][] aliases = {
                {"haste", "HASTE"}, {"miningfatigue", "MINING_FATIGUE"}, {"dullness", "MINING_FATIGUE"},
                {"strength", "STRENGTH"}, {"instanthealth", "INSTANT_HEALTH"}, {"healing", "INSTANT_HEALTH"},
                {"instantharm", "INSTANT_DAMAGE"}, {"harm", "INSTANT_DAMAGE"}, {"harming", "INSTANT_DAMAGE"},
                {"jumpboost", "JUMP_BOOST"}, {"jump", "JUMP_BOOST"}, {"leaping", "JUMP_BOOST"},
                {"regeneration", "REGENERATION"}, {"regen", "REGENERATION"},
                {"resistance", "RESISTANCE"}, {"fireresistance", "FIRE_RESISTANCE"}, {"fireres", "FIRE_RESISTANCE"},
                {"waterbreathing", "WATER_BREATHING"}, {"nightvision", "NIGHT_VISION"},
                {"slowfalling", "SLOW_FALLING"}, {"invisibility", "INVISIBILITY"},
                {"poison", "POISON"}, {"slowness", "SLOWNESS"}, {"swiftness", "SPEED"}, {"speed", "SPEED"},
                {"weakness", "WEAKNESS"}, {"wither", "WITHER"}, {"decay", "WITHER"},
                {"levitation", "LEVITATION"}, {"glow", "GLOWING"}, {"blindness", "BLINDNESS"},
                {"turtlemaster", "TURTLEMASTER"}
        };
        for (String[] pair : aliases) {
            map.putIfAbsent(pair[0], pair[1]);
        }
        return map;
    }

    private static Map<String, String[]> buildFuzzyCandidates() {
        Map<String, String[]> map = new LinkedHashMap<>();
        for (Map.Entry<String, Material> e : NORMALIZED_MATERIALS.entrySet()) {
            map.put(e.getKey(), new String[]{e.getValue().name(), prettyName(e.getValue().name())});
        }
        for (Map.Entry<String, String> e : NORMALIZED_ENCHANTS.entrySet()) {
            map.putIfAbsent(e.getKey(), new String[]{e.getValue(), prettyName(e.getValue())});
        }
        for (Map.Entry<String, String> e : NORMALIZED_POTIONS.entrySet()) {
            map.putIfAbsent(e.getKey(), new String[]{e.getValue(), prettyName(e.getValue())});
        }
        String[][] specials = {
                {"voucher", "voucher", "Voucher"},
                {"tracker", "tracker", "Tracker"},
                {"mobegg", "mob_egg", "Mob Egg"},
                {"shulkerbox", "shulker_box", "Shulker Box"},
                {"claimblocks", "claimblocks", "Claim Blocks"},
                {"customtag", "custom_tag", "Custom Tag"},
                {"mapart", "mapart", "MapArt"},
                {"artmap", "artmap", "ArtMap"},
                {"banner", "banner", "Banner"},
                {"tags", "tags", "Tags"},
                {"greenfroglight", "VERDANT_FROGLIGHT", "Verdant Froglight"},
                {"purplefroglight", "PEARLESCENT_FROGLIGHT", "Pearlescent Froglight"},
                {"pinkfroglight", "PEARLESCENT_FROGLIGHT", "Pearlescent Froglight"},
                {"yellowfroglight", "OCHRE_FROGLIGHT", "Ochre Froglight"},
                {"orangefroglight", "OCHRE_FROGLIGHT", "Ochre Froglight"},
                {"netheriteupgrade", "NETHERITE_UPGRADE_SMITHING_TEMPLATE", "Netherite Upgrade"},
                {"witherskull", "WITHER_SKELETON_SKULL", "Wither Skeleton Skull"},
                {"firework", "FIREWORK_ROCKET", "Firework Rocket"},
                {"totem", "TOTEM_OF_UNDYING", "Totem Of Undying"},
                {"lapis", "LAPIS_LAZULI", "Lapis Lazuli"},
                {"cobble", "COBBLESTONE", "Cobblestone"},
                {"echest", "ENDER_CHEST", "Ender Chest"}
        };
        for (String[] s : specials) {
            map.putIfAbsent(s[0], new String[]{s[1], s[2]});
        }
        return map;
    }

    /**
     * Checks if a single argument is already a valid exact item, alias, enchantment, potion, or lore: query.
     */
    public static boolean isExactValidToken(String arg) {
        if (arg == null || arg.isEmpty()) return false;
        String lower = arg.toLowerCase(Locale.ROOT);
        if (lower.startsWith("lore:")) return true;
        if (SPECIAL_ALIASES.containsKey(normalizeKey(arg)) && !arg.contains(" ")) {
            // Exact single-token alias
            if (lower.equals("art") || lower.equals("artmap") || lower.equals("mapart")
                    || lower.equals("playtime") || lower.equals("claimblocks") || lower.equals("custom_tag")
                    || lower.equals("voucher") || lower.equals("vouchers") || lower.equals("tracker")
                    || lower.equals("trackers") || lower.equals("mob_egg") || lower.equals("tags")
                    || lower.equals("tag") || lower.equals("shulker_box") || lower.equals("banner")
                    || lower.equals("turtlemaster")) {
                return true;
            }
        }
        Material mat = Material.getMaterial(arg.toUpperCase(Locale.ROOT));
        if (mat != null && mat.isItem()) return true;
        String norm = normalizeKey(arg);
        return NORMALIZED_ENCHANTS.containsKey(norm) || NORMALIZED_POTIONS.containsKey(norm);
    }

    /**
     * Normalizes raw command arguments:
     * - Keeps multi-item queries intact when every arg is already an exact token (e.g. DeluxeMenus wool lists).
     * - Joins multi-word queries ("diamond sword", "fire resistance", "mending book") into a single token
     *   when they aren't a list of already-valid exact tokens.
     */
    public static String[] preprocessArgs(String[] args) {
        if (args == null || args.length <= 1) return args;
        boolean allExact = true;
        for (String a : args) {
            if (!isExactValidToken(a)) {
                allExact = false;
                break;
            }
        }
        if (allExact) {
            return args;
        }
        return new String[]{String.join(" ", args)};
    }

    /**
     * Attempts exact, underscore-free, space-free, singularized, and alias resolution (NO typo guessing).
     * Returns null if not an exact/normalized match (so caller can try shop display-name search first).
     */
    public static ResolvedQuery resolveNormalized(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String trimmed = raw.trim();
        if (trimmed.toLowerCase(Locale.ROOT).startsWith("lore:")) {
            return new ResolvedQuery(trimmed, trimmed, false);
        }

        String norm = normalizeKey(trimmed);
        if (norm.isEmpty()) return null;

        // 1. Special aliases (handles "mob eggs", "claim blocks", "shulker box", "gapple", etc.)
        String special = SPECIAL_ALIASES.get(norm);
        if (special != null) {
            return new ResolvedQuery(special, prettyName(special), false);
        }

        // 2. Exact normalized Material (handles "diamond sword", "diamondsword", "diamond-sword")
        Material mat = NORMALIZED_MATERIALS.get(norm);
        if (mat != null) {
            return new ResolvedQuery(mat.name(), prettyName(mat.name()), false);
        }

        // 3. Enchantment (also handles trailing "book", e.g. "mending book", "silk touch book")
        String ench = NORMALIZED_ENCHANTS.get(norm);
        if (ench == null && norm.endsWith("book") && norm.length() > 4) {
            ench = NORMALIZED_ENCHANTS.get(norm.substring(0, norm.length() - 4));
        }
        if (ench != null) {
            return new ResolvedQuery(ench, prettyName(ench), false);
        }

        // 4. Potion effect (also handles trailing "potion", e.g. "fire resistance potion", "speed potion")
        String pot = NORMALIZED_POTIONS.get(norm);
        if (pot == null && norm.endsWith("potion") && norm.length() > 6) {
            pot = NORMALIZED_POTIONS.get(norm.substring(0, norm.length() - 6));
        }
        if (pot != null) {
            return new ResolvedQuery(pot, prettyName(pot), false);
        }

        // 5. Simple singularization for plurals ("diamonds", "torches", "firework rockets", "bookshelves")
        for (String singular : singularCandidates(norm)) {
            String sp = SPECIAL_ALIASES.get(singular);
            if (sp != null) {
                return new ResolvedQuery(sp, prettyName(sp), false);
            }
            Material sm = NORMALIZED_MATERIALS.get(singular);
            if (sm != null) {
                return new ResolvedQuery(sm.name(), prettyName(sm.name()), false);
            }
        }

        return null;
    }

    /**
     * Fuzzy Damerau-Levenshtein fallback. Call ONLY after resolveNormalized AND display-name search miss!
     */
    public static ResolvedQuery resolveFuzzy(String raw) {
        String norm = normalizeKey(raw);
        int len = norm.length();
        if (len < 4) return null;

        int maxDist = (len <= 5) ? 1 : (len <= 10 ? 2 : 3);

        // Strip trailing "book" / "potion" for fuzzy enchant/potion queries too
        List<String> probes = new ArrayList<>(2);
        probes.add(norm);
        if (norm.endsWith("book") && len > 7) probes.add(norm.substring(0, len - 4));
        if (norm.endsWith("potion") && len > 9) probes.add(norm.substring(0, len - 6));

        String bestToken = null;
        String bestPretty = null;
        int bestDist = Integer.MAX_VALUE;
        int bestLenDiff = Integer.MAX_VALUE;
        boolean bestSameFirst = false;

        for (String probe : probes) {
            int pLen = probe.length();
            int pMax = (pLen <= 5) ? 1 : (pLen <= 10 ? 2 : 3);
            char firstChar = probe.charAt(0);

            for (Map.Entry<String, String[]> entry : FUZZY_CANDIDATES.entrySet()) {
                String cand = entry.getKey();
                int lenDiff = Math.abs(cand.length() - pLen);
                if (lenDiff > pMax) continue;

                int dist = damerauLevenshtein(probe, cand, pMax);
                if (dist > pMax) continue;

                boolean sameFirst = !cand.isEmpty() && cand.charAt(0) == firstChar;
                if (dist < bestDist
                        || (dist == bestDist && sameFirst && !bestSameFirst)
                        || (dist == bestDist && sameFirst == bestSameFirst && lenDiff < bestLenDiff)) {
                    bestDist = dist;
                    bestSameFirst = sameFirst;
                    bestLenDiff = lenDiff;
                    bestToken = entry.getValue()[0];
                    bestPretty = entry.getValue()[1];
                }
            }
        }

        if (bestToken == null) return null;
        return new ResolvedQuery(bestToken, bestPretty, true);
    }

    private static List<String> singularCandidates(String norm) {
        List<String> list = new ArrayList<>(3);
        if (norm.endsWith("ies") && norm.length() > 4) {
            list.add(norm.substring(0, norm.length() - 3) + "y");
        }
        if (norm.endsWith("ves") && norm.length() > 4) {
            list.add(norm.substring(0, norm.length() - 3) + "f");
        }
        if (norm.endsWith("es") && norm.length() > 3) {
            list.add(norm.substring(0, norm.length() - 2));
        }
        if (norm.endsWith("s") && norm.length() > 3) {
            list.add(norm.substring(0, norm.length() - 1));
        }
        return list;
    }

    private static int damerauLevenshtein(String a, String b, int limit) {
        int m = a.length();
        int n = b.length();
        if (Math.abs(m - n) > limit) return limit + 1;
        int[][] dp = new int[m + 1][n + 1];
        for (int i = 0; i <= m; i++) dp[i][0] = i;
        for (int j = 0; j <= n; j++) dp[0][j] = j;

        for (int i = 1; i <= m; i++) {
            int rowMin = limit + 1;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= n; j++) {
                char cb = b.charAt(j - 1);
                int cost = (ca == cb) ? 0 : 1;
                int v = Math.min(Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1), dp[i - 1][j - 1] + cost);
                if (i > 1 && j > 1 && ca == b.charAt(j - 2) && a.charAt(i - 2) == cb) {
                    v = Math.min(v, dp[i - 2][j - 2] + 1);
                }
                dp[i][j] = v;
                if (v < rowMin) rowMin = v;
            }
            if (rowMin > limit) return limit + 1;
        }
        return dp[m][n];
    }

    public static String prettyName(String token) {
        if (token == null || token.isEmpty()) return "";
        String[] parts = token.toLowerCase(Locale.ROOT).split("_");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(parts[i].charAt(0))).append(parts[i].substring(1));
        }
        return sb.toString();
    }
}
