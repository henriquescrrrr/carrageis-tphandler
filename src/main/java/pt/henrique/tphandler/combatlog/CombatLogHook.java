package pt.henrique.tphandler.combatlog;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import pt.henrique.tphandler.TPHandler;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Hooks into the CombatLog plugin via ServicesManager reflection.
 * Uses pt.henrique.combatlog.api.CombatLogApi loaded from ServicesManager.
 */
public class CombatLogHook {

    private final TPHandler plugin;
    private Object combatLogApi;
    private Method isInCombatMethod;
    private Method getRemainingSecondsMethod;
    private boolean available;

    public CombatLogHook(TPHandler plugin) {
        this.plugin = plugin;
        hook();
    }

    private void hook() {
        try {
            Class<?> apiClass = Class.forName("pt.henrique.combatlog.api.CombatLogApi");
            combatLogApi = Bukkit.getServicesManager().load(apiClass);
            if (combatLogApi != null) {
                isInCombatMethod = apiClass.getMethod("isInCombat", Player.class);
                getRemainingSecondsMethod = apiClass.getMethod("getRemainingSeconds", UUID.class);
                available = true;
                plugin.getLogger().info("Hooked into CombatLog API.");
            } else {
                plugin.getLogger().info("CombatLog API not found in ServicesManager. Combat checks disabled.");
                available = false;
            }
        } catch (ClassNotFoundException e) {
            plugin.getLogger().info("CombatLog plugin not present. Combat checks disabled.");
            available = false;
        } catch (Exception e) {
            plugin.getLogger().warning("Failed to hook into CombatLog API: " + e.getMessage());
            available = false;
        }
    }

    public boolean isAvailable() {
        return available;
    }

    public boolean isInCombat(Player player) {
        if (!available || combatLogApi == null) return false;
        try {
            return (boolean) isInCombatMethod.invoke(combatLogApi, player);
        } catch (Exception e) {
            return false;
        }
    }

    public int getRemainingSeconds(UUID uuid) {
        if (!available || combatLogApi == null) return 0;
        try {
            Object result = getRemainingSecondsMethod.invoke(combatLogApi, uuid);
            if (result instanceof Number num) {
                return num.intValue();
            }
            return 0;
        } catch (Exception e) {
            return 0;
        }
    }
}

