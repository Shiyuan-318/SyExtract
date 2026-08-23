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
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.util.*;

public class RedEnvelopeManager implements Listener {

    /**
     * 控制台发放红包时使用的发送者UUID（全零）
     */
    public static final UUID CONSOLE_UUID = UUID.fromString("00000000-0000-0000-0000-000000000000");

    /**
     * 待确认的含税红包发放有效期（毫秒）
     */
    private static final long PENDING_CONFIRM_TIMEOUT = 60_000L;

    private final SyExtractPlugin plugin;
    private final Map<UUID, RedEnvelope> envelopes;
    private final Map<String, RedEnvelope> shortIdMap;
    private final Map<UUID, BossBar> bossBars;
    private final Map<UUID, PendingCreation> pendingCreations;
    private final File dataFile;

    public RedEnvelopeManager(SyExtractPlugin plugin) {
        this.plugin = plugin;
        this.envelopes = new HashMap<>();
        this.shortIdMap = new HashMap<>();
        this.bossBars = new HashMap<>();
        this.pendingCreations = new HashMap<>();
        this.dataFile = new File(plugin.getDataFolder(), "envelopes.yml");
    }

    public static boolean isConsoleSender(UUID id) {
        return CONSOLE_UUID.equals(id);
    }

    public String getConsoleSenderName() {
        return plugin.getConfig().getString("red-envelope.console-sender-name", "SERVER");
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
        if (isConsoleSender(sender)) {
            plugin.getLogger().info(String.format("控制台创建了%s [%s]，总额: %.2f，数量: %d，ID: %s",
                typeText, name, amount, count, envelope.getShortId()));
        } else {
            plugin.getLogger().info(String.format("玩家 %s 创建了%s [%s]，总额: %.2f，数量: %d，ID: %s",
                senderName, typeText, name, amount, count, envelope.getShortId()));
        }

        return envelope;
    }

    /**
     * 获取红包（含历史）。过期未领完的红包自动触发退款，但保留在历史中。
     */
    public RedEnvelope getEnvelope(UUID id) {
        RedEnvelope envelope = envelopes.get(id);
        if (envelope == null) {
            return null;
        }
        maintainEnvelope(envelope);
        return envelope;
    }

    public RedEnvelope getEnvelopeByShortId(String shortId) {
        RedEnvelope envelope = shortIdMap.get(shortId.toUpperCase());
        if (envelope == null) {
            return null;
        }
        maintainEnvelope(envelope);
        return envelope;
    }

    /**
     * 单个红包的维护：过期退款（仅一次）、移除不再需要的BossBar
     */
    private void maintainEnvelope(RedEnvelope envelope) {
        if (envelope.isExpired() && !envelope.isRefunded() && !envelope.isFullyClaimed()) {
            refundEnvelope(envelope);
        }
        if (envelope.isExpired() || envelope.isFullyClaimed()) {
            removeBossBar(envelope.getId());
        }
    }

    /**
     * 管理员删除红包：退款给发放者，移除BossBar，从所有数据结构删除（含历史）
     * @return 删除是否成功
     */
    public boolean deleteEnvelope(UUID envelopeId, String operatorName) {
        RedEnvelope envelope = envelopes.get(envelopeId);
        if (envelope == null) {
            return false;
        }

        // 退款未领取的金额给发放者
        double unclaimedAmount = envelope.getUnclaimedAmount();
        if (unclaimedAmount > 0 && !envelope.isRefunded() && !isConsoleSender(envelope.getSender())) {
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
            if (!isConsoleSender(envelope.getSender())) {
                plugin.getEconomyManager().deposit(envelope.getSender(), unclaimedAmount);
            }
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

    /**
     * 所有红包（含历史：已领完、已过期），供管理面板使用
     */
    public List<RedEnvelope> getAllEnvelopes() {
        processEnvelopes();
        return new ArrayList<>(envelopes.values());
    }

    /**
     * 进行中的红包（未过期且未领完），供玩家大厅/广播/补全使用
     */
    public List<RedEnvelope> getAvailableEnvelopes() {
        processEnvelopes();
        List<RedEnvelope> active = new ArrayList<>();
        for (RedEnvelope envelope : envelopes.values()) {
            if (!envelope.isExpired() && !envelope.isFullyClaimed()) {
                active.add(envelope);
            }
        }
        return active;
    }

    public List<RedEnvelope> getAvailableEnvelopesForPlayer(UUID playerId) {
        processEnvelopes();
        List<RedEnvelope> available = new ArrayList<>();
        for (RedEnvelope envelope : envelopes.values()) {
            if (!envelope.hasClaimed(playerId) && !envelope.isExpired() && !envelope.isFullyClaimed()) {
                available.add(envelope);
            }
        }
        return available;
    }

    /**
     * 玩家当前可领取的红包（同时考虑IP限制）
     */
    public List<RedEnvelope> getAvailableEnvelopesForPlayer(Player player) {
        List<RedEnvelope> available = getAvailableEnvelopesForPlayer(player.getUniqueId());
        if (!isIpLimitEnabled()) {
            return available;
        }
        List<RedEnvelope> filtered = new ArrayList<>();
        for (RedEnvelope envelope : available) {
            if (!isBlockedByIpLimit(envelope, player)) {
                filtered.add(envelope);
            }
        }
        return filtered;
    }

    /**
     * 定期维护：过期退款、清理已完成红包的BossBar。红包本身保留在历史中，不再删除。
     */
    public void cleanupExpiredEnvelopes() {
        processEnvelopes();
    }

    private void processEnvelopes() {
        for (RedEnvelope envelope : envelopes.values()) {
            maintainEnvelope(envelope);
        }
    }

    // ==================== 创建确认（税收） ====================

    /**
     * 计算创建红包时的税额：总额达到免税界限则按比例收税，由发放者支付
     */
    public double calculateCreateTax(double totalAmount) {
        double threshold = plugin.getConfig().getDouble("tax.threshold", 10000);
        if (totalAmount < threshold) {
            return 0;
        }
        double percentage = plugin.getConfig().getDouble("tax.percentage", 0.02);
        double tax = totalAmount * percentage;
        return Math.round(tax * 100.0) / 100.0;
    }

    public void addPendingCreation(UUID playerId, PendingCreation pending) {
        pendingCreations.put(playerId, pending);
    }

    public PendingCreation getPendingCreation(UUID playerId) {
        return pendingCreations.get(playerId);
    }

    /**
     * 移除待确认发放
     * @return 是否存在并被移除
     */
    public boolean removePendingCreation(UUID playerId) {
        return pendingCreations.remove(playerId) != null;
    }

    /**
     * 向玩家发送含税发放确认消息（聊天区可点击）
     */
    public void sendTaxConfirmMessage(Player player, PendingCreation pending) {
        double threshold = plugin.getConfig().getDouble("tax.threshold", 10000);
        double taxRate = plugin.getConfig().getDouble("tax.percentage", 0.02) * 100;
        String currencyName = plugin.getEconomyManager().getCurrencyName();

        Map<String, String> placeholders = Map.of(
            "name", pending.name,
            "amount", String.format("%.2f", pending.amount),
            "threshold", String.format("%.0f", threshold),
            "rate", String.format("%.0f", taxRate),
            "tax", String.format("%.2f", pending.tax),
            "fee", String.format("%.2f", pending.fee),
            "total", String.format("%.2f", pending.totalCost),
            "currency", currencyName);

        player.sendMessage(MessageUtil.getMessage("tax.confirm-header", placeholders));
        player.sendMessage(MessageUtil.getMessage("tax.confirm-line1", placeholders));
        player.sendMessage(MessageUtil.getMessage("tax.confirm-line2", placeholders));
        player.sendMessage(MessageUtil.getMessage("tax.confirm-line3", placeholders));
        player.sendMessage(MessageUtil.getMessage("tax.confirm-line4", placeholders));

        String confirmText = MessageUtil.getRawMessage("tax.confirm-button", "&a&l[确认发放]");
        String cancelText = MessageUtil.getRawMessage("tax.cancel-button", "&c&l[取消发放]");
        String confirmHover = MessageUtil.getRawMessage("tax.confirm-hover", "&e点击确认扣费并发放红包");
        String cancelHover = MessageUtil.getRawMessage("tax.cancel-hover", "&e点击取消本次发放");

        Component confirmComponent = LegacyComponentSerializer.legacyAmpersand().deserialize(confirmText)
            .clickEvent(ClickEvent.runCommand("/sye confirm"))
            .hoverEvent(HoverEvent.showText(LegacyComponentSerializer.legacyAmpersand().deserialize(confirmHover)));
        Component cancelComponent = LegacyComponentSerializer.legacyAmpersand().deserialize(cancelText)
            .clickEvent(ClickEvent.runCommand("/sye taxcancel"))
            .hoverEvent(HoverEvent.showText(LegacyComponentSerializer.legacyAmpersand().deserialize(cancelHover)));

        player.sendMessage(confirmComponent.append(Component.text("  ")).append(cancelComponent));
    }

    /**
     * 玩家确认后执行创建：检查余额、扣费、创建红包
     * @return 创建成功返回红包，余额不足返回null
     */
    public RedEnvelope finalizeCreation(Player player, PendingCreation pending) {
        if (!plugin.getEconomyManager().hasEnough(player.getUniqueId(), pending.totalCost)) {
            return null;
        }
        if (!plugin.getEconomyManager().withdraw(player.getUniqueId(), pending.totalCost)) {
            return null;
        }
        return createEnvelope(player.getUniqueId(), player.getName(),
            pending.name, pending.amount, pending.count, pending.type);
    }

    /**
     * 发送创建成功消息
     */
    public void sendCreateSuccessMessage(CommandSender sender, RedEnvelope envelope,
                                          double amount, double fee, double totalCost, RedEnvelope.Type type) {
        String msgKey = type == RedEnvelope.Type.NORMAL ? "success.create-normal" : "success.create";
        sender.sendMessage(MessageUtil.getMessage(msgKey,
            Map.of("amount", String.format("%.2f", amount),
                   "fee", String.format("%.2f", fee),
                   "total", String.format("%.2f", totalCost),
                   "id", envelope.getShortId())));
    }

    // ==================== 领取 ====================

    /**
     * 是否开启"同一IP仅能领取一次红包"限制
     */
    public boolean isIpLimitEnabled() {
        return plugin.getConfig().getBoolean("anti-alt.ip-claim-limit", false);
    }

    /**
     * 获取玩家IP地址（已标准化，极端情况下可能为null）
     * 注意：本机回环地址（127.0.0.1 / ::1）返回null，不参与IP限制。
     * 因为群组服（BungeeCord/Velocity等）未开启IP转发时，所有玩家都显示为回环地址，
     * 若参与限制会导致每个红包全服只能被领取一次。
     */
    private String getPlayerIp(Player player) {
        if (player.getAddress() == null || player.getAddress().getAddress() == null) {
            return null;
        }
        InetAddress address = player.getAddress().getAddress();
        if (address.isLoopbackAddress()) {
            return null;
        }
        return normalizeIp(address.getHostAddress());
    }

    /**
     * 标准化IP地址写法，保证同一个地址比较时一定相等：
     * - 去掉IPv6的网卡标识后缀（如 fe80::1%eth0 -> fe80::1）
     * - 去掉IPv4映射IPv6的前缀（如 ::ffff:1.2.3.4 -> 1.2.3.4）
     * - 统一转小写
     */
    private String normalizeIp(String ip) {
        if (ip == null) {
            return null;
        }
        String result = ip.trim().toLowerCase();
        int zoneIndex = result.indexOf('%');
        if (zoneIndex >= 0) {
            result = result.substring(0, zoneIndex);
        }
        if (result.startsWith("::ffff:")) {
            String stripped = result.substring(7);
            if (stripped.matches("\\d{1,3}(\\.\\d{1,3}){3}")) {
                result = stripped;
            }
        }
        return result.isEmpty() ? null : result;
    }

    /**
     * 检查玩家是否受IP限制无法领取该红包（开关开启且同IP已领取过）
     */
    public boolean isBlockedByIpLimit(RedEnvelope envelope, Player player) {
        if (!isIpLimitEnabled()) {
            return false;
        }
        String ip = getPlayerIp(player);
        return ip != null && envelope.hasClaimedIp(ip);
    }

    public ClaimResult claimEnvelope(UUID envelopeId, Player player) {
        RedEnvelope envelope = envelopes.get(envelopeId);
        if (envelope == null) {
            return ClaimResult.fail(ClaimResult.FailReason.NOT_FOUND);
        }
        return doClaim(envelope, player);
    }

    public ClaimResult claimEnvelopeByShortId(String shortId, Player player) {
        RedEnvelope envelope = shortIdMap.get(shortId.toUpperCase());
        if (envelope == null) {
            return ClaimResult.fail(ClaimResult.FailReason.NOT_FOUND);
        }
        return doClaim(envelope, player);
    }

    private ClaimResult doClaim(RedEnvelope envelope, Player player) {
        UUID playerId = player.getUniqueId();
        if (envelope.isExpired()) {
            return ClaimResult.fail(ClaimResult.FailReason.EXPIRED);
        }
        if (envelope.isFullyClaimed()) {
            return ClaimResult.fail(ClaimResult.FailReason.FULLY_CLAIMED);
        }
        if (envelope.hasClaimed(playerId)) {
            return ClaimResult.fail(ClaimResult.FailReason.ALREADY_CLAIMED);
        }
        if (isBlockedByIpLimit(envelope, player)) {
            return ClaimResult.fail(ClaimResult.FailReason.IP_CLAIMED);
        }

        String senderName = envelope.getSenderName();
        String envelopeName = envelope.getName();
        String shortId = envelope.getShortId();

        // 无论开关是否开启都记录领取IP，便于事后开启限制时立即生效
        double amount = envelope.claim(playerId, getPlayerIp(player));
        if (amount < 0) {
            return ClaimResult.fail(ClaimResult.FailReason.NOT_FOUND);
        }

        saveEnvelopes();

        // 领取时不再收税，玩家获得完整金额
        plugin.getEconomyManager().deposit(playerId, amount);

        updateBossBar(envelope);
        removePlayerFromBossBar(envelope.getId(), playerId);
        notifySender(envelope, playerId, amount);

        String claimerName = getPlayerName(playerId);
        plugin.getLogger().info(String.format("玩家 %s 领取了红包 [%s](ID:%s)，获得 %.2f",
            claimerName, envelopeName, shortId, amount));

        if (envelope.isFullyClaimed()) {
            // 红包保留在历史中，仅移除BossBar并广播
            removeBossBar(envelope.getId());
            broadcastEnvelopeCompleted(envelope);
        }

        return ClaimResult.success(amount, amount, 0, senderName, envelopeName, shortId);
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
            // 同IP已领取的玩家（开启IP限制时）不再显示该红包进度条
            if (isBlockedByIpLimit(envelope, player)) {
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
                if (envelope != null && !envelope.hasClaimed(playerId) && !isBlockedByIpLimit(envelope, player)) {
                    entry.getValue().addPlayer(player);
                }
            }
        }

        if (plugin.getPlayerSettingsManager().isLoginReminder(playerId)) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                List<RedEnvelope> available = getAvailableEnvelopesForPlayer(player);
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

                // 恢复领取记录（含金额与时间），保留完整历史
                List<String> claimedPlayers = envSection.getStringList("claimedPlayers");
                List<Double> claimedAmounts = envSection.getDoubleList("claimedAmounts");
                List<Long> claimTimes = envSection.getLongList("claimTimes");
                if (!claimedAmounts.isEmpty() || !claimTimes.isEmpty()) {
                    List<UUID> playerIds = new ArrayList<>();
                    for (String playerUuid : claimedPlayers) {
                        playerIds.add(UUID.fromString(playerUuid));
                    }
                    envelope.restoreClaims(playerIds, claimedAmounts, claimTimes);
                    // 恢复领取IP记录（与领取顺序对齐），并统一标准化写法
                    List<String> claimedIps = envSection.getStringList("claimedIps");
                    if (!claimedIps.isEmpty()) {
                        List<String> normalizedIps = new ArrayList<>();
                        for (String savedIp : claimedIps) {
                            normalizedIps.add(normalizeIp(savedIp));
                        }
                        envelope.restoreClaimIps(normalizedIps);
                    }
                } else {
                    // 兼容旧版存档：只有领取玩家列表
                    for (String playerUuid : claimedPlayers) {
                        envelope.claim(UUID.fromString(playerUuid), null);
                    }
                }

                // 历史红包（含已过期、已领完）全部加载，仅进行中的红包创建BossBar
                envelopes.put(id, envelope);
                shortIdMap.put(envelope.getShortId(), envelope);
                if (numericId > maxId) {
                    maxId = numericId;
                }
                if (!envelope.isFullyClaimed() && !envelope.isExpired()) {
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

            // 保存所有红包（含历史），记录每个玩家的领取金额与时间
            for (Map.Entry<UUID, RedEnvelope> entry : envelopes.entrySet()) {
                RedEnvelope envelope = entry.getValue();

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
                List<Double> claimedAmounts = new ArrayList<>();
                List<Long> claimTimes = new ArrayList<>();
                for (RedEnvelope.ClaimRecord record : envelope.getClaimRecords()) {
                    claimedPlayers.add(record.getPlayerId().toString());
                    claimedAmounts.add(record.getAmount());
                    claimTimes.add(record.getTime());
                }
                envSection.set("claimedPlayers", claimedPlayers);
                envSection.set("claimedAmounts", claimedAmounts);
                envSection.set("claimTimes", claimTimes);
                // 保存领取IP记录（与领取顺序对齐，未记录的用空字符串占位）
                List<String> claimedIps = new ArrayList<>();
                for (String ip : envelope.getClaimIpList()) {
                    claimedIps.add(ip != null ? ip : "");
                }
                envSection.set("claimedIps", claimedIps);
            }

            config.save(dataFile);
        } catch (IOException e) {
            plugin.getLogger().severe("保存红包数据失败: " + e.getMessage());
        }
    }

    // ==================== 待确认发放 ====================

    /**
     * 待确认的含税红包发放信息
     */
    public static class PendingCreation {
        public final String name;
        public final double amount;
        public final int count;
        public final RedEnvelope.Type type;
        public final double fee;
        public final double tax;
        public final double totalCost;
        public final long createdTime;

        public PendingCreation(String name, double amount, int count, RedEnvelope.Type type,
                               double fee, double tax, double totalCost) {
            this.name = name;
            this.amount = amount;
            this.count = count;
            this.type = type;
            this.fee = fee;
            this.tax = tax;
            this.totalCost = totalCost;
            this.createdTime = System.currentTimeMillis();
        }

        public boolean isExpired() {
            return System.currentTimeMillis() - createdTime > PENDING_CONFIRM_TIMEOUT;
        }
    }

    // ==================== ClaimResult ====================

    public static class ClaimResult {

        public enum FailReason {
            NOT_FOUND,
            ALREADY_CLAIMED,
            IP_CLAIMED,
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
