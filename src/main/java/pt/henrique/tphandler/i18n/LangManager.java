package pt.henrique.tphandler.i18n;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import pt.henrique.tphandler.TPHandler;
import pt.henrique.tphandler.hook.PlayerSettingsHook;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Per-player language manager. Loads all lang files from the lang/ folder and resolves
 * the correct locale per player via PlayerSettingsHook, falling back to the global config locale.
 */
public class LangManager {

    private final TPHandler plugin;
    private final PlayerSettingsHook settingsHook;

    /** Locale code -> loaded FileConfiguration (e.g. "en_US" -> ...) */
    private final Map<String, FileConfiguration> languages = new HashMap<>();
    private String defaultLocale;
    private String defaultPrefix;

    public LangManager(TPHandler plugin, PlayerSettingsHook settingsHook) {
        this.plugin = plugin;
        this.settingsHook = settingsHook;
        load();
    }

    /**
     * (Re)load all language files. Called on startup and /tphandler reload.
     */
    public void load() {
        languages.clear();
        defaultLocale = plugin.getConfig().getString("locale", "pt_PT");

        // Save bundled lang files if they don't already exist
        saveLangFileIfAbsent("lang/en_US.yml");
        saveLangFileIfAbsent("lang/pt_PT.yml");
        saveLangFileIfAbsent("lang/fr_FR.yml");

        // Load ALL .yml files from the lang/ directory
        File langDir = new File(plugin.getDataFolder(), "lang");
        if (langDir.isDirectory()) {
            File[] files = langDir.listFiles((dir, name) -> name.endsWith(".yml"));
            if (files != null) {
                for (File file : files) {
                    String locale = file.getName().replace(".yml", "");
                    FileConfiguration config = YamlConfiguration.loadConfiguration(file);

                    // Load jar defaults as fallback for this locale
                    InputStream jarStream = plugin.getResource("lang/" + file.getName());
                    if (jarStream != null) {
                        config.setDefaults(YamlConfiguration.loadConfiguration(
                                new InputStreamReader(jarStream, StandardCharsets.UTF_8)));
                    }

                    languages.put(locale, config);
                }
            }
        }

        // If the configured default locale wasn't loaded, fall back to pt_PT from jar
        if (!languages.containsKey(defaultLocale)) {
            plugin.getLogger().warning("Language file " + defaultLocale + ".yml not found, falling back to pt_PT.");
            InputStream fallback = plugin.getResource("lang/pt_PT.yml");
            if (fallback != null) {
                FileConfiguration cfg = YamlConfiguration.loadConfiguration(
                        new InputStreamReader(fallback, StandardCharsets.UTF_8));
                languages.put("pt_PT", cfg);
                defaultLocale = "pt_PT";
            }
        }

        // Cache the default prefix
        defaultPrefix = getMessages(defaultLocale).getString("prefix", "&8[&bTPHandler&8] &r");

        plugin.getLogger().info("[Lang] Loaded " + languages.size() + " language(s): " + languages.keySet());
    }

    // ==================== Locale Resolution ====================

    /**
     * Resolve the locale for a specific player.
     * Checks PlayerSettingsHook first, falls back to the global config locale.
     */
    public String getPlayerLocale(Player player) {
        if (settingsHook != null && settingsHook.isAvailable()) {
            String lang = settingsHook.getLanguage(player);
            if (lang != null && languages.containsKey(lang)) {
                return lang;
            }
        }
        return defaultLocale;
    }

    // ==================== Player-Aware Methods ====================

    /** Get a raw message string for the player's locale with placeholders replaced. */
    public String getRaw(Player player, String key, Map<String, String> replacements) {
        return getRawForLocale(getPlayerLocale(player), key, replacements);
    }

    public String getRaw(Player player, String key) {
        return getRaw(player, key, null);
    }

    /** Get a prefixed Component for the player's locale. */
    public Component get(Player player, String key, Map<String, String> replacements) {
        String locale = getPlayerLocale(player);
        String raw = getPrefix(locale) + getRawForLocale(locale, key, replacements);
        return LegacyComponentSerializer.legacyAmpersand().deserialize(raw);
    }

    public Component get(Player player, String key) {
        return get(player, key, null);
    }

    /** Get a Component without prefix for the player's locale (for actionbar, bossbar, etc.) */
    public Component getNoPrefix(Player player, String key, Map<String, String> replacements) {
        String locale = getPlayerLocale(player);
        String raw = getRawForLocale(locale, key, replacements);
        return LegacyComponentSerializer.legacyAmpersand().deserialize(raw);
    }

    public Component getNoPrefix(Player player, String key) {
        return getNoPrefix(player, key, null);
    }

    /** Send a prefixed message to a Player using their locale. */
    public void send(Player player, String key, Map<String, String> replacements) {
        player.sendMessage(get(player, key, replacements));
    }

    public void send(Player player, String key) {
        send(player, key, null);
    }

    // ==================== CommandSender Methods (auto-detect Player) ====================

    /**
     * Send a prefixed message to a CommandSender.
     * If the sender is a Player, their per-player locale is used.
     * Otherwise, the global default locale is used.
     */
    public void send(CommandSender sender, String key, Map<String, String> replacements) {
        if (sender instanceof Player player) {
            send(player, key, replacements);
        } else {
            sender.sendMessage(get(key, replacements));
        }
    }

    public void send(CommandSender sender, String key) {
        send(sender, key, null);
    }

    // ==================== Default-Locale Methods (non-player contexts) ====================

    public String getRaw(String key, Map<String, String> replacements) {
        return getRawForLocale(defaultLocale, key, replacements);
    }

    public String getRaw(String key) {
        return getRaw(key, null);
    }

    public Component get(String key, Map<String, String> replacements) {
        String raw = getPrefix(defaultLocale) + getRawForLocale(defaultLocale, key, replacements);
        return LegacyComponentSerializer.legacyAmpersand().deserialize(raw);
    }

    public Component get(String key) {
        return get(key, null);
    }

    public Component getNoPrefix(String key, Map<String, String> replacements) {
        String raw = getRawForLocale(defaultLocale, key, replacements);
        return LegacyComponentSerializer.legacyAmpersand().deserialize(raw);
    }

    public Component getNoPrefix(String key) {
        return getNoPrefix(key, null);
    }

    // ==================== Internal ====================

    /** Get the FileConfiguration for a locale, with fallback to the default locale. */
    private FileConfiguration getMessages(String locale) {
        FileConfiguration config = languages.get(locale);
        if (config != null) return config;
        config = languages.get(defaultLocale);
        return config != null ? config : new YamlConfiguration();
    }

    /** Get the prefix string for a locale. */
    private String getPrefix(String locale) {
        return getMessages(locale).getString("prefix", defaultPrefix);
    }

    /**
     * Resolve a raw message string for a specific locale with placeholder replacement.
     * Falls back to the default locale if the key is missing in the requested locale.
     */
    private String getRawForLocale(String locale, String key, Map<String, String> replacements) {
        String msg = getMessages(locale).getString(key);
        if (msg == null) {
            // Fallback to default locale
            msg = getMessages(defaultLocale).getString(key, "&cMissing message: " + key);
        }
        if (replacements != null) {
            for (Map.Entry<String, String> entry : replacements.entrySet()) {
                msg = msg.replace("{" + entry.getKey() + "}", entry.getValue());
            }
        }
        return msg;
    }

    /**
     * Save a lang file from the jar only if it doesn't already exist in the data folder.
     */
    private void saveLangFileIfAbsent(String resourcePath) {
        File target = new File(plugin.getDataFolder(), resourcePath);
        if (!target.exists()) {
            plugin.saveResource(resourcePath, false);
        }
    }
}

