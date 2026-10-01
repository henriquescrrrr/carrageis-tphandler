package pt.henrique.tphandler.command;

import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import pt.henrique.tphandler.TPHandler;

import java.util.HashMap;
import java.util.Map;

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

        // Capture the location now: the plan below is resolved off the main thread,
        // and the player can walk away before it comes back.
        Location location = player.getLocation().clone();

        plugin.getHomeManager().planSetHome(player.getUniqueId()).thenAccept(plan ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline()) return;

                    // Charge before writing. Committing first and charging afterwards
                    // handed out a free home whenever the withdrawal failed in between.
                    if (plan.isCharged() && !plugin.hasBypass(player, "tphandler.bypass.cost")) {
                        if (!plugin.getEconomyManager().withdraw(player, plan.cost())) {
                            plugin.getLangManager().send(player, "sethome-not-enough-money",
                                    Map.of("max", String.valueOf(plan.freeSets()),
                                            "cost", plugin.getEconomyManager().format(plan.cost())));
                            return;
                        }
                    }

                    boolean charged = plan.isCharged()
                            && !plugin.hasBypass(player, "tphandler.bypass.cost");

                    plugin.getHomeManager().commitSetHome(player.getUniqueId(), location)
                            .thenRun(() -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                                if (!player.isOnline()) return;
                                if (charged) {
                                    Map<String, String> placeholders = new HashMap<>(plan.counters());
                                    placeholders.put("cost",
                                            plugin.getEconomyManager().format(plan.cost()));
                                    plugin.getLangManager().send(player, "sethome-charged", placeholders);
                                } else if (plan.isCharged()) {
                                    // Cost bypassed
                                    plugin.getLangManager().send(player, "sethome-success");
                                } else {
                                    plugin.getLangManager().send(player, "sethome-free", plan.counters());
                                }
                            }));
                }));

        return true;
    }
}
// end of file
