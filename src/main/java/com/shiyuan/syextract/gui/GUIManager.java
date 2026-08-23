package com.shiyuan.syextract.gui;

import com.shiyuan.syextract.SyExtractPlugin;
import com.shiyuan.syextract.manager.RedEnvelopeManager;
import com.shiyuan.syextract.model.RedEnvelope;
import com.shiyuan.syextract.util.MessageUtil;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.text.SimpleDateFormat;
import java.util.*;

public class GUIManager implements Listener {

    private final SyExtractPlugin plugin;
    private final Map<UUID, Integer> playerPages;
    private final Map<UUID, Inventory> openInventories;
    private final Map<UUID, Map<Integer, UUID>> playerInventoryMaps;
    private final Map<UUID, CreateSession> createSessions;
    private final Set<UUID> openSettingsGuis;

    private static final int ITEMS_PER_PAGE = 45;
    private static final int SLOT_PREVIOUS_PAGE = 45;
    private static final int SLOT_CREATE_LUCKY_BUTTON = 47;
    private static final int SLOT_CREATE_NORMAL_BUTTON = 48;
    private static final int SLOT_INFO = 49;
    private static final int SLOT_SETTINGS_BUTTON = 50;
    private static final int SLOT_NEXT_PAGE = 53;
    private static final SimpleDateFormat DATE_FORMAT = new SimpleDateFormat("yyyy-MM-dd HH:mm");

    private static final int SETTINGS_SLOT_BOSSBAR = 11;
    private static final int SETTINGS_SLOT_LOGIN_REMINDER = 15;
    private static final int SETTINGS_SLOT_BACK = 22;

    public GUIManager(SyExtractPlugin plugin) {
        this.plugin = plugin;
        this.playerPages = new HashMap<>();
        this.openInventories = new HashMap<>();
        this.playerInventoryMaps = new HashMap<>();
        this.createSessions = new HashMap<>();
        this.openSettingsGuis = new HashSet<>();
    }

    public void openGUI(Player player) {
        openGUI(player, 0);
    }

    public void openGUI(Player player, int page) {
        List<RedEnvelope> availableEnvelopes = plugin.getRedEnvelopeManager().getAvailableEnvelopesForPlayer(player);

        int totalPages = Math.max(1, (int) Math.ceil((double) availableEnvelopes.size() / ITEMS_PER_PAGE));
        if (page < 0) page = 0;
        if (page >= totalPages) page = totalPages - 1;

        String title = MessageUtil.colorize(MessageUtil.getRawMessage("gui.title", "&c&l红包大厅"));
        if (totalPages > 1 || availableEnvelopes.isEmpty()) {
            title += " &7(" + (page + 1) + "/" + totalPages + ")";
        }

        Inventory inventory = Bukkit.createInventory(null, 54, title);

        Map<Integer, UUID> slotMap = new HashMap<>();
        playerInventoryMaps.put(player.getUniqueId(), slotMap);

        if (!availableEnvelopes.isEmpty()) {
            int startIndex = page * ITEMS_PER_PAGE;
            int endIndex = Math.min(startIndex + ITEMS_PER_PAGE, availableEnvelopes.size());

            for (int i = startIndex; i < endIndex; i++) {
                RedEnvelope envelope = availableEnvelopes.get(i);
                ItemStack item = createEnvelopeItem(envelope);
                int slot = i - startIndex;
                inventory.setItem(slot, item);
                slotMap.put(slot, envelope.getId());
            }
        }

        if (totalPages > 1) {
            if (page > 0) {
                inventory.setItem(SLOT_PREVIOUS_PAGE, createNavigationItem(Material.ARROW,
                    MessageUtil.getRawMessage("gui.previous-page", "&e上一页")));
            }
            if (page < totalPages - 1) {
                inventory.setItem(SLOT_NEXT_PAGE, createNavigationItem(Material.ARROW,
                    MessageUtil.getRawMessage("gui.next-page", "&e下一页")));
            }
        }

        inventory.setItem(SLOT_INFO, createInfoItem(availableEnvelopes.size()));
        inventory.setItem(SLOT_CREATE_LUCKY_BUTTON, createCreateLuckyButtonItem());
        inventory.setItem(SLOT_CREATE_NORMAL_BUTTON, createCreateNormalButtonItem());
        inventory.setItem(SLOT_SETTINGS_BUTTON, createSettingsButtonItem());

        if (availableEnvelopes.isEmpty()) {
            inventory.setItem(22, createEmptyItem());
        }

        for (int i = 45; i < 54; i++) {
            if (inventory.getItem(i) == null) {
                inventory.setItem(i, createGlassPane());
            }
        }

        playerPages.put(player.getUniqueId(), page);
        openInventories.put(player.getUniqueId(), inventory);
        player.openInventory(inventory);
    }

    public void openSettingsGUI(Player player) {
        String title = MessageUtil.colorize(MessageUtil.getRawMessage("gui.settings-title", "&6&l玩家设置"));
        Inventory inventory = Bukkit.createInventory(null, 27, title);

        UUID playerId = player.getUniqueId();
        boolean showBossBar = plugin.getPlayerSettingsManager().isShowBossBar(playerId);
        boolean loginReminder = plugin.getPlayerSettingsManager().isLoginReminder(playerId);

        inventory.setItem(SETTINGS_SLOT_BOSSBAR, createSettingToggleItem(
            Material.DRAGON_HEAD,
            MessageUtil.getRawMessage("gui.setting-bossbar-name", "&6&l红包进度条"),
            showBossBar,
            MessageUtil.getRawMessage("gui.setting-bossbar-lore", "&7是否显示屏幕顶部的红包领取进度条")
        ));

        inventory.setItem(SETTINGS_SLOT_LOGIN_REMINDER, createSettingToggleItem(
            Material.BELL,
            MessageUtil.getRawMessage("gui.setting-login-reminder-name", "&6&l登录红包提示"),
            loginReminder,
            MessageUtil.getRawMessage("gui.setting-login-reminder-lore", "&7登录时是否提示尚未领取的红包")
        ));

        inventory.setItem(SETTINGS_SLOT_BACK, createNavigationItem(Material.ARROW,
            MessageUtil.getRawMessage("gui.back", "&e返回红包大厅")));

        for (int i = 0; i < 27; i++) {
            if (inventory.getItem(i) == null) {
                inventory.setItem(i, createGlassPane());
            }
        }

        openSettingsGuis.add(playerId);
        openInventories.put(playerId, inventory);
        player.openInventory(inventory);
    }

    private ItemStack createEnvelopeItem(RedEnvelope envelope) {
        Material material;
        if (envelope.isNormal()) {
            material = Material.matchMaterial(plugin.getConfig().getString("gui.normal-item-material", "GOLD_INGOT"));
            if (material == null) material = Material.GOLD_INGOT;
        } else {
            String materialName = plugin.getConfig().getString("gui.item-material", "SUNFLOWER");
            material = Material.matchMaterial(materialName);
            if (material == null) material = Material.SUNFLOWER;
        }

        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();

        String nameTemplate;
        if (envelope.isNormal()) {
            nameTemplate = MessageUtil.getRawMessage("gui.envelope-name-normal", "&6&l{sender} &e的普通红包");
        } else {
            nameTemplate = MessageUtil.getRawMessage("gui.envelope-name", "&6&l{sender} &e的拼手气红包");
        }
        String name = nameTemplate.replace("{sender}", envelope.getSenderName());
        meta.setDisplayName(MessageUtil.colorize(name));

        List<String> lore = new ArrayList<>();
        List<String> loreTemplate = MessageUtil.getRawMessageList("gui.envelope-lore");

        if (loreTemplate.isEmpty()) {
            lore.add(MessageUtil.colorize("&7红包名称: &f" + envelope.getName()));
            lore.add(MessageUtil.colorize("&7红包ID: &e" + envelope.getShortId()));
            lore.add(MessageUtil.colorize("&7红包类型: &b" + (envelope.isNormal() ? "普通红包" : "拼手气红包")));
            lore.add(MessageUtil.colorize("&7总金额: &a" + String.format("%.2f", envelope.getTotalAmount())));
            lore.add(MessageUtil.colorize("&7总数量: &e" + envelope.getTotalCount()));
            lore.add(MessageUtil.colorize("&7剩余数量: &b" + envelope.getRemainingCount()));
            lore.add(MessageUtil.colorize("&7过期时间: &c" + DATE_FORMAT.format(new Date(envelope.getExpireTime()))));
            lore.add(MessageUtil.colorize(""));
            lore.add(MessageUtil.colorize("&e点击领取红包!"));
        } else {
            String typeText = envelope.isNormal()
                ? MessageUtil.getRawMessage("gui.type-normal", "&b普通红包")
                : MessageUtil.getRawMessage("gui.type-lucky", "&b拼手气红包");
            for (String line : loreTemplate) {
                lore.add(MessageUtil.colorize(line
                        .replace("{name}", envelope.getName())
                        .replace("{id}", envelope.getShortId())
                        .replace("{type}", typeText)
                        .replace("{amount}", String.format("%.2f", envelope.getTotalAmount()))
                        .replace("{count}", String.valueOf(envelope.getTotalCount()))
                        .replace("{remaining}", String.valueOf(envelope.getRemainingCount()))
                        .replace("{expire}", DATE_FORMAT.format(new Date(envelope.getExpireTime())))));
            }
        }

        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createNavigationItem(Material material, String name) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(MessageUtil.colorize(name));
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createInfoItem(int total) {
        ItemStack item = new ItemStack(Material.BOOK);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(MessageUtil.colorize(MessageUtil.getRawMessage("gui.info-name", "&6&l红包信息")));
        List<String> lore = new ArrayList<>();
        String loreText = MessageUtil.getRawMessage("gui.info-lore", "&7可领取红包数: &e{count}").replace("{count}", String.valueOf(total));
        lore.add(MessageUtil.colorize(loreText));
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createCreateLuckyButtonItem() {
        ItemStack item = new ItemStack(Material.NETHER_STAR);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(MessageUtil.colorize(MessageUtil.getRawMessage("gui.create-lucky-name", "&a&l发拼手气红包")));
        List<String> lore = new ArrayList<>();
        List<String> loreTemplate = MessageUtil.getRawMessageList("gui.create-lucky-lore");
        if (loreTemplate.isEmpty()) {
            lore.add(MessageUtil.colorize("&e点击创建拼手气红包!"));
            lore.add(MessageUtil.colorize("&7金额随机分配，拼手气!"));
        } else {
            for (String line : loreTemplate) {
                lore.add(MessageUtil.colorize(line));
            }
        }
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createCreateNormalButtonItem() {
        ItemStack item = new ItemStack(Material.GOLD_INGOT);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(MessageUtil.colorize(MessageUtil.getRawMessage("gui.create-normal-name", "&a&l发普通红包")));
        List<String> lore = new ArrayList<>();
        List<String> loreTemplate = MessageUtil.getRawMessageList("gui.create-normal-lore");
        if (loreTemplate.isEmpty()) {
            lore.add(MessageUtil.colorize("&e点击创建普通红包!"));
            lore.add(MessageUtil.colorize("&7金额平均分配，人人一样!"));
        } else {
            for (String line : loreTemplate) {
                lore.add(MessageUtil.colorize(line));
            }
        }
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createSettingsButtonItem() {
        ItemStack item = new ItemStack(Material.REDSTONE);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(MessageUtil.colorize(MessageUtil.getRawMessage("gui.settings-name", "&c&l设置")));
        List<String> lore = new ArrayList<>();
        List<String> loreTemplate = MessageUtil.getRawMessageList("gui.settings-lore");
        if (loreTemplate.isEmpty()) {
            lore.add(MessageUtil.colorize("&e点击打开个人设置!"));
            lore.add(MessageUtil.colorize("&7- 进度条显示"));
            lore.add(MessageUtil.colorize("&7- 登录红包提示"));
        } else {
            for (String line : loreTemplate) {
                lore.add(MessageUtil.colorize(line));
            }
        }
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createSettingToggleItem(Material material, String name, boolean enabled, String description) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(MessageUtil.colorize(name));
        List<String> lore = new ArrayList<>();
        lore.add(MessageUtil.colorize(description));
        lore.add(MessageUtil.colorize(""));
        String statusKey = enabled ? "gui.setting-enabled" : "gui.setting-disabled";
        String statusDefault = enabled ? "&a当前: 已开启" : "&c当前: 已关闭";
        lore.add(MessageUtil.colorize(MessageUtil.getRawMessage(statusKey, statusDefault)));
        lore.add(MessageUtil.colorize(""));
        lore.add(MessageUtil.colorize(MessageUtil.getRawMessage("gui.setting-click-toggle", "&e点击切换")));
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createEmptyItem() {
        ItemStack item = new ItemStack(Material.BARRIER);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(MessageUtil.colorize(MessageUtil.getRawMessage("gui.empty-title", "&c&l暂无红包")));
        List<String> lore = new ArrayList<>();
        List<String> emptyLore = MessageUtil.getRawMessageList("gui.empty-lore");
        if (emptyLore.isEmpty()) {
            lore.add(MessageUtil.colorize("&7当前没有可领取的红包"));
            lore.add(MessageUtil.colorize("&7请稍后再来查看!"));
        } else {
            for (String line : emptyLore) {
                lore.add(MessageUtil.colorize(line));
            }
        }
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createGlassPane() {
        ItemStack item = new ItemStack(Material.BLACK_STAINED_GLASS_PANE);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(" ");
        item.setItemMeta(meta);
        return item;
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }

        Inventory openInv = openInventories.get(player.getUniqueId());
        if (openInv == null || !event.getInventory().equals(openInv)) {
            return;
        }

        event.setCancelled(true);

        int slot = event.getRawSlot();
        if (slot < 0 || slot >= openInv.getSize()) {
            return;
        }

        if (openSettingsGuis.contains(player.getUniqueId())) {
            handleSettingsClick(player, slot);
            return;
        }

        if (slot >= 54) {
            return;
        }

        int currentPage = playerPages.getOrDefault(player.getUniqueId(), 0);

        if (slot == SLOT_PREVIOUS_PAGE && currentPage > 0) {
            openGUI(player, currentPage - 1);
            return;
        }

        if (slot == SLOT_NEXT_PAGE) {
            openGUI(player, currentPage + 1);
            return;
        }

        if (slot == SLOT_CREATE_LUCKY_BUTTON) {
            startCreateSession(player, RedEnvelope.Type.LUCKY);
            return;
        }

        if (slot == SLOT_CREATE_NORMAL_BUTTON) {
            startCreateSession(player, RedEnvelope.Type.NORMAL);
            return;
        }

        if (slot == SLOT_SETTINGS_BUTTON) {
            openSettingsGUI(player);
            return;
        }

        if (slot >= 45) {
            return;
        }

        Map<Integer, UUID> slotMap = playerInventoryMaps.get(player.getUniqueId());
        if (slotMap == null) {
            return;
        }

        UUID envelopeId = slotMap.get(slot);
        if (envelopeId == null) {
            return;
        }

        RedEnvelopeManager.ClaimResult result = plugin.getRedEnvelopeManager().claimEnvelope(envelopeId, player);

        if (result.isSuccess()) {
            sendClaimSuccessMessage(player, result);
            player.closeInventory();
            Bukkit.getScheduler().runTaskLater(plugin, () -> openGUI(player, currentPage), 2L);
        } else {
            String errorMsg;
            switch (result.getFailReason()) {
                case ALREADY_CLAIMED -> errorMsg = MessageUtil.getMessage("error.already-claimed");
                case IP_CLAIMED -> errorMsg = MessageUtil.getMessage("error.ip-claimed");
                case EXPIRED, FULLY_CLAIMED -> errorMsg = MessageUtil.getMessage("error.envelope-not-found");
                default -> errorMsg = MessageUtil.getMessage("error.envelope-not-found");
            }
            player.sendMessage(errorMsg);
            plugin.getLogger().info(String.format("玩家 %s 领取红包失败，原因: %s",
                player.getName(), result.getFailReason()));
            player.closeInventory();
        }
    }

    private void handleSettingsClick(Player player, int slot) {
        UUID playerId = player.getUniqueId();

        if (slot == SETTINGS_SLOT_BOSSBAR) {
            boolean current = plugin.getPlayerSettingsManager().isShowBossBar(playerId);
            plugin.getPlayerSettingsManager().setShowBossBar(playerId, !current);
            plugin.getLogger().info(String.format("玩家 %s 切换 BossBar 显示设置: %s -> %s",
                player.getName(), current, !current));
            plugin.getRedEnvelopeManager().refreshBossBarsForPlayer(playerId);
            String msgKey = !current ? "info.setting-enabled" : "info.setting-disabled";
            player.sendMessage(MessageUtil.getMessage(msgKey));
            openSettingsGUI(player);
            return;
        }

        if (slot == SETTINGS_SLOT_LOGIN_REMINDER) {
            boolean current = plugin.getPlayerSettingsManager().isLoginReminder(playerId);
            plugin.getPlayerSettingsManager().setLoginReminder(playerId, !current);
            plugin.getLogger().info(String.format("玩家 %s 切换登录提示设置: %s -> %s",
                player.getName(), current, !current));
            String msgKey = !current ? "info.setting-enabled" : "info.setting-disabled";
            player.sendMessage(MessageUtil.getMessage(msgKey));
            openSettingsGUI(player);
            return;
        }

        if (slot == SETTINGS_SLOT_BACK) {
            openGUI(player);
            return;
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }

        Inventory openInv = openInventories.get(player.getUniqueId());
        if (openInv != null && event.getInventory().equals(openInv)) {
            openInventories.remove(player.getUniqueId());
            playerPages.remove(player.getUniqueId());
            playerInventoryMaps.remove(player.getUniqueId());
            openSettingsGuis.remove(player.getUniqueId());
        }
    }

    private void startCreateSession(Player player, RedEnvelope.Type type) {
        if (!player.hasPermission("syextract.create")) {
            player.sendMessage(MessageUtil.getMessage("error.no-permission"));
            return;
        }

        if (!plugin.getBanManager().canCreateEnvelope(player.getUniqueId())) {
            player.sendMessage(MessageUtil.getMessage("error.banned-create",
                Map.of("expire", formatTime(plugin.getBanManager().getBan(player.getUniqueId()).getExpireTime()))));
            return;
        }

        // 修复：先登记会话，再延迟关闭背包。
        // 直接在点击事件里 closeInventory() 可能中断事件处理，导致会话未登记，
        // 之后玩家在聊天框输入的内容不会被捕获（表现为无法通过GUI按钮创建红包）。
        CreateSession session = new CreateSession();
        session.type = type;
        createSessions.put(player.getUniqueId(), session);

        Bukkit.getScheduler().runTask(plugin, () -> player.closeInventory());

        if (type == RedEnvelope.Type.NORMAL) {
            player.sendMessage(MessageUtil.getMessage("input.create-name-normal"));
        } else {
            player.sendMessage(MessageUtil.getMessage("input.create-name"));
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPlayerChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        CreateSession session = createSessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }

        event.setCancelled(true);

        String message = PlainTextComponentSerializer.plainText().serialize(event.message()).trim();

        if (message.equalsIgnoreCase("cancel") || message.equalsIgnoreCase("取消")) {
            createSessions.remove(player.getUniqueId());
            player.sendMessage(MessageUtil.getMessage("input.cancelled"));
            return;
        }

        int step = session.step;
        Bukkit.getScheduler().runTask(plugin, () -> processCreateInput(player, session, message, step));
    }

    private void processCreateInput(Player player, CreateSession session, String input, int step) {
        switch (step) {
            case 0 -> {
                session.name = input;
                session.step = 1;
                player.sendMessage(MessageUtil.getMessage("input.create-amount"));
            }
            case 1 -> {
                double amount;
                try {
                    amount = Double.parseDouble(input);
                    if (amount <= 0) {
                        createSessions.remove(player.getUniqueId());
                        player.sendMessage(MessageUtil.getMessage("input.invalid-amount"));
                        return;
                    }
                } catch (NumberFormatException e) {
                    createSessions.remove(player.getUniqueId());
                    player.sendMessage(MessageUtil.getMessage("input.invalid-amount"));
                    return;
                }

                double minAmount = plugin.getConfig().getDouble("red-envelope.min-amount", 1.0);
                if (amount < minAmount) {
                    createSessions.remove(player.getUniqueId());
                    player.sendMessage(MessageUtil.getMessage("error.invalid-amount"));
                    return;
                }

                session.amount = amount;
                session.step = 2;
                player.sendMessage(MessageUtil.getMessage("input.create-count"));
            }
            case 2 -> {
                int count;
                try {
                    count = Integer.parseInt(input);
                } catch (NumberFormatException e) {
                    createSessions.remove(player.getUniqueId());
                    player.sendMessage(MessageUtil.getMessage("input.invalid-count"));
                    return;
                }

                int minCount = plugin.getConfig().getInt("red-envelope.min-count", 1);
                int maxCount = plugin.getConfig().getInt("red-envelope.max-count", 100);
                if (count < minCount || count > maxCount) {
                    createSessions.remove(player.getUniqueId());
                    player.sendMessage(MessageUtil.getMessage("error.invalid-count",
                        Map.of("min", String.valueOf(minCount), "max", String.valueOf(maxCount))));
                    return;
                }

                createSessions.remove(player.getUniqueId());
                executeCreate(player, session.name, session.amount, count, session.type);
            }
        }
    }

    private void executeCreate(Player player, String name, double amount, int count, RedEnvelope.Type type) {
        double fee = calculateFee(amount);
        double tax = plugin.getRedEnvelopeManager().calculateCreateTax(amount);
        double totalCost = amount + fee + tax;

        RedEnvelopeManager.PendingCreation pending = new RedEnvelopeManager.PendingCreation(
            name, amount, count, type, fee, tax, totalCost);

        // 金额达到收税标准时，先在聊天区弹出确认框，玩家确认后才扣费发放
        if (tax > 0) {
            plugin.getRedEnvelopeManager().addPendingCreation(player.getUniqueId(), pending);
            plugin.getRedEnvelopeManager().sendTaxConfirmMessage(player, pending);
            return;
        }

        RedEnvelope envelope = plugin.getRedEnvelopeManager().finalizeCreation(player, pending);
        if (envelope == null) {
            player.sendMessage(MessageUtil.getMessage("error.insufficient-balance",
                Map.of("amount", String.format("%.2f", totalCost))));
            return;
        }

        plugin.getRedEnvelopeManager().sendCreateSuccessMessage(player, envelope, amount, fee, totalCost, type);
    }

    private double calculateFee(double amount) {
        if (!plugin.getConfig().getBoolean("fee.enabled", true)) {
            return 0;
        }

        double percentage = plugin.getConfig().getDouble("fee.percentage", 0.05);
        double minFee = plugin.getConfig().getDouble("fee.min-fee", 1.0);

        double fee = amount * percentage;
        fee = Math.round(fee * 100.0) / 100.0;

        return Math.max(fee, minFee);
    }

    private void sendClaimSuccessMessage(Player player, RedEnvelopeManager.ClaimResult result) {
        if (result.hasTax()) {
            double taxRate = plugin.getConfig().getDouble("tax.percentage", 0.02) * 100;
            String currencyName = plugin.getEconomyManager().getCurrencyName();
            player.sendMessage(MessageUtil.getMessage("success.claim-with-tax",
                Map.of("sender", result.getSenderName(),
                       "amount", String.format("%.2f", result.getNetAmount()),
                       "taxAmount", String.format("%.2f", result.getTaxAmount()),
                       "taxRate", String.format("%.0f", taxRate),
                       "currency", currencyName)));
        } else {
            String currencyName = plugin.getEconomyManager().getCurrencyName();
            player.sendMessage(MessageUtil.getMessage("success.claim",
                Map.of("sender", result.getSenderName(),
                       "amount", String.format("%.2f", result.getNetAmount()),
                       "currency", currencyName)));
        }
    }

    private String formatTime(long timestamp) {
        return DATE_FORMAT.format(new Date(timestamp));
    }

    private static class CreateSession {
        int step = 0;
        String name;
        double amount;
        RedEnvelope.Type type = RedEnvelope.Type.LUCKY;
    }
}
