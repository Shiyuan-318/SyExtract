package com.shiyuan.syextract.manager;

import com.shiyuan.syextract.SyExtractPlugin;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 管理玩家个人设置
 * - 是否显示红包领取进度条（BossBar）
 * - 是否在登录时提示尚未领取的红包
 */
public class PlayerSettingsManager {

    private final SyExtractPlugin plugin;
    private final File settingsFile;
    private final Map<UUID, PlayerSettings> settingsMap;

    public PlayerSettingsManager(SyExtractPlugin plugin) {
        this.plugin = plugin;
        this.settingsFile = new File(plugin.getDataFolder(), "players.yml");
        this.settingsMap = new HashMap<>();
        loadSettings();
    }

    public static class PlayerSettings {
        private boolean showBossBar = true;
        private boolean loginReminder = true;

        public boolean isShowBossBar() { return showBossBar; }
        public void setShowBossBar(boolean showBossBar) { this.showBossBar = showBossBar; }
        public boolean isLoginReminder() { return loginReminder; }
        public void setLoginReminder(boolean loginReminder) { this.loginReminder = loginReminder; }
    }

    public PlayerSettings getSettings(UUID playerId) {
        return settingsMap.computeIfAbsent(playerId, k -> new PlayerSettings());
    }

    public boolean isShowBossBar(UUID playerId) {
        return getSettings(playerId).isShowBossBar();
    }

    public boolean isLoginReminder(UUID playerId) {
        return getSettings(playerId).isLoginReminder();
    }

    public void setShowBossBar(UUID playerId, boolean value) {
        getSettings(playerId).setShowBossBar(value);
        saveSettings();
    }

    public void setLoginReminder(UUID playerId, boolean value) {
        getSettings(playerId).setLoginReminder(value);
        saveSettings();
    }

    public void loadSettings() {
        settingsMap.clear();
        if (!settingsFile.exists()) {
            return;
        }

        FileConfiguration config = YamlConfiguration.loadConfiguration(settingsFile);
        ConfigurationSection section = config.getConfigurationSection("players");
        if (section == null) {
            return;
        }

        for (String key : section.getKeys(false)) {
            try {
                UUID playerId = UUID.fromString(key);
                PlayerSettings settings = new PlayerSettings();
                settings.setShowBossBar(section.getBoolean(key + ".show-bossbar", true));
                settings.setLoginReminder(section.getBoolean(key + ".login-reminder", true));
                settingsMap.put(playerId, settings);
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("无效的玩家UUID: " + key);
            }
        }
        plugin.getLogger().info("已加载 " + settingsMap.size() + " 个玩家设置");
    }

    public void saveSettings() {
        try {
            if (!settingsFile.getParentFile().exists()) {
                settingsFile.getParentFile().mkdirs();
            }

            FileConfiguration config = new YamlConfiguration();
            ConfigurationSection section = config.createSection("players");

            for (Map.Entry<UUID, PlayerSettings> entry : settingsMap.entrySet()) {
                String key = entry.getKey().toString();
                section.set(key + ".show-bossbar", entry.getValue().isShowBossBar());
                section.set(key + ".login-reminder", entry.getValue().isLoginReminder());
            }

            config.save(settingsFile);
        } catch (IOException e) {
            plugin.getLogger().severe("保存玩家设置失败: " + e.getMessage());
        }
    }
}
