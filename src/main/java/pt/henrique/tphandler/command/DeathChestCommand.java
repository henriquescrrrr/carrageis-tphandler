package pt.henrique.tphandler.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import pt.henrique.tphandler.TPHandler;

import java.util.List;

/**
 * Handles /deathchest tp and /tph dc commands.
 * Both route to the same DeathChestManager.executeDeathChestTp().
 */
public class DeathChestCommand implements CommandExecutor, TabCompleter {

    private final TPHandler plugin;

    public DeathChestCommand(TPHandler plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            plugin.getLangManager().send(sender, "player-only");
            return true;
        }

        if (!sender.hasPermission("tphandler.deathchest")) {
            plugin.getLangManager().send(sender, "no-permission");
            return true;
        }

        // /deathchest tp  OR  /tph dc
        // For /deathchest, we expect "tp" as the first arg
        // For /tph dc, the TPHandlerCommand delegates directly here with no additional args needed
        String cmdName = command.getName().toLowerCase();

        if (cmdName.equals("deathchest")) {
            if (args.length < 1 || !args[0].equalsIgnoreCase("tp")) {
                sender.sendMessage("§cUsage: /deathchest tp");
                return true;
            }
        }
        // For /tph dc, we get called directly — no arg check needed

        plugin.getDeathChestManager().executeDeathChestTp(player);
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                                 @NotNull String label, @NotNull String[] args) {
        String cmdName = command.getName().toLowerCase();
        if (cmdName.equals("deathchest") && args.length == 1) {
            return List.of("tp");
        }
        return List.of();
    }
}

