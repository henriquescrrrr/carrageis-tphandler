package pt.henrique.tphandler.command;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import pt.henrique.tphandler.TPHandler;
import pt.henrique.tphandler.tpa.CancelReason;
import pt.henrique.tphandler.tpa.TpaRequest;
import pt.henrique.tphandler.tpa.TpaSession;
import pt.henrique.tphandler.tpa.TpaState;

import java.util.Map;

public class TpdenyCommand implements CommandExecutor {

    private final TPHandler plugin;

    public TpdenyCommand(TPHandler plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            plugin.getLangManager().send(sender, "player-only");
            return true;
        }

        // Check for active session first (ACCEPT_COUNTDOWN or WARMUP)
        TpaSession session = plugin.getTpaManager().getSessionByTarget(player.getUniqueId());
        if (session != null) {
            TpaState state = session.getState();
            if (state == TpaState.ACCEPT_COUNTDOWN || state == TpaState.WARMUP) {
                plugin.getTpaManager().cancelSession(session, CancelReason.TARGET_DENIED);
                return true;
            }
        }

        // Check for pending request
        TpaRequest request = plugin.getTpaManager().getRequestForTarget(player.getUniqueId());
        if (request == null) {
            plugin.getLangManager().send(player, "tpa-no-pending");
            return true;
        }

        Player requester = Bukkit.getPlayer(request.getSenderUuid());
        String requesterName = requester != null ? requester.getName() : "Unknown";

        // Refund if charged on request
        if (request.isChargedOnRequest()) {
            double cost = plugin.getConfig().getDouble("tpa.cost", 400.0);
            boolean refundOnDeny = plugin.getConfig().getBoolean("tpa.refund-on-deny", true);
            if (refundOnDeny && requester != null && requester.isOnline()) {
                plugin.getEconomyManager().deposit(requester, cost);
                plugin.getLangManager().send(requester, "tpa-refunded",
                        Map.of("amount", plugin.getEconomyManager().format(cost)));
            }
        }

        // Remove request
        plugin.getTpaManager().removeRequest(player.getUniqueId());

        // Notify both
        plugin.getLangManager().send(player, "tpa-denied",
                Map.of("player", requesterName));

        if (requester != null && requester.isOnline()) {
            plugin.getLangManager().send(requester, "tpa-denied-sender",
                    Map.of("player", player.getName()));
        }

        return true;
    }
}
// end of file
