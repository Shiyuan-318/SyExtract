package com.shiyuan.syextract;

import com.shiyuan.syextract.command.SyExtractCommand;
import com.shiyuan.syextract.command.SyOpCommand;
import com.shiyuan.syextract.gui.AdminGUIManager;
import com.shiyuan.syextract.gui.GUIManager;
import com.shiyuan.syextract.manager.BanManager;
import com.shiyuan.syextract.manager.EconomyManager;
import com.shiyuan.syextract.manager.LanguageManager;
import com.shiyuan.syextract.manager.PlayerSettingsManager;
import com.shiyuan.syextract.manager.RedEnvelopeManager;
import net.milkbowl.vault.economy.Economy;
import org.bstats.bukkit.Metrics;
import org.bstats.charts.SimplePie;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

public class SyExtractPlugin extends JavaPlugin {

    private static SyExtractPlugin instance;
    private EconomyManager economyManager;
    private RedEnvelopeManager redEnvelopeManager;
    private BanManager banManager;
    private GUIManager guiManager;
    private AdminGUIManager adminGuiManager;
    private LanguageManager languageManager;
    private PlayerSettingsManager playerSettingsManager;
    private BukkitTask cleanupTask;

    @Override
    public void onEnable() {
        instance = this;

        saveDefaultConfig();
        reloadConfig();

        this.languageManager = new LanguageManager(this);

        if (!setupEconomy()) {
            getLogger().severe(languageManager.getRawMessage("error.no-vault", "Vault plugin not found!"));
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        this.economyManager = new EconomyManager();
        // 先初始化玩家设置管理器（RedEnvelopeManager 依赖它）
        this.playerSettingsManager = new PlayerSettingsManager(this);
        this.redEnvelopeManager = new RedEnvelopeManager(this);
        this.banManager = new BanManager(this);
        this.guiManager = new GUIManager(this);
        this.adminGuiManager = new AdminGUIManager(this);

        getCommand("syextract").setExecutor(new SyExtractCommand(this));
        getCommand("syextract").setTabCompleter(new SyExtractCommand(this));
        getCommand("syeop").setExecutor(new SyOpCommand(this));

        getServer().getPluginManager().registerEvents(guiManager, this);
        getServer().getPluginManager().registerEvents(adminGuiManager, this);
        getServer().getPluginManager().registerEvents(redEnvelopeManager, this);

        redEnvelopeManager.loadEnvelopes();
        banManager.loadBans();

        cleanupTask = getServer().getScheduler().runTaskTimer(this, () -> {
            redEnvelopeManager.cleanupExpiredEnvelopes();
        }, 6000L, 6000L);

        // ===== bStats 使用统计 =====
        // 插件ID: 33711（在 https://bstats.org 上注册 SyExtract 后获取的ID）
        // bStats 只收集匿名的使用统计（插件版本、服务器软件、在线人数等），不涉及玩家隐私
        int pluginId = 33711;
        Metrics metrics = new Metrics(this, pluginId);

        // 上报当前语言配置（中文/英文），方便作者了解玩家群体
        metrics.addCustomChart(
            new SimplePie("language", () -> languageManager.getCurrentLanguage())
        );

        getLogger().info("SyExtract Plugin Enabled!");
        getLogger().info("Author: Shiyuan");
        getLogger().info("Language: " + languageManager.getCurrentLanguage());
    }

    @Override
    public void onDisable() {
        if (cleanupTask != null) {
            cleanupTask.cancel();
        }
        if (redEnvelopeManager != null) {
            redEnvelopeManager.saveEnvelopes();
        }
        if (banManager != null) {
            banManager.saveBans();
        }
        if (playerSettingsManager != null) {
            playerSettingsManager.saveSettings();
        }
        getLogger().info("SyExtract Plugin Disabled!");
    }

    private boolean setupEconomy() {
        if (getServer().getPluginManager().getPlugin("Vault") == null) {
            return false;
        }
        RegisteredServiceProvider<Economy> rsp = getServer().getServicesManager().getRegistration(Economy.class);
        if (rsp == null) {
            return false;
        }
        return true;
    }

    public static SyExtractPlugin getInstance() {
        return instance;
    }

    public EconomyManager getEconomyManager() {
        return economyManager;
    }

    public RedEnvelopeManager getRedEnvelopeManager() {
        return redEnvelopeManager;
    }

    public BanManager getBanManager() {
        return banManager;
    }

    public GUIManager getGuiManager() {
        return guiManager;
    }

    public AdminGUIManager getAdminGuiManager() {
        return adminGuiManager;
    }

    public LanguageManager getLanguageManager() {
        return languageManager;
    }

    public PlayerSettingsManager getPlayerSettingsManager() {
        return playerSettingsManager;
    }

    public void reloadPlugin() {
        reloadConfig();
        languageManager.reloadLanguage();
        redEnvelopeManager.loadEnvelopes();
        banManager.loadBans();
        playerSettingsManager.loadSettings();
    }
}
