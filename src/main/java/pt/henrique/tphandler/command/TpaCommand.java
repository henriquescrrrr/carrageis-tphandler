package pt.henrique.tphandler.command;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import pt.henrique.tphandler.TPHandler;
import pt.henrique.tphandler.tpa.CancelReason;
import pt.henrique.tphandler.tpa.TpaSession;
import pt.henrique.tphandler.tpa.TpaState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class TpaCommand implements CommandExecutor, TabCompleter {

    private final TPHandler plugin;

    public TpaCommand(TPHandler plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            plugin.getLangManager().send(sender, "player-only");
            return true;
        }

        if (!plugin.getConfig().getBoolean("tpa.enabled", true)) {
            return true;
        }

        // Handle /tpcancel command (registered to this handler as well)
        String cmdName = command.getName().toLowerCase();
        if (cmdName.equals("tpcancel")) {
            return handleCancel(player);
        }

        // Handle /tpa cancel
        if (args.length >= 1 && args[0].equalsIgnoreCase("cancel")) {
            return handleCancel(player);
        }

        if (args.length < 1) {
            sender.sendMessage("§cUsage: /tpa <player|cancel>");
            return true;
        }

        // Exact match only: Bukkit.getPlayer() does prefix matching, so "/tpa Not"
        // could resolve to "Notch" and send the request to the wrong player.
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null || !target.isOnline()) {
            plugin.getLangManager().send(player, "player-not-found",
                    Map.of("player", args[0]));
            return true;
        }

        if (target.equals(player)) {
            plugin.getLangManager().send(player, "self-target");
            return true;
        }

        // Pending requests are keyed by target UUID: a new request would silently
        // overwrite an existing one for the same target. With charge-on-request that
        // orphans the first sender's charge (their /tpa cancel would then refund
        // against the wrong request and rob the second sender). Reject instead.
        // getRequestForTarget() self-clears an expired request, so this only blocks
        // a genuinely live one.
        if (plugin.getTpaManager().getRequestForTarget(target.getUniqueId()) != null) {
            plugin.getLangManager().send(player, "tpa-target-busy",
                    Map.of("player", target.getName()));
            return true;
        }

        // Combat check for sender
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

        // Check for existing outgoing request or active session (TPA), and also an
        // active HOME/DEATHCHEST warmup — otherwise a player already mid-teleport
        // could stack a second concurrent flow.
        if (plugin.getTpaManager().hasOutgoingRequest(player.getUniqueId())
                || plugin.getTpaManager().hasActiveSession(player.getUniqueId())
                || plugin.getTeleportManager().hasActiveWarmup(player.getUniqueId())) {
            plugin.getLangManager().send(player, "tpa-already-pending");
            return true;
        }

        // Cooldown check
        if (!plugin.hasBypass(player, "tphandler.bypass.cooldown")
                && plugin.getTpaManager().isOnCooldown(player.getUniqueId())) {
            int remaining = plugin.getTpaManager().getRemainingCooldown(player.getUniqueId());
            plugin.getLangManager().send(player, "tpa-cooldown",
                    Map.of("seconds", String.valueOf(remaining)));
            return true;
        }

        double cost = plugin.getConfig().getDouble("tpa.cost", 400.0);
        boolean chargeOnRequest = plugin.getConfig().getBoolean("tpa.charge-on-request", false);

        // Economy check
        if (cost > 0 && !plugin.hasBypass(player, "tphandler.bypass.cost")) {
            if (!plugin.getEconomyManager().has(player, cost)) {
                plugin.getLangManager().send(player, "tpa-cannot-afford",
                        Map.of("cost", plugin.getEconomyManager().format(cost)));
                return true;
            }

            if (chargeOnRequest) {
                boolean withdrawn = plugin.getEconomyManager().withdraw(player, cost);
                if (!withdrawn) {
                    plugin.getLangManager().send(player, "tpa-cannot-afford",
                            Map.of("cost", plugin.getEconomyManager().format(cost)));
                    return true;
                }
            }
        }

        // Create request
        plugin.getTpaManager().createRequest(player.getUniqueId(), target.getUniqueId());

        // Mark as charged if applicable
        if (chargeOnRequest && cost > 0 && !plugin.hasBypass(player, "tphandler.bypass.cost")) {
            var request = plugin.getTpaManager().getRequestForTarget(target.getUniqueId());
            if (request != null) {
                request.setChargedOnRequest(true);
            }
        }

        int timeout = plugin.getConfig().getInt("tpa.request-timeout-seconds", 60);

        // Notify sender (new message with "don't move" reminder)
        plugin.getLangManager().send(player, "tpa-request-sent",
                Map.of("player", target.getName()));

        // Notify target
        plugin.getLangManager().send(target, "tpa-received",
                Map.of("player", player.getName(), "timeout", String.valueOf(timeout)));

        return true;
    }

    /**
     * Handle /tpa cancel and /tpcancel — cancel active session or pending request.
     */
    private boolean handleCancel(Player player) {
        // Check for active session first (ACCEPT_COUNTDOWN or WARMUP)
        TpaSession session = plugin.getTpaManager().getSessionByRequester(player.getUniqueId());
        if (session == null) {
            session = plugin.getTpaManager().getSessionByTarget(player.getUniqueId());
        }

        if (session != null) {
            TpaState state = session.getState();
            if (state == TpaState.ACCEPT_COUNTDOWN || state == TpaState.WARMUP) {
                boolean isRequester = player.getUniqueId().equals(session.getRequester());
                plugin.getTpaManager().cancelSession(session,
                        isRequester ? CancelReason.REQUESTER_CANCELLED : CancelReason.TARGET_DENIED);
            } else {
                plugin.getLangManager().send(player, "tpa-cannot-cancel-now");
            }
            return true;
        }

        // Check for pending outgoing request
        if (plugin.getTpaManager().hasOutgoingRequest(player.getUniqueId())) {
            plugin.getTpaManager().cancelOutgoingRequest(player.getUniqueId());
            plugin.getLangManager().send(player, "tpa-cancelled-by-you");
            return true;
        }

        plugin.getLangManager().send(player, "tpa-no-active-request");
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                                 @NotNull String label, @NotNull String[] args) {
        // /tpcancel has no arguments
        if (command.getName().equalsIgnoreCase("tpcancel")) return List.of();

        if (args.length == 1) {
            List<String> completions = new ArrayList<>();
            String prefix = args[0].toLowerCase();

            // Add "cancel" as an option
            if ("cancel".startsWith(prefix)) {
                completions.add("cancel");
            }

            // Add online player names
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase().startsWith(prefix) && !p.equals(sender)) {
                    completions.add(p.getName());
                }
            }
            return completions;
        }
        return List.of();
    }
}

