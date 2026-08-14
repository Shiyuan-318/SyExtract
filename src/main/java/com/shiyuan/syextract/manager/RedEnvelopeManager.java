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
        return createEnvelope(sender, senderName, name, amount, count, RedEnvelope.Type.LUCKY);
    }

    public RedEnvelope createEnvelope(UUID sender, String senderName, String name, double amount, int count, RedEnvelope.Type type) {
        long expireHours = plugin.getConfig().getLong("red-envelope.default-expire-hours", 24);
        RedEnvelope envelope = new RedEnvelope(sender, senderName, name, amount, count, expireHours, type);
        envelopes.put(envelope.getId(), envelope);
        shortIdMap.put(envelope.getShortId(), envelope);
        saveEnvelopes();

        createBossBar(envelope);
        broadcastNewEnvelope(envelope);
        scheduleReminder(envelope);

        String typeText = type == RedEnvelope.Type.NORMAL ? "普通红包" : "拼手气红包";
        plugin.getLogger().info(String.format("玩家 %s 创建了%s [%s]，总额: %.2f，数量: %d，ID: %s",
            senderName, typeText, name, amount, count, envelope.getShortId()));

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

    /**
     * 管理员删除红包：退款给发放者，移除BossBar，从所有数据结构删除
     * @return 删除是否成功
     */
    public boolean deleteEnvelope(UUID envelopeId, String operatorName) {
        RedEnvelope envelope = envelopes.get(envelopeId);
        if (envelope == null) {
            return false;
        }

        // 退款未领取的金额给发放者
        double unclaimedAmount = envelope.getUnclaimedAmount();
        if (unclaimedAmount > 0 && !envelope.isRefunded()) {
            plugin.getEconomyManager().deposit(envelope.getSender(), unclaimedAmount);
            envelope.setRefunded(true);

            Player sender = plugin.getServer().getPlayer(envelope.getSender());
            if (sender != null && sender.isOnline()) {
                sender.sendMessage(MessageUtil.getMessage("info.admin-refund",
                    Map.of("amount", String.format("%.2f", unclaimedAmount), "name", envelope.getName())));
            }
        }

        // 移除BossBar（这会让所有玩家顶部的进度条消失）
        removeBossBar(envelope.getId());

        // 从数据结构移除
        envelopes.remove(envelope.getId());
        shortIdMap.remove(envelope.getShortId());

        // 保存数据
        saveEnvelopes();

        // 后台日志
        plugin.getLogger().info(String.format("管理员 %s 删除了红包 [%s](ID:%s)，发放者: %s，退还金额: %.2f",
            operatorName, envelope.getName(), envelope.getShortId(), envelope.getSenderName(), unclaimedAmount));

        return true;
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

            plugin.getLogger().info(String.format("红包 [%s](ID:%s) 已过期，退还 %.2f 给 %s",
                envelope.getName(), envelope.getShortId(), unclaimedAmount, envelope.getSenderName()));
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

    public ClaimResult claimEnvelope(UUID envelopeId, UUID playerId) {
        RedEnvelope envelope = envelopes.get(envelopeId);
        if (envelope == null) {
            return ClaimResult.fail(ClaimResult.FailReason.NOT_FOUND);
        }
        return doClaim(envelope, playerId);
    }

    public ClaimResult claimEnvelopeByShortId(String shortId, UUID playerId) {
        RedEnvelope envelope = shortIdMap.get(shortId.toUpperCase());
        if (envelope == null) {
            return ClaimResult.fail(ClaimResult.FailReason.NOT_FOUND);
        }
        return doClaim(envelope, playerId);
    }

    private ClaimResult doClaim(RedEnvelope envelope, UUID playerId) {
        if (envelope.isExpired()) {
            return ClaimResult.fail(ClaimResult.FailReason.EXPIRED);
        }
        if (envelope.isFullyClaimed()) {
            return ClaimResult.fail(ClaimResult.FailReason.FULLY_CLAIMED);
        }
        if (envelope.hasClaimed(playerId)) {
            return ClaimResult.fail(ClaimResult.FailReason.ALREADY_CLAIMED);
        }

        String senderName = envelope.getSenderName();
        String envelopeName = envelope.getName();
        String shortId = envelope.getShortId();

        double grossAmount = envelope.claim(playerId);
        if (grossAmount < 0) {
            return ClaimResult.fail(ClaimResult.FailReason.NOT_FOUND);
        }

        saveEnvelopes();

        double taxAmount = calculateTax(envelope.getTotalAmount(), grossAmount);
        double netAmount = grossAmount - taxAmount;

        plugin.getEconomyManager().deposit(playerId, netAmount);

        updateBossBar(envelope);
        removePlayerFromBossBar(envelope.getId(), playerId);
        notifySender(envelope, playerId, netAmount);

        String claimerName = getPlayerName(playerId);
        plugin.getLogger().info(String.format("玩家 %s 领取了红包 [%s](ID:%s)，获得 %.2f（税后 %.2f）",
            claimerName, envelopeName, shortId, grossAmount, netAmount));

        if (envelope.isFullyClaimed()) {
            removeEnvelope(envelope);
            broadcastEnvelopeCompleted(envelope);
        }

        return ClaimResult.success(grossAmount, netAmount, taxAmount, senderName, envelopeName, shortId);
    }

    private double calculateTax(double totalAmount, double claimAmount) {
        double threshold = plugin.getConfig().getDouble("tax.threshold", 10000);
        if (totalAmount < threshold) {
            return 0;
        }
        double percentage = plugin.getConfig().getDouble("tax.percentage", 0.02);
        double tax = claimAmount * percentage;
        return Math.round(tax * 100.0) / 100.0;
    }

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
        String currencyName = plugin.getEconomyManager().getCurrencyName();
        RedEnvelope.LuckiestPlayerInfo luckiest = envelope.getLuckiestPlayer();

        String message;
        if (luckiest != null) {
            String luckiestPlayerName = getPlayerName(luckiest.getPlayerId());
            message = MessageUtil.getMessage("broadcast.envelope-completed",
                Map.of("name", envelope.getName(),
                       "player", luckiestPlayerName,
                       "amount", String.format("%.2f", luckiest.getAmount()),
                       "currency", currencyName));
            plugin.getLogger().info(String.format("红包 [%s](ID:%s) 已被领完，手气王: %s，金额: %.2f",
                envelope.getName(), envelope.getShortId(), luckiestPlayerName, luckiest.getAmount()));
        } else {
            message = MessageUtil.getMessage("broadcast.envelope-finished",
                Map.of("name", envelope.getName()));
            plugin.getLogger().info(String.format("红包 [%s](ID:%s) 已被领完",
                envelope.getName(), envelope.getShortId()));
        }

        for (Player player : plugin.getServer().getOnlinePlayers()) {
            player.sendMessage(message);
        }
    }

    private void broadcastNewEnvelope(RedEnvelope envelope) {
        String formatKey = envelope.isNormal() ? "broadcast.format-normal" : "broadcast.format";
        String defaultFormat = envelope.isNormal()
            ? "&6&l🧧 普通红包来袭! &e{sender} &7发放了一个普通红包 &6&l[{name}] &7总金额: &a{amount} &7{currency}"
            : "&6&l🧧 红包来袭! &e{sender} &7发放了一个红包 &6&l[{name}] &7总金额: &a{amount} &7{currency}";

        String broadcastFormat = MessageUtil.getRawMessage(formatKey, defaultFormat);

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
            if (!plugin.getPlayerSettingsManager().isShowBossBar(player.getUniqueId())) {
                continue;
            }
            if (envelope.hasClaimed(player.getUniqueId())) {
                continue;
            }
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

    /**
     * 从指定红包的BossBar中移除某个玩家（玩家领取后不再看到该红包进度条）
     */
    private void removePlayerFromBossBar(UUID envelopeId, UUID playerId) {
        BossBar bossBar = bossBars.get(envelopeId);
        if (bossBar == null) {
            return;
        }
        Player player = plugin.getServer().getPlayer(playerId);
        if (player != null && player.isOnline()) {
            bossBar.removePlayer(player);
        }
    }

    /**
     * 玩家设置变更后，刷新 BossBar 显示状态
     */
    public void refreshBossBarsForPlayer(UUID playerId) {
        Player player = plugin.getServer().getPlayer(playerId);
        if (player == null || !player.isOnline()) {
            return;
        }

        boolean show = plugin.getPlayerSettingsManager().isShowBossBar(playerId);
        for (Map.Entry<UUID, BossBar> entry : bossBars.entrySet()) {
            UUID envelopeId = entry.getKey();
            BossBar bossBar = entry.getValue();
            RedEnvelope envelope = envelopes.get(envelopeId);
            boolean alreadyClaimed = envelope != null && envelope.hasClaimed(playerId);

            if (show && !alreadyClaimed) {
                bossBar.addPlayer(player);
            } else {
                bossBar.removePlayer(player);
            }
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();

        if (plugin.getPlayerSettingsManager().isShowBossBar(playerId)) {
            for (Map.Entry<UUID, BossBar> entry : bossBars.entrySet()) {
                RedEnvelope envelope = envelopes.get(entry.getKey());
                if (envelope != null && !envelope.hasClaimed(playerId)) {
                    entry.getValue().addPlayer(player);
                }
            }
        }

        if (plugin.getPlayerSettingsManager().isLoginReminder(playerId)) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                List<RedEnvelope> available = getAvailableEnvelopesForPlayer(playerId);
                if (available.isEmpty()) {
                    return;
                }

                String headerText = MessageUtil.getRawMessage("info.login-reminder-header",
                    "&e&l========= 红包提醒 =========");
                String lineText = MessageUtil.getRawMessage("info.login-reminder-line",
                    "&7- &6[{name}] &7剩余: &b{remaining} &7| &a点击领取");
                String hoverText = MessageUtil.getRawMessage("broadcast.hover-text", "&e点击领取红包!");

                player.sendMessage(MessageUtil.colorize(headerText));
                for (RedEnvelope envelope : available) {
                    String line = lineText
                        .replace("{name}", envelope.getName())
                        .replace("{remaining}", String.valueOf(envelope.getRemainingCount()));

                    Component lineComponent = LegacyComponentSerializer.legacyAmpersand().deserialize(line)
                        .clickEvent(ClickEvent.runCommand("/sye claim " + envelope.getShortId()))
                        .hoverEvent(HoverEvent.showText(LegacyComponentSerializer.legacyAmpersand().deserialize(hoverText)));
                    player.sendMessage(lineComponent);
                }
                player.sendMessage(MessageUtil.colorize("&e&l============================"));
            }, 40L);
        }
    }

    public void cleanupExpiredEnvelopes() {
        Iterator<Map.Entry<UUID, RedEnvelope>> iterator = envelopes.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, RedEnvelope> entry = iterator.next();
            RedEnvelope envelope = entry.getValue();
            if (envelope.isExpired() || envelope.isFullyClaimed()) {
                if (envelope.isExpired() && !envelope.isRefunded() && !envelope.isFullyClaimed()) {
                    refundEnvelope(envelope);
                    plugin.getLogger().info(String.format("红包 [%s](ID:%s) 已过期被清理，发放者: %s，剩余数量: %d",
                        envelope.getName(), envelope.getShortId(), envelope.getSenderName(),
                        envelope.getRemainingCount()));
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
                String typeStr = envSection.getString("type", "LUCKY");
                RedEnvelope.Type type;
                try {
                    type = RedEnvelope.Type.valueOf(typeStr.toUpperCase());
                } catch (IllegalArgumentException e) {
                    type = RedEnvelope.Type.LUCKY;
                }

                if (System.currentTimeMillis() > expireTime) {
                    continue;
                }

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
                    plugin.getLogger().warning("红包 " + key + " 缺少金额数据，跳过加载");
                    continue;
                }

                RedEnvelope envelope = new RedEnvelope(id, numericId, sender, senderName, name,
                    totalAmount, totalCount, createTime, expireTime, amounts, refunded, type);

                if (refunded) {
                    envelope.setRefunded(true);
                }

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
                envSection.set("type", envelope.getType().name());
                envSection.set("amounts", envelope.getAmounts());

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

    // ==================== ClaimResult ====================

    public static class ClaimResult {

        public enum FailReason {
            NOT_FOUND,
            ALREADY_CLAIMED,
            EXPIRED,
            FULLY_CLAIMED
        }

        private final boolean success;
        private final double grossAmount;
        private final double netAmount;
        private final double taxAmount;
        private final String senderName;
        private final String envelopeName;
        private final String shortId;
        private final FailReason failReason;

        private ClaimResult(boolean success, double grossAmount, double netAmount, double taxAmount,
                            String senderName, String envelopeName, String shortId, FailReason failReason) {
            this.success = success;
            this.grossAmount = grossAmount;
            this.netAmount = netAmount;
            this.taxAmount = taxAmount;
            this.senderName = senderName;
            this.envelopeName = envelopeName;
            this.shortId = shortId;
            this.failReason = failReason;
        }

        public static ClaimResult fail() {
            return new ClaimResult(false, 0, 0, 0, null, null, null, FailReason.NOT_FOUND);
        }

        public static ClaimResult fail(FailReason reason) {
            return new ClaimResult(false, 0, 0, 0, null, null, null, reason);
        }

        public static ClaimResult success(double grossAmount, double netAmount, double taxAmount,
                                          String senderName, String envelopeName, String shortId) {
            return new ClaimResult(true, grossAmount, netAmount, taxAmount, senderName, envelopeName, shortId, null);
        }

        public boolean isSuccess() { return success; }
        public double getGrossAmount() { return grossAmount; }
        public double getNetAmount() { return netAmount; }
        public double getTaxAmount() { return taxAmount; }
        public String getSenderName() { return senderName; }
        public String getEnvelopeName() { return envelopeName; }
        public String getShortId() { return shortId; }
        public boolean hasTax() { return taxAmount > 0; }
        public FailReason getFailReason() { return failReason != null ? failReason : FailReason.NOT_FOUND; }
    }
}
