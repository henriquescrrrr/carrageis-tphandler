package pt.henrique.tphandler.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import pt.henrique.tphandler.TPHandler;

import java.util.ArrayList;
import java.util.List;

public class TPHandlerCommand implements CommandExecutor, TabCompleter {

    private final TPHandler plugin;

    public TPHandlerCommand(TPHandler plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {

        if (args.length >= 1 && args[0].equalsIgnoreCase("dc")) {
            // Delegate to death chest teleport
            if (!(sender instanceof Player player)) {
                plugin.getLangManager().send(sender, "player-only");
                return true;
            }
            if (!sender.hasPermission("tphandler.deathchest")) {
                plugin.getLangManager().send(sender, "no-permission");
                return true;
            }
            if (plugin.getDeathChestManager() != null) {
                plugin.getDeathChestManager().executeDeathChestTp(player);
            } else {
                plugin.getLangManager().send(sender, "deathchest-disabled");
            }
            return true;
        }

        if (!sender.hasPermission("tphandler.admin")) {
            plugin.getLangManager().send(sender, "no-permission");
            return true;
        }

        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            plugin.reloadConfig();
            plugin.getLangManager().load();
            plugin.getLangManager().send(sender, "reload-success");
            plugin.getLogger().info("Configuration reloaded by " + sender.getName());
            return true;
        }

        plugin.getLangManager().send(sender, "reload-usage");
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                                 @NotNull String label, @NotNull String[] args) {
        if (args.length == 1) {
            List<String> completions = new ArrayList<>();
            String prefix = args[0].toLowerCase();
            if (sender.hasPermission("tphandler.admin") && "reload".startsWith(prefix)) {
                completions.add("reload");
            }
            if (sender.hasPermission("tphandler.deathchest") && "dc".startsWith(prefix)) {
                completions.add("dc");
            }
            return completions;
        }
        return List.of();
    }
}
