package pt.henrique.tphandler.deathchest;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import pt.henrique.tphandler.TPHandler;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.UUID;

public class DeathChestHook {

    private final TPHandler plugin;
    private Object deathChestApi;
    private Method getDeathChestLocationMethod;
    private boolean available;

    public DeathChestHook(TPHandler plugin) {
        this.plugin = plugin;
        this.available = false;
        hook();
    }

    private void hook() {
        try {
            org.bukkit.plugin.Plugin dcPlugin = Bukkit.getPluginManager().getPlugin("DeathChest");
            if (dcPlugin == null) { plugin.getLogger().info("[DeathChest] Plugin not found."); return; }
            Method getApiMethod = dcPlugin.getClass().getMethod("getApi");
            deathChestApi = getApiMethod.invoke(dcPlugin);
            if (deathChestApi == null) { plugin.getLogger().warning("[DeathChest] getApi() null."); return; }
            getDeathChestLocationMethod = deathChestApi.getClass().getMethod("getDeathChestLocation", UUID.class);
            available = true;
            plugin.getLogger().info("[DeathChest] Hooked successfully.");
        } catch (NoSuchMethodException e) {
            plugin.getLogger().info("[DeathChest] Not compatible.");
        } catch (Exception e) {
            plugin.getLogger().warning("[DeathChest] Hook failed: " + e.getMessage());
        }
    }

    public boolean isAvailable() { return available; }

    @SuppressWarnings("unchecked")  public Location getDeathChestLocation(UUID playerUuid) {
        if (!available || deathChestApi == null) return null;
        try {
            Object result = getDeathChestLocationMethod.invoke(deathChestApi, playerUuid);
            if (result instanceof Optional<?> opt) { return (Location) opt.orElse(null); }
            return null;
        } catch (Exception e) { plugin.getLogger().warning("[DeathChest] Location failed: " + e.getMessage()); return null; }
    }
}
