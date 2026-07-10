package pt.henrique.tphandler;

import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import pt.henrique.tphandler.combatlog.CombatLogHook;
import pt.henrique.tphandler.command.*;
import pt.henrique.tphandler.deathchest.DeathChestHook;
import pt.henrique.tphandler.deathchest.DeathChestManager;
import pt.henrique.tphandler.economy.EconomyManager;
import pt.henrique.tphandler.home.HomeManager;
import pt.henrique.tphandler.hook.PlayerSettingsHook;
import pt.henrique.tphandler.i18n.LangManager;
import pt.henrique.tphandler.storage.DatabaseManager;
import pt.henrique.tphandler.teleport.TeleportManager;
import pt.henrique.tphandler.tpa.TpaManager;

public final class TPHandler extends JavaPlugin {

    private LangManager langManager;
    private DatabaseManager databaseManager;
    private EconomyManager economyManager;
    private CombatLogHook combatLogHook;
    private PlayerSettingsHook playerSettingsHook;
    private DeathChestHook deathChestHook;
    private DeathChestManager deathChestManager;
    private HomeManager homeManager;
    private TpaManager tpaManager;
    private TeleportManager teleportManager;

    @Override
    public void onEnable() {
        // Save default config
        saveDefaultConfig();

        // Initialize PlayerSettings hook (per-player language)
        playerSettingsHook = new PlayerSettingsHook();
        playerSettingsHook.init(getLogger());

        // Initialize managers in dependency order
        langManager = new LangManager(this, playerSettingsHook);
        databaseManager = new DatabaseManager(this);
        economyManager = new EconomyManager(this);
        combatLogHook = new CombatLogHook(this);
        homeManager = new HomeManager(this);
        tpaManager = new TpaManager(this);
        teleportManager = new TeleportManager(this);

        // Initialize DeathChest integration
        deathChestHook = new DeathChestHook(this);
        deathChestManager = new DeathChestManager(this, deathChestHook);

        // Register commands
        TPHandlerCommand tphCmd = new TPHandlerCommand(this);
        PluginCommand tphCommand = getCommand("tphandler");
        if (tphCommand != null) {
            tphCommand.setExecutor(tphCmd);
            tphCommand.setTabCompleter(tphCmd);
        }

        registerCommand("home", new HomeCommand(this));
        registerCommand("sethome", new SetHomeCommand(this));
        registerCommand("delhome", new DelHomeCommand(this));

        TpaCommand tpaCommand = new TpaCommand(this);
        PluginCommand tpaCmd = getCommand("tpa");
        if (tpaCmd != null) {
            tpaCmd.setExecutor(tpaCommand);
            tpaCmd.setTabCompleter(tpaCommand);
        }

        // /tpcancel routes to the same handler (treats as /tpa cancel)
        PluginCommand tpCancelCmd = getCommand("tpcancel");
        if (tpCancelCmd != null) {
            tpCancelCmd.setExecutor(tpaCommand);
            tpCancelCmd.setTabCompleter(tpaCommand);
        }

        registerCommand("tpaccept", new TpacceptCommand(this));
        registerCommand("tpdeny", new TpdenyCommand(this));

        // Register /deathchest command (conflict-safe)
        registerDeathChestCommand();

        getLogger().info("TPHandler has been enabled!");
    }

    @Override
    public void onDisable() {
        if (deathChestManager != null) {
            deathChestManager.shutdown();
        }
        if (databaseManager != null) {
            databaseManager.close();
        }
        getLogger().info("TPHandler has been disabled!");
    }

    /**
     * Registers /deathchest command only if it won't conflict with the DeathChest plugin.
     * Falls back to /tph dc (always available via TPHandlerCommand).
     */
    private void registerDeathChestCommand() {
        if (!deathChestHook.isAvailable() || !getConfig().getBoolean("deathchestTeleport.enabled", true)) {
            return;
        }

        boolean preferDeathchestTp = getConfig().getBoolean("deathchestTeleport.command.preferDeathchestTp", true);

        if (preferDeathchestTp) {
            // Check for conflict: does DeathChest plugin already register /deathchest?
            PluginCommand existing = Bukkit.getPluginCommand("deathchest");
            if (existing != null && existing.getPlugin() != this) {
                getLogger().info("[DeathChest] /deathchest command already registered by " +
                        existing.getPlugin().getName() + ". Using /tph dc instead.");
                return;
            }

            // Register our /deathchest command
            PluginCommand dcCmd = getCommand("deathchest");
            if (dcCmd != null) {
                DeathChestCommand dcCommand = new DeathChestCommand(this);
                dcCmd.setExecutor(dcCommand);
                dcCmd.setTabCompleter(dcCommand);
                getLogger().info("[DeathChest] Registered /deathchest tp command.");
            } else {
                getLogger().info("[DeathChest] /deathchest command not in plugin.yml. Using /tph dc.");
            }
        }
    }

    private void registerCommand(String name, Object executor) {
        PluginCommand cmd = getCommand(name);
        if (cmd != null) {
            cmd.setExecutor((org.bukkit.command.CommandExecutor) executor);
        } else {
            getLogger().warning("Command '" + name + "' not found in plugin.yml!");
        }
    }

    // ==================== Getters ====================

    public LangManager getLangManager() {
        return langManager;
    }

    public PlayerSettingsHook getPlayerSettingsHook() {
        return playerSettingsHook;
    }

    public DatabaseManager getDatabaseManager() {
        return databaseManager;
    }

    public EconomyManager getEconomyManager() {
        return economyManager;
    }

    public CombatLogHook getCombatLogHook() {
        return combatLogHook;
    }

    public DeathChestHook getDeathChestHook() {
        return deathChestHook;
    }

    public DeathChestManager getDeathChestManager() {
        return deathChestManager;
    }

    public HomeManager getHomeManager() {
        return homeManager;
    }

    public TpaManager getTpaManager() {
        return tpaManager;
    }

    public TeleportManager getTeleportManager() {
        return teleportManager;
    }

    /**
     * Returns true if bypass permissions are enabled in config AND the sender has the given permission.
     * Set bypass.enabled: false in config.yml to disable ALL bypasses even for OPs.
     */
    public boolean hasBypass(org.bukkit.command.CommandSender sender, String permission) {
        if (!getConfig().getBoolean("bypass.enabled", true)) return false;
        return sender.hasPermission(permission);
    }
}
// end of file
