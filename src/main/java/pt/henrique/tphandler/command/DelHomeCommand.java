package pt.henrique.tphandler.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import pt.henrique.tphandler.TPHandler;

public class DelHomeCommand implements CommandExecutor {

    private final TPHandler plugin;

    public DelHomeCommand(TPHandler plugin) {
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

        plugin.getHomeManager().hasHome(player.getUniqueId()).thenAccept(hasHome -> {
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (!hasHome) {
                    plugin.getLangManager().send(player, "delhome-no-home");
                    return;
                }

                plugin.getHomeManager().deleteHome(player.getUniqueId()).thenRun(() -> {
                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        plugin.getLangManager().send(player, "delhome-success");
                    });
                });
            });
        });

        return true;
    }
}
// end of file
