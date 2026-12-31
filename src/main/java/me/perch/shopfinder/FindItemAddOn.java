package me.perch.shopfinder;

import me.perch.shopfinder.commands.*;
import me.perch.shopfinder.commands.simpapi.BuySubCmd;
import me.perch.shopfinder.commands.simpapi.HideShopSubCmd;
import me.perch.shopfinder.commands.simpapi.ReloadSubCmd;
import me.perch.shopfinder.commands.simpapi.RevealShopSubCmd;
import me.perch.shopfinder.commands.simpapi.SellSubCmd;
import me.perch.shopfinder.config.ConfigProvider;
import me.perch.shopfinder.config.ConfigSetup;
import me.perch.shopfinder.dependencies.EssentialsXPlugin;
import me.perch.shopfinder.dependencies.PlayerWarpsPlugin;
import me.perch.shopfinder.dependencies.WGPlugin;
import me.perch.shopfinder.handlers.command.CmdExecutorHandler;
import me.perch.shopfinder.handlers.gui.Menu;
import me.perch.shopfinder.handlers.gui.PlayerMenuUtility;
import me.perch.shopfinder.listeners.MenuListener;
import me.perch.shopfinder.listeners.PlayerCommandSendEventListener;
import me.perch.shopfinder.listeners.PlayerJoinEventListener;
import me.perch.shopfinder.listeners.PluginEnableEventListener;
import me.perch.shopfinder.papi.PapiRegistrar; // <-- added
import me.perch.shopfinder.quickshop.QSApi;
import me.perch.shopfinder.quickshop.impl.QSHikariAPIHandler;
import me.perch.shopfinder.scheduledtasks.Task15MinInterval;
import me.perch.shopfinder.utils.HighlightColourManager;
import me.perch.shopfinder.utils.enums.PlayerPermsEnum;
import me.perch.shopfinder.utils.json.ShopSearchActivityStorageUtil;
import me.perch.shopfinder.utils.log.Logger;
import me.perch.shopfinder.utils.UpdateChecker;
import me.perch.shopfinder.utils.ShopHighlighter;
import me.perch.shopfinder.utils.ExcludedWarpsUtil;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import me.kodysimpson.simpapi.colors.ColorTranslator;
import me.kodysimpson.simpapi.command.CommandManager;
import me.kodysimpson.simpapi.command.SubCommand;
import org.apache.commons.lang3.StringUtils;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import com.ghostchu.quickshop.QuickShop;
import com.ghostchu.quickshop.api.shop.Shop;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
public final class FindItemAddOn extends JavaPlugin {

    // ONLY FOR SNAPSHOT BUILDS
    private static final boolean ENABLE_TRIAL_PERIOD = false;
    private static final int TRIAL_END_YEAR = 2024, TRIAL_END_MONTH = 5, TRIAL_END_DAY = 5;

    private static Plugin pluginInstance;
    public FindItemAddOn() { pluginInstance = this; }
    public static Plugin getInstance() { return pluginInstance; }
    public static String serverVersion;
    private static final int BS_PLUGIN_METRIC_ID = 12382;
    private static final int SPIGOT_PLUGIN_ID = 95104;
    private static final int REPEATING_TASK_SCHEDULE_MINS = 15*60*20; // 15 minutes in ticks

    @Getter
    private static ConfigProvider configProvider;
    @Getter
    private static UpdateChecker updateChecker;

    private static boolean isPluginOutdated = false;
    private static boolean qSReremakeInstalled = false;
    private static boolean qSHikariInstalled = false;
    private static QSApi<QuickShop, Shop> qsApi;

    private static final Map<UUID, PlayerMenuUtility> playerMenuUtilityMap = new ConcurrentHashMap<>();

    private CmdExecutorHandler cmdExecutorHandler;

    // --- added: dynamic PAPI registrar so placeholders survive PlugMan/PAPI reloads
    private PapiRegistrar papiRegistrar;

    @Override
    public void onLoad() {
        Logger.logInfo("A Shop Search AddOn for QuickShop developed by myzticbean");

        if (this.getDescription().getVersion().toLowerCase().contains("snapshot")) {
            Logger.logWarning("This is a SNAPSHOT build! NOT recommended for production servers.");
            Logger.logWarning("If you find any bugs, please report them here: https://github.com/myzticbean/QSFindItemAddOn/issues");
        }
    }

    private void migrateLegacyDataFolder(String legacyName) {
        java.io.File oldDir = new java.io.File(getDataFolder().getParentFile(), legacyName);
        java.io.File newDir = getDataFolder();
        if (!oldDir.isDirectory()) return;
        if (!newDir.exists()) newDir.mkdirs();
        int copied = 0;
        try (java.util.stream.Stream<java.nio.file.Path> stream = java.nio.file.Files.walk(oldDir.toPath())) {
            for (java.nio.file.Path src : stream.toList()) {
                java.nio.file.Path rel = oldDir.toPath().relativize(src);
                if (rel.toString().isEmpty()) continue;
                String name = src.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
                if (name.endsWith(".tar.gz") || name.endsWith(".zip")) continue;
                java.nio.file.Path dst = newDir.toPath().resolve(rel);
                if (java.nio.file.Files.isDirectory(src)) {
                    if (!java.nio.file.Files.exists(dst)) java.nio.file.Files.createDirectories(dst);
                } else if (!java.nio.file.Files.exists(dst)) {
                    if (dst.getParent() != null) java.nio.file.Files.createDirectories(dst.getParent());
                    java.nio.file.Files.copy(src, dst);
                    copied++;
                }
            }
        } catch (java.io.IOException e) {
            Logger.logWarning("Failed migrating data from " + legacyName + ": " + e.getMessage());
        }
        if (copied > 0) {
            Logger.logInfo("Migrated " + copied + " file(s) from " + legacyName + " to " + getName() + ".");
        }
    }

    @Override
    public void onEnable() {
        migrateLegacyDataFolder("PerchShopFinder");
        // Data & managers
        HighlightColourManager.init(getDataFolder());
        ExcludedWarpsUtil.init(this);

        // Register Bukkit listeners
        initBukkitEventListeners();

        // Highlighter system
        ShopHighlighter.init(this);

        // Config lifecycle
        this.saveDefaultConfig();
        this.getConfig().options().copyDefaults(true);
        ConfigSetup.setupConfig();
        ConfigSetup.get().options().copyDefaults(true);
        ConfigSetup.checkForMissingProperties();
        ConfigSetup.saveConfig();
        initConfigProvider();
        ConfigSetup.copySampleConfig();

        // Commands
        this.cmdExecutorHandler = new CmdExecutorHandler();
        getCommand("outofstock").setExecutor(new OutOfStockCommand(cmdExecutorHandler));
        getCommand("shopvalue").setExecutor(new ShopValueCommand());
        initCommands();

        getCommand("wheretobuy").setExecutor(new WhereToBuyCommand());
        getCommand("wheretobuy").setTabCompleter(new ShopSearchTabCompleter());
        HighlightColourCommand hcCmd = new HighlightColourCommand();
        getCommand("highlightcolour").setExecutor(hcCmd);
        getCommand("highlightcolour").setTabCompleter(hcCmd);
        getCommand("wheretoget").setExecutor(new WhereToGetCommand());
        getCommand("wheretoget").setTabCompleter(new ShopSearchTabCompleter());
        getCommand("excludewarp").setExecutor(new ExcludeWarpCommand());
        getCommand("excludewarp").setTabCompleter(new ExcludeWarpCommand());
        getCommand("includewarp").setExecutor(new ExcludeWarpCommand());
        getCommand("includewarp").setTabCompleter(new ExcludeWarpCommand());
        getCommand("wheretosell").setExecutor(new WhereToSellCommand());
        getCommand("wheretosell").setTabCompleter(new ShopSearchTabCompleter());

        // QuickShop presence detection
        if (!Bukkit.getPluginManager().isPluginEnabled("QuickShop")
                && !Bukkit.getPluginManager().isPluginEnabled("QuickShop-Hikari")) {
            Logger.logInfo("Delaying QuickShop hook as they are not enabled yet");
        } else if (Bukkit.getPluginManager().isPluginEnabled("QuickShop")) {
            qSReremakeInstalled = true;
        } else {
            qSHikariInstalled = true;
        }

        // --- PAPI dynamic registration (works with PlugMan & /papi reload)
        papiRegistrar = new PapiRegistrar(this);
        getServer().getPluginManager().registerEvents(papiRegistrar, this);
        papiRegistrar.tryRegister(); // register immediately if PAPI is already present

        // Defer the heavy startup bits until the server has finished enabling plugins
        Bukkit.getScheduler().scheduleSyncDelayedTask(FindItemAddOn.getInstance(), this::runPluginStartupTasks);

        // Close any stale ShopFinder menus left open across a hot-reload (old classloader holders included)
        closeAllShopMenus();

        // Trial build gate (kept as-is)
        if (ENABLE_TRIAL_PERIOD) {
            Logger.logWarning("THIS IS A TRIAL BUILD!");
            LocalDateTime trialEndDate = LocalDate.of(TRIAL_END_YEAR, TRIAL_END_MONTH, TRIAL_END_DAY).atTime(LocalTime.MIDNIGHT);
            LocalDateTime today = LocalDateTime.now();
            Duration duration = Duration.between(trialEndDate, today);
            boolean hasPassed = Duration.ofDays(ChronoUnit.DAYS.between(today, trialEndDate)).isNegative();
            if (hasPassed) {
                Logger.logError("Your trial has expired! Please contact the developer.");
                getServer().getPluginManager().disablePlugin(this);
            } else {
                Logger.logWarning("You have " + Math.abs(duration.toDays()) + " days remaining in your trial.");
            }
        }
    }

    @Override
    public void onDisable() {
        // Close and clear any open /wtb /wts /oos menus BEFORE listeners unregister so items can never be taken
        closeAllShopMenus();

        // Clean up active shop highlight BlockDisplays and guide tasks
        ShopHighlighter.shutdown();
        playerMenuUtilityMap.clear();

        // Unregister PAPI expansion cleanly
        if (papiRegistrar != null) {
            papiRegistrar.unregister();
        }

        if (qsApi != null) {
            ShopSearchActivityStorageUtil.saveShopsToFile();
        } else if (!ENABLE_TRIAL_PERIOD) {
            Logger.logError("Uh oh! Looks like either this plugin has crashed or you don't have QuickShop-Hikari or QuickShop-Reremake installed.");
        }
        Logger.logInfo("Bye!");
    }

    private void closeAllShopMenus() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            try {
                Inventory top = player.getOpenInventory().getTopInventory();
                if (top == null) continue;
                InventoryHolder holder = top.getHolder();
                if (holder instanceof Menu
                        || (holder != null && holder.getClass().getName().startsWith("me.perch.shopfinder."))) {
                    top.clear();
                    player.closeInventory();
                }
            } catch (Throwable ignored) {}
        }
    }

    private void runPluginStartupTasks() {
        serverVersion = Bukkit.getServer().getVersion();
        Logger.logInfo("Server version found: " + serverVersion);

        if (!isQSReremakeInstalled() && !isQSHikariInstalled()) {
            Logger.logError("QuickShop is required to use this addon. Please install QuickShop and try again!");
            Logger.logError("Both QuickShop-Hikari and QuickShop-Reremake are supported by this addon.");
            Logger.logError("Download links:");
            Logger.logError("» QuickShop-Hikari: https://www.spigotmc.org/resources/100125");
            Logger.logError("» QuickShop-Reremake (Support ending soon): https://www.spigotmc.org/resources/62575");
            getServer().getPluginManager().disablePlugin(this);
            return;
        } else {
            Logger.logInfo("Found QuickShop-Hikari");
            qsApi = new QSHikariAPIHandler();
            qsApi.registerSubCommand();
        }

        ShopSearchActivityStorageUtil.loadShopsFromFile();
        ShopSearchActivityStorageUtil.migrateHiddenShopsToShopsJson();

        PlayerWarpsPlugin.setup();
        EssentialsXPlugin.setup();
        WGPlugin.setup();

        claimBuySellAliases();

        Logger.logInfo("Registering tasks");
        Bukkit.getServer().getScheduler().scheduleSyncRepeatingTask(this, new Task15MinInterval(), 0, REPEATING_TASK_SCHEDULE_MINS);
    }

    /**
     * Ensures /buy and /sell point directly to wheretobuy and wheretosell in the live CommandMap
     * (so ShopSearchTabCompleter works cleanly and neither Essentials nor Tebex hijacks them),
     * then syncs Brigadier command trees to all online players.
     */
    @SuppressWarnings("unchecked")
    private void claimBuySellAliases() {
        try {
            org.bukkit.command.PluginCommand wtbCmd = getCommand("wheretobuy");
            org.bukkit.command.PluginCommand wtsCmd = getCommand("wheretosell");
            if (wtbCmd == null || wtsCmd == null) return;

            org.bukkit.command.CommandMap commandMap = Bukkit.getCommandMap();
            Map<String, org.bukkit.command.Command> known = commandMap.getKnownCommands();
            known.put("buy", wtbCmd);
            known.put("evergreenshopfinder:buy", wtbCmd);
            known.put("sell", wtsCmd);
            known.put("evergreenshopfinder:sell", wtsCmd);

            try {
                java.lang.reflect.Method sync = Bukkit.getServer().getClass().getMethod("syncCommands");
                sync.invoke(Bukkit.getServer());
            } catch (Throwable ignored) {}

            for (Player p : Bukkit.getOnlinePlayers()) {
                p.updateCommands();
            }
            Logger.logInfo("Bound /buy -> /wheretobuy and /sell -> /wheretosell with live tab-completion.");
        } catch (Throwable t) {
            Logger.logWarning("Could not rebind /buy and /sell in CommandMap: " + t.getMessage());
        }
    }

    private void initCommands() {
        Logger.logInfo("Registering commands");
        initFindItemCmd();
        initFindItemAdminCmd();
    }

    private void initBukkitEventListeners() {
        Logger.logInfo("Registering Bukkit event listeners");
        this.getServer().getPluginManager().registerEvents(new PluginEnableEventListener(), this);
        this.getServer().getPluginManager().registerEvents(new PlayerCommandSendEventListener(), this);
        this.getServer().getPluginManager().registerEvents(new MenuListener(), this);
        this.getServer().getPluginManager().registerEvents(new PlayerJoinEventListener(), this);
    }

    public static void initConfigProvider() {
        configProvider = new ConfigProvider();
    }

    public static PlayerMenuUtility getPlayerMenuUtility(Player p) {
        return playerMenuUtilityMap.computeIfAbsent(p.getUniqueId(), id -> new PlayerMenuUtility(p));
    }

    public static void removePlayerMenuUtility(UUID uuid) {
        if (uuid != null) {
            playerMenuUtilityMap.remove(uuid);
        }
    }

    public static boolean getPluginOutdated() {
        return isPluginOutdated;
    }

    public static int getPluginID() {
        return SPIGOT_PLUGIN_ID;
    }

    private void initFindItemCmd() {
        List<String> alias;
        if (StringUtils.isEmpty(FindItemAddOn.getConfigProvider().FIND_ITEM_TO_SELL_AUTOCOMPLETE)
                || StringUtils.containsIgnoreCase(FindItemAddOn.getConfigProvider().FIND_ITEM_TO_SELL_AUTOCOMPLETE, " ")) {
            alias = Arrays.asList("shopsearch", "searchshop", "searchitem");
        } else {
            alias = FindItemAddOn.getConfigProvider().FIND_ITEM_COMMAND_ALIAS;
        }

        Class<? extends SubCommand>[] subCommands;
        if (FindItemAddOn.getConfigProvider().FIND_ITEM_CMD_REMOVE_HIDE_REVEAL_SUBCMDS) {
            subCommands = new Class[]{
                    SellSubCmd.class, BuySubCmd.class
            };
        } else {
            subCommands = new Class[]{
                    SellSubCmd.class, BuySubCmd.class, HideShopSubCmd.class, RevealShopSubCmd.class
            };
        }
        try {
            CommandManager.createCoreCommand(
                    this,
                    "finditem",
                    "Search for items from all shops using an interactive GUI",
                    "/finditem",
                    (commandSender, subCommandList) -> {
                        commandSender.sendMessage(ColorTranslator.translateColorCodes(""));
                        commandSender.sendMessage(ColorTranslator.translateColorCodes("&7------------------------"));
                        commandSender.sendMessage(ColorTranslator.translateColorCodes("&6&lShop Search Commands"));
                        commandSender.sendMessage(ColorTranslator.translateColorCodes("&7------------------------"));
                        for (SubCommand subCommand : subCommandList) {
                            commandSender.sendMessage(ColorTranslator.translateColorCodes("&#ff9933" + subCommand.getSyntax() + " &#a3a3c2" + subCommand.getDescription()));
                        }
                        commandSender.sendMessage(ColorTranslator.translateColorCodes(""));
                        commandSender.sendMessage(ColorTranslator.translateColorCodes("&#b3b300Command alias:"));
                        alias.forEach(alias_i -> commandSender.sendMessage(ColorTranslator.translateColorCodes("&8&l» &#2db300/" + alias_i)));
                        commandSender.sendMessage(ColorTranslator.translateColorCodes(""));
                    },
                    alias,
                    subCommands);
            Logger.logInfo("Registered /finditem command");
        } catch (NoSuchFieldException | IllegalAccessException e) {
            Logger.logError(e);
        }
    }

    private void initFindItemAdminCmd() {
        List<String> alias = List.of("fiadmin");
        try {
            CommandManager.createCoreCommand(
                    this,
                    "finditemadmin",
                    "Admin command for Shop Search addon",
                    "/finditemadmin",
                    (commandSender, subCommandList) -> {
                        if (
                                (commandSender.isOp())
                                        || (!commandSender.isOp() && (commandSender.hasPermission(PlayerPermsEnum.FINDITEM_ADMIN.value())
                                        || commandSender.hasPermission(PlayerPermsEnum.FINDITEM_RELOAD.value())))
                        ) {
                            commandSender.sendMessage(ColorTranslator.translateColorCodes(""));
                            commandSender.sendMessage(ColorTranslator.translateColorCodes("&7-----------------------------"));
                            commandSender.sendMessage(ColorTranslator.translateColorCodes("&6&lShop Search Admin Commands"));
                            commandSender.sendMessage(ColorTranslator.translateColorCodes("&7-----------------------------"));

                            for (SubCommand subCommand : subCommandList) {
                                commandSender.sendMessage(ColorTranslator.translateColorCodes("&#ff1a1a" + subCommand.getSyntax() + " &#a3a3c2" + subCommand.getDescription()));
                            }
                            commandSender.sendMessage(ColorTranslator.translateColorCodes(""));
                            commandSender.sendMessage(ColorTranslator.translateColorCodes("&#b3b300Command alias:"));
                            alias.forEach(alias_i -> commandSender.sendMessage(ColorTranslator.translateColorCodes("&8&l» &#2db300/" + alias_i)));
                            commandSender.sendMessage(ColorTranslator.translateColorCodes(""));
                        }
                    },
                    alias,
                    ReloadSubCmd.class);
            Logger.logInfo("Registered /finditemadmin command");
        } catch (NoSuchFieldException | IllegalAccessException e) {
            Logger.logError(e);
        }
    }

    public static boolean isQSReremakeInstalled() {
        return qSReremakeInstalled;
    }

    public static boolean isQSHikariInstalled() {
        return qSHikariInstalled;
    }

    public static void setQSReremakeInstalled(boolean qSReremakeInstalled) {
        FindItemAddOn.qSReremakeInstalled = qSReremakeInstalled;
    }

    public static void setQSHikariInstalled(boolean qSHikariInstalled) {
        FindItemAddOn.qSHikariInstalled = qSHikariInstalled;
    }

    public static QSApi<QuickShop, Shop> getQsApiInstance() {
        return qsApi;
    }
}
