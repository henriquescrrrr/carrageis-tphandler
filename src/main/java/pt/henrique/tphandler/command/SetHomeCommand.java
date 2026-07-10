package pt.henrique.tphandler.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import pt.henrique.tphandler.TPHandler;

public class SetHomeCommand implements CommandExecutor {

    private final TPHandler plugin;

    public SetHomeCommand(TPHandler plugin) {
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

        // Async set home
        plugin.getHomeManager().setHome(player).thenAccept(result -> {
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (result.success() && result.chargeAmount() > 0) {
                    // Perform withdrawal on main thread
                    boolean withdrawn = plugin.getEconomyManager().withdraw(player, result.chargeAmount());
                    if (!withdrawn) {
                        plugin.getLangManager().send(player, "not-enough-money",
                                java.util.Map.of("cost",
                                        plugin.getEconomyManager().format(result.chargeAmount())));
                        return;
                    }
                }
                plugin.getLangManager().send(player, result.messageKey(), result.replacements());
            });
        });

        return true;
    }
}
// end of file
