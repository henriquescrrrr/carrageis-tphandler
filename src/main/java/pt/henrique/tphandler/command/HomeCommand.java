package pt.henrique.tphandler.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import pt.henrique.tphandler.TPHandler;
import pt.henrique.tphandler.teleport.TeleportType;

import java.util.Map;

public class HomeCommand implements CommandExecutor {

    private final TPHandler plugin;

    public HomeCommand(TPHandler plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            plugin.getLangManager().send(sender, "player-only");
            return true;
        }

        if (!plugin.getConfig().getBoolean("home.enabled", true)) {
            return true;
        }

        // Combat check
        if (plugin.getConfig().getBoolean("combatlog.deny-if-in-combat", true)
                && !plugin.hasBypass(player, "tphandler.bypass.combat")
                && plugin.getCombatLogHook().isInCombat(player)) {
            int remaining = plugin.getCombatLogHook().getRemainingSeconds(player.getUniqueId());
            if (remaining > 0) {
                plugin.getLangManager().send(player, "combat-blocked",
                        Map.of("seconds", String.valueOf(remaining)));
            } else {
                plugin.getLangManager().send(player, "combat-blocked-no-time");
            }
            return true;
        }

        // Check active warmup or active TPA session
        if (plugin.getTeleportManager().hasActiveWarmup(player.getUniqueId())
                || plugin.getTpaManager().hasActiveSession(player.getUniqueId())) {
            return true;
        }

        // Async: get home
        plugin.getHomeManager().getHome(player.getUniqueId()).thenAccept(location -> {
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (location == null) {
                    plugin.getLangManager().send(player, "no-home-set");
                    return;
                }

                if (location.getWorld() == null) {
                    plugin.getLangManager().send(player, "home-world-not-found");
                    return;
                }

                // Start warmup
                plugin.getTeleportManager().startWarmup(player, location, TeleportType.HOME);
            });
        });

        return true;
    }
}

