package com.shiyuan.syextract.manager;

import com.shiyuan.syextract.SyExtractPlugin;
import com.shiyuan.syextract.model.RedEnvelope;
import com.shiyuan.syextract.util.MessageUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.io.File;
import java.io.IOException;
import java.util.*;

public class RedEnvelopeManager implements Listener {

    private final SyExtractPlugin plugin;
    private final Map<UUID, RedEnvelope> envelopes;
    private final Map<String, RedEnvelope> shortIdMap;
    private final Map<UUID, BossBar> bossBars;
    private final File dataFile;

    public RedEnvelopeManager(SyExtractPlugin plugin) {
        this.plugin = plugin;
        this.envelopes = new HashMap<>();
        this.shortIdMap = new HashMap<>();
        this.bossBars = new HashMap<>();
        this.dataFile = new File(plugin.getDataFolder(), "envelopes.yml");
    }

    public RedEnvelope createEnvelope(UUID sender, String senderName, String name, double amount, int count) {
        long expireHours = plugin.getConfig().getLong("red-envelope.default-expire-hours", 24);
        RedEnvelope envelope = new RedEnvelope(sender, senderName, name, amount, count, expireHours);
        envelopes.put(envelope.getId(), envelope);
        shortIdMap.put(envelope.getShortId(), envelope);
        saveEnvelopes();

        // 创建BossBar进度条
        createBossBar(envelope);

        // 广播红包信息
        broadcastNewEnvelope(envelope);

        // 安排1分钟后未领取提醒
        scheduleReminder(envelope);

        return envelope;
    }

    public RedEnvelope getEnvelope(UUID id) {
        RedEnvelope envelope = envelopes.get(id);
        if (envelope != null && (envelope.isExpired() || envelope.isFullyClaimed())) {
            if (envelope.isExpired() && !envelope.isRefunded() && !envelope.isFullyClaimed()) {
                refundEnvelope(envelope);
            }
            removeEnvelope(envelope);
            return null;
        }
        return envelope;
    }

    public RedEnvelope getEnvelopeByShortId(String shortId) {
        RedEnvelope envelope = shortIdMap.get(shortId.toUpperCase());
        if (envelope != null) {
            if (envelope.isExpired() || envelope.isFullyClaimed()) {
                if (envelope.isExpired() && !envelope.isRefunded() && !envelope.isFullyClaimed()) {
                    refundEnvelope(envelope);
                }
                removeEnvelope(envelope);
                return null;
            }
        }
        return envelope;
    }

    private void removeEnvelope(RedEnvelope envelope) {
        envelopes.remove(envelope.getId());
        shortIdMap.remove(envelope.getShortId());
        removeBossBar(envelope.getId());
    }

    public void refundEnvelope(RedEnvelope envelope) {
        if (envelope.isRefunded()) {
            return;
        }

        double unclaimedAmount = envelope.getUnclaimedAmount();
        if (unclaimedAmount > 0) {
            plugin.getEconomyManager().deposit(envelope.getSender(), unclaimedAmount);
            envelope.setRefunded(true);

            Player sender = plugin.getServer().getPlayer(envelope.getSender());
            if (sender != null && sender.isOnline()) {
                sender.sendMessage(MessageUtil.getMessage("info.refund",
                    Map.of("amount", String.format("%.2f", unclaimedAmount), "name", envelope.getName())));
            }
        }
    }

    public List<RedEnvelope> getAvailableEnvelopes() {
        cleanupExpiredEnvelopes();
        return new ArrayList<>(envelopes.values());
    }

    public List<RedEnvelope> getAvailableEnvelopesForPlayer(UUID playerId) {
        cleanupExpiredEnvelopes();
        List<RedEnvelope> available = new ArrayList<>();
        for (RedEnvelope envelope : envelopes.values()) {
            if (!envelope.hasClaimed(playerId) && !envelope.isExpired() && !envelope.isFullyClaimed()) {
                available.add(envelope);
            }
        }
        return available;
    }

    /**
     * 领取红包，处理税收、入账、通知发放者、更新进度条等全部逻辑
     */
    public ClaimResult claimEnvelope(UUID envelopeId, UUID playerId) {
        RedEnvelope envelope = envelopes.get(envelopeId);
        if (envelope == null || envelope.isExpired() || envelope.isFullyClaimed()) {
            return ClaimResult.fail();
        }

        return doClaim(envelope, playerId);
    }

    public ClaimResult claimEnvelopeByShortId(String shortId, UUID playerId) {
        RedEnvelope envelope = shortIdMap.get(shortId.toUpperCase());
        if (envelope == null || envelope.isExpired() || envelope.isFullyClaimed()) {
            return ClaimResult.fail();
        }

        return doClaim(envelope, playerId);
    }

    private ClaimResult doClaim(RedEnvelope envelope, UUID playerId) {
        String senderName = envelope.getSenderName();
        String envelopeName = envelope.getName();
        String shortId = envelope.getShortId();

        double grossAmount = envelope.claim(playerId);
        if (grossAmount < 0) {
            return ClaimResult.fail();
        }

        saveEnvelopes();

        // 计算税收
        double taxAmount = calculateTax(envelope.getTotalAmount(), grossAmount);
        double netAmount = grossAmount - taxAmount;

        // 入账（税后金额）
        plugin.getEconomyManager().deposit(playerId, netAmount);

        // 更新BossBar
        updateBossBar(envelope);

        // 通知发放者
        notifySender(envelope, playerId, netAmount);

        // 检查是否领完
        if (envelope.isFullyClaimed()) {
            removeEnvelope(envelope);
            broadcastEnvelopeCompleted(envelope);
        }

        return ClaimResult.success(grossAmount, netAmount, taxAmount, senderName, envelopeName, shortId);
    }

    /**
     * 计算税收：总额小于免税界限则免税，否则按税率收税
     */
    private double calculateTax(double totalAmount, double claimAmount) {
        double threshold = plugin.getConfig().getDouble("tax.threshold", 10000);
        if (totalAmount < threshold) {
            return 0;
        }
        double percentage = plugin.getConfig().getDouble("tax.percentage", 0.02);
        double tax = claimAmount * percentage;
        return Math.round(tax * 100.0) / 100.0;
    }

    /**
     * 通知红包发放者：某玩家领取了你的红包
     */
    private void notifySender(RedEnvelope envelope, UUID claimerId, double amount) {
        Player sender = plugin.getServer().getPlayer(envelope.getSender());
        if (sender == null || !sender.isOnline()) {
            return;
        }

        Player claimer = plugin.getServer().getPlayer(claimerId);
        String claimerName = claimer != null ? claimer.getName() : getPlayerName(claimerId);
        String currencyName = plugin.getEconomyManager().getCurrencyName();

        sender.sendMessage(MessageUtil.getMessage("info.claimed-notify",
            Map.of("player", claimerName,
                   "name", envelope.getName(),
                   "amount", String.format("%.2f", amount),
                   "currency", currencyName)));
    }

    private void broadcastEnvelopeCompleted(RedEnvelope envelope) {
        RedEnvelope.LuckiestPlayerInfo luckiest = envelope.getLuckiestPlayer();
        if (luckiest == null) {
            return;
        }

        String luckiestPlayerName = getPlayerName(luckiest.getPlayerId());
        String currencyName = plugin.getEconomyManager().getCurrencyName();
        String message = MessageUtil.getMessage("broadcast.envelope-completed",
            Map.of("name", envelope.getName(),
                   "player", luckiestPlayerName,
                   "amount", String.format("%.2f", luckiest.getAmount()),
                   "currency", currencyName));

        for (Player player : plugin.getServer().getOnlinePlayers()) {
            player.sendMessage(message);
        }
    }

    /**
     * 广播新红包信息，包含可点击的领取按钮
     */
    private void broadcastNewEnvelope(RedEnvelope envelope) {
        String broadcastFormat = MessageUtil.getRawMessage("broadcast.format",
            "&6&l🧧 红包来袭! &e{sender} &7发放了一个红包 &6&l[{name}] &7总金额: &a{amount} &7{currency}");

        String currencyName = plugin.getEconomyManager().getCurrencyName();
        String message = broadcastFormat
            .replace("{sender}", envelope.getSenderName())
            .replace("{name}", envelope.getName())
            .replace("{amount}", String.format("%.2f", envelope.getTotalAmount()))
            .replace("{id}", envelope.getShortId())
            .replace("{currency}", currencyName);

        String clickText = MessageUtil.getRawMessage("broadcast.click-text", "&a&l[立即领取]");
        String hoverText = MessageUtil.getRawMessage("broadcast.hover-text", "&e点击领取红包!");

        Component messageComponent = LegacyComponentSerializer.legacyAmpersand().deserialize(message);

        Component clickComponent = LegacyComponentSerializer.legacyAmpersand().deserialize(clickText)
            .clickEvent(ClickEvent.runCommand("/sye claim " + envelope.getShortId()))
            .hoverEvent(HoverEvent.showText(LegacyComponentSerializer.legacyAmpersand().deserialize(hoverText)));

        for (Player player : plugin.getServer().getOnlinePlayers()) {
            player.sendMessage(messageComponent);
            player.sendMessage(clickComponent);
        }
    }

    /**
     * 创建红包1分钟后，若未领完则给未领取的在线玩家发送提醒
     */
    private void scheduleReminder(RedEnvelope envelope) {
        int delaySeconds = plugin.getConfig().getInt("reminder.delay-seconds", 60);
        long delayTicks = delaySeconds * 20L;

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            RedEnvelope current = envelopes.get(envelope.getId());
            if (current == null || current.isFullyClaimed() || current.isExpired()) {
                return;
            }

            String reminderText = MessageUtil.getRawMessage("info.reminder",
                "&e[红包提醒] &7还有一个红包 &6[{name}] &7未领取，&a&l[点击领取]");
            String hoverText = MessageUtil.getRawMessage("broadcast.hover-text", "&e点击领取红包!");

            String message = reminderText.replace("{name}", current.getName());

            Component textPart = LegacyComponentSerializer.legacyAmpersand().deserialize(message);
            // 整条消息可点击
            Component reminderComponent = textPart
                .clickEvent(ClickEvent.runCommand("/sye claim " + current.getShortId()))
                .hoverEvent(HoverEvent.showText(LegacyComponentSerializer.legacyAmpersand().deserialize(hoverText)));

            for (Player player : plugin.getServer().getOnlinePlayers()) {
                if (!current.hasClaimed(player.getUniqueId()) && !player.getUniqueId().equals(current.getSender())) {
                    player.sendMessage(reminderComponent);
                }
            }
        }, delayTicks);
    }

    // ==================== BossBar 进度条管理 ====================

    private void createBossBar(RedEnvelope envelope) {
        String titleTemplate = MessageUtil.getRawMessage("bossbar.title",
            "&6&l🧧 {name} &7| &a剩余: &f{remaining}&7/&f{total}");
        String title = titleTemplate
            .replace("{name}", envelope.getName())
            .replace("{remaining}", String.valueOf(envelope.getRemainingCount()))
            .replace("{total}", String.valueOf(envelope.getTotalCount()));

        BossBar bossBar = Bukkit.createBossBar(
            MessageUtil.colorize(title),
            BarColor.RED,
            BarStyle.SEGMENTED_10
        );
        bossBar.setProgress(1.0);
        bossBars.put(envelope.getId(), bossBar);

        for (Player player : plugin.getServer().getOnlinePlayers()) {
            bossBar.addPlayer(player);
        }
    }

    private void updateBossBar(RedEnvelope envelope) {
        BossBar bossBar = bossBars.get(envelope.getId());
        if (bossBar == null) {
            return;
        }

        if (envelope.isFullyClaimed()) {
            removeBossBar(envelope.getId());
            return;
        }

        String titleTemplate = MessageUtil.getRawMessage("bossbar.title",
            "&6&l🧧 {name} &7| &a剩余: &f{remaining}&7/&f{total}");
        String title = titleTemplate
            .replace("{name}", envelope.getName())
            .replace("{remaining}", String.valueOf(envelope.getRemainingCount()))
            .replace("{total}", String.valueOf(envelope.getTotalCount()));
        bossBar.setTitle(MessageUtil.colorize(title));

        double progress = (double) envelope.getRemainingCount() / envelope.getTotalCount();
        bossBar.setProgress(Math.max(0.0, Math.min(1.0, progress)));
    }

    private void removeBossBar(UUID envelopeId) {
        BossBar bossBar = bossBars.remove(envelopeId);
        if (bossBar != null) {
            bossBar.removeAll();
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        for (BossBar bossBar : bossBars.values()) {
            bossBar.addPlayer(player);
        }
    }

    /**
     * 定期清理过期红包并退款
     */
    public void cleanupExpiredEnvelopes() {
        Iterator<Map.Entry<UUID, RedEnvelope>> iterator = envelopes.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, RedEnvelope> entry = iterator.next();
            RedEnvelope envelope = entry.getValue();
            if (envelope.isExpired() || envelope.isFullyClaimed()) {
                if (envelope.isExpired() && !envelope.isRefunded() && !envelope.isFullyClaimed()) {
                    refundEnvelope(envelope);
                }
                shortIdMap.remove(envelope.getShortId());
                removeBossBar(envelope.getId());
                iterator.remove();
            }
        }
    }

    private String getPlayerName(UUID playerId) {
        Player player = plugin.getServer().getPlayer(playerId);
        if (player != null && player.isOnline()) {
            return player.getName();
        }

        org.bukkit.OfflinePlayer offlinePlayer = plugin.getServer().getOfflinePlayer(playerId);
        String name = offlinePlayer.getName();
        return name != null ? name : "Unknown";
    }

    // ==================== 数据持久化 ====================

    public void loadEnvelopes() {
        if (!dataFile.exists()) {
            return;
        }

        FileConfiguration config = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection section = config.getConfigurationSection("envelopes");

        if (section == null) {
            return;
        }

        envelopes.clear();
        shortIdMap.clear();
        bossBars.values().forEach(BossBar::removeAll);
        bossBars.clear();

        int maxId = 0;

        for (String key : section.getKeys(false)) {
            try {
                ConfigurationSection envSection = section.getConfigurationSection(key);
                if (envSection == null) continue;

                UUID id = UUID.fromString(key);
                UUID sender = UUID.fromString(envSection.getString("sender"));
                String senderName = envSection.getString("senderName", "Unknown");
                String name = envSection.getString("name", "红包");
                double totalAmount = envSection.getDouble("totalAmount");
                int totalCount = envSection.getInt("totalCount");
                long expireTime = envSection.getLong("expireTime");
                long createTime = envSection.getLong("createTime", System.currentTimeMillis());
                boolean refunded = envSection.getBoolean("refunded", false);
                int numericId = envSection.getInt("numericId", 0);

                if (System.currentTimeMillis() > expireTime) {
                    continue;
                }

                // 读取已保存的金额列表
                List<Double> amounts = new ArrayList<>();
                List<?> rawAmounts = envSection.getList("amounts");
                if (rawAmounts != null) {
                    for (Object obj : rawAmounts) {
                        if (obj instanceof Number) {
                            amounts.add(((Number) obj).doubleValue());
                        }
                    }
                }

                if (amounts.isEmpty() || amounts.size() != totalCount) {
                    // 旧版数据没有金额列表，跳过（无法恢复原始金额分配）
                    plugin.getLogger().warning("红包 " + key + " 缺少金额数据，跳过加载");
                    continue;
                }

                RedEnvelope envelope = new RedEnvelope(id, numericId, sender, senderName, name,
                    totalAmount, totalCount, createTime, expireTime, amounts, refunded);

                if (refunded) {
                    envelope.setRefunded(true);
                }

                // 按保存顺序重新应用领取记录
                List<String> claimedPlayers = envSection.getStringList("claimedPlayers");
                for (String playerUuid : claimedPlayers) {
                    envelope.claim(UUID.fromString(playerUuid));
                }

                if (!envelope.isFullyClaimed() && !envelope.isExpired()) {
                    envelopes.put(id, envelope);
                    shortIdMap.put(envelope.getShortId(), envelope);
                    if (numericId > maxId) {
                        maxId = numericId;
                    }

                    // 重新创建BossBar
                    createBossBar(envelope);
                }
            } catch (Exception e) {
                plugin.getLogger().warning("加载红包数据失败: " + key + " - " + e.getMessage());
            }
        }

        if (maxId > 0) {
            RedEnvelope.setNextId(maxId + 1);
        }
    }

    public void saveEnvelopes() {
        try {
            if (!dataFile.getParentFile().exists()) {
                dataFile.getParentFile().mkdirs();
            }

            FileConfiguration config = new YamlConfiguration();
            ConfigurationSection section = config.createSection("envelopes");

            for (Map.Entry<UUID, RedEnvelope> entry : envelopes.entrySet()) {
                RedEnvelope envelope = entry.getValue();
                if (envelope.isExpired() || envelope.isFullyClaimed()) {
                    continue;
                }

                ConfigurationSection envSection = section.createSection(entry.getKey().toString());
                envSection.set("sender", envelope.getSender().toString());
                envSection.set("senderName", envelope.getSenderName());
                envSection.set("name", envelope.getName());
                envSection.set("totalAmount", envelope.getTotalAmount());
                envSection.set("totalCount", envelope.getTotalCount());
                envSection.set("createTime", envelope.getCreateTime());
                envSection.set("expireTime", envelope.getExpireTime());
                envSection.set("refunded", envelope.isRefunded());
                envSection.set("numericId", envelope.getNumericId());

                // 保存金额列表
                envSection.set("amounts", envelope.getAmounts());

                // 保存领取记录（保持顺序）
                List<String> claimedPlayers = new ArrayList<>();
                for (UUID playerId : envelope.getClaimedPlayers()) {
                    claimedPlayers.add(playerId.toString());
                }
                envSection.set("claimedPlayers", claimedPlayers);
            }

            config.save(dataFile);
        } catch (IOException e) {
            plugin.getLogger().severe("保存红包数据失败: " + e.getMessage());
        }
    }

    /**
     * 领取结果，包含税前金额、税后金额、税额等信息
     */
    public static class ClaimResult {
        private final boolean success;
        private final double grossAmount;
        private final double netAmount;
        private final double taxAmount;
        private final String senderName;
        private final String envelopeName;
        private final String shortId;

        private ClaimResult(boolean success, double grossAmount, double netAmount, double taxAmount,
                            String senderName, String envelopeName, String shortId) {
            this.success = success;
            this.grossAmount = grossAmount;
            this.netAmount = netAmount;
            this.taxAmount = taxAmount;
            this.senderName = senderName;
            this.envelopeName = envelopeName;
            this.shortId = shortId;
        }

        public static ClaimResult fail() {
            return new ClaimResult(false, 0, 0, 0, null, null, null);
        }

        public static ClaimResult success(double grossAmount, double netAmount, double taxAmount,
                                          String senderName, String envelopeName, String shortId) {
            return new ClaimResult(true, grossAmount, netAmount, taxAmount, senderName, envelopeName, shortId);
        }

        public boolean isSuccess() {
            return success;
        }

        public double getGrossAmount() {
            return grossAmount;
        }

        public double getNetAmount() {
            return netAmount;
        }

        public double getTaxAmount() {
            return taxAmount;
        }

        public String getSenderName() {
            return senderName;
        }

        public String getEnvelopeName() {
            return envelopeName;
        }

        public String getShortId() {
            return shortId;
        }

        public boolean hasTax() {
            return taxAmount > 0;
        }
    }
}
