package pt.henrique.tphandler.command;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import pt.henrique.tphandler.TPHandler;
import pt.henrique.tphandler.tpa.TpaRequest;

import java.util.Map;

public class TpacceptCommand implements CommandExecutor {

    private final TPHandler plugin;

    public TpacceptCommand(TPHandler plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            plugin.getLangManager().send(sender, "player-only");
            return true;
        }

        TpaRequest request = plugin.getTpaManager().getRequestForTarget(player.getUniqueId());
        if (request == null) {
            plugin.getLangManager().send(player, "tpa-no-pending");
            return true;
        }

        Player requester = Bukkit.getPlayer(request.getSenderUuid());
        if (requester == null || !requester.isOnline()) {
            plugin.getLangManager().send(player, "player-not-found",
                    Map.of("player", "Unknown"));
            plugin.getTpaManager().removeRequest(player.getUniqueId());
            return true;
        }

        // Combat check for accepter (target)
        if (plugin.getConfig().getBoolean("combatlog.deny-tpaccept-if-target-in-combat", true)
                && !plugin.hasBypass(player, "tphandler.bypass.combat")
                && plugin.getCombatLogHook().isInCombat(player)) {
            int remaining = plugin.getCombatLogHook().getRemainingSeconds(player.getUniqueId());
            if (remaining > 0) {
                plugin.getLangManager().send(player, "combat-target-blocked",
                        Map.of("seconds", String.valueOf(remaining)));
            } else {
                plugin.getLangManager().send(player, "combat-blocked-no-time");
            }
            return true;
        }

        // Combat check for requester
        if (plugin.getConfig().getBoolean("combatlog.deny-if-in-combat", true)
                && !plugin.hasBypass(requester, "tphandler.bypass.combat")
                && plugin.getCombatLogHook().isInCombat(requester)) {
            plugin.getLangManager().send(player, "tpa-target-cannot-accept");
            return true;
        }

        double cost = plugin.getConfig().getDouble("tpa.cost", 400.0);
        boolean chargeOnRequest = plugin.getConfig().getBoolean("tpa.charge-on-request", false);
        double chargedAmount = 0;

        // Charge if not already charged on request
        if (!chargeOnRequest && cost > 0 && !plugin.hasBypass(requester, "tphandler.bypass.cost")) {
            if (!plugin.getEconomyManager().has(requester, cost)) {
                plugin.getLangManager().send(player, "tpa-target-cannot-accept");
                plugin.getLangManager().send(requester, "tpa-cannot-afford",
                        Map.of("cost", plugin.getEconomyManager().format(cost)));
                plugin.getTpaManager().removeRequest(player.getUniqueId());
                return true;
            }

            boolean withdrawn = plugin.getEconomyManager().withdraw(requester, cost);
            if (!withdrawn) {
                plugin.getLangManager().send(player, "tpa-target-cannot-accept");
                plugin.getLangManager().send(requester, "tpa-cannot-afford",
                        Map.of("cost", plugin.getEconomyManager().format(cost)));
                plugin.getTpaManager().removeRequest(player.getUniqueId());
                return true;
            }

            chargedAmount = cost;
            plugin.getLangManager().send(requester, "tpa-cost-charged",
                    Map.of("cost", plugin.getEconomyManager().format(cost)));
        }

        // If charged on request, carry the charge amount over to the session
        if (chargeOnRequest && request.isChargedOnRequest() && cost > 0) {
            chargedAmount = cost;
        }

        // Remove pending request
        plugin.getTpaManager().removeRequest(player.getUniqueId());

        // Notify target (accepter) — confirmation message
        plugin.getLangManager().send(player, "tpa-accepted",
                Map.of("player", requester.getName()));

        // Start the new 3s countdown → 5s warmup → teleport flow
        plugin.getTpaManager().startAcceptedFlow(requester.getUniqueId(),
                player.getUniqueId(), chargedAmount);

        return true;
    }
}
