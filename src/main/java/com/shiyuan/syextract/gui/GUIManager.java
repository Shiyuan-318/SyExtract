package com.shiyuan.syextract.gui;

import com.shiyuan.syextract.SyExtractPlugin;
import com.shiyuan.syextract.manager.RedEnvelopeManager;
import com.shiyuan.syextract.model.RedEnvelope;
import com.shiyuan.syextract.util.MessageUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.text.SimpleDateFormat;
import java.util.*;

public class GUIManager implements Listener {

    private final SyExtractPlugin plugin;
    private final Map<UUID, Integer> playerPages;
    private final Map<UUID, Inventory> openInventories;
    // 修复bug：每个玩家独立的槽位映射，避免多玩家同时打开GUI时冲突
    private final Map<UUID, Map<Integer, UUID>> playerInventoryMaps;
    // 创建红包的聊天输入会话
    private final Map<UUID, CreateSession> createSessions;

    private static final int ITEMS_PER_PAGE = 45;
    private static final int SLOT_PREVIOUS_PAGE = 45;
    private static final int SLOT_CREATE_BUTTON = 48;
    private static final int SLOT_INFO = 49;
    private static final int SLOT_NEXT_PAGE = 53;
    private static final SimpleDateFormat DATE_FORMAT = new SimpleDateFormat("yyyy-MM-dd HH:mm");

    public GUIManager(SyExtractPlugin plugin) {
        this.plugin = plugin;
        this.playerPages = new HashMap<>();
        this.openInventories = new HashMap<>();
        this.playerInventoryMaps = new HashMap<>();
        this.createSessions = new HashMap<>();
    }

    public void openGUI(Player player) {
        openGUI(player, 0);
    }

    public void openGUI(Player player, int page) {
        if (!plugin.getBanManager().canClaimEnvelope(player.getUniqueId())) {
            player.sendMessage(MessageUtil.getMessage("error.banned-claim",
                Map.of("expire", formatTime(plugin.getBanManager().getBan(player.getUniqueId()).getExpireTime()))));
            return;
        }

        List<RedEnvelope> availableEnvelopes = plugin.getRedEnvelopeManager().getAvailableEnvelopesForPlayer(player.getUniqueId());

        int totalPages = Math.max(1, (int) Math.ceil((double) availableEnvelopes.size() / ITEMS_PER_PAGE));
        if (page < 0) page = 0;
        if (page >= totalPages) page = totalPages - 1;

        String title = MessageUtil.colorize(MessageUtil.getRawMessage("gui.title", "&c&l红包大厅"));
        if (totalPages > 1 || availableEnvelopes.isEmpty()) {
            title += " &7(" + (page + 1) + "/" + totalPages + ")";
        }

        Inventory inventory = Bukkit.createInventory(null, 54, title);

        // 为该玩家创建独立的槽位映射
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
        inventory.setItem(SLOT_CREATE_BUTTON, createCreateButtonItem());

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

    private ItemStack createEnvelopeItem(RedEnvelope envelope) {
        String materialName = plugin.getConfig().getString("gui.item-material", "SUNFLOWER");
        Material material = Material.matchMaterial(materialName);
        if (material == null) {
            material = Material.SUNFLOWER;
        }

        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();

        String nameTemplate = MessageUtil.getRawMessage("gui.envelope-name", "&6&l{sender} &e的红包");
        String name = nameTemplate.replace("{sender}", envelope.getSenderName());
        meta.setDisplayName(MessageUtil.colorize(name));

        List<String> lore = new ArrayList<>();
        List<String> loreTemplate = MessageUtil.getRawMessageList("gui.envelope-lore");

        if (loreTemplate.isEmpty()) {
            lore.add(MessageUtil.colorize("&7红包名称: &f" + envelope.getName()));
            lore.add(MessageUtil.colorize("&7红包ID: &e" + envelope.getShortId()));
            lore.add(MessageUtil.colorize("&7总金额: &a" + String.format("%.2f", envelope.getTotalAmount())));
            lore.add(MessageUtil.colorize("&7总数量: &e" + envelope.getTotalCount()));
            lore.add(MessageUtil.colorize("&7剩余数量: &b" + envelope.getRemainingCount()));
            lore.add(MessageUtil.colorize("&7过期时间: &c" + DATE_FORMAT.format(new Date(envelope.getExpireTime()))));
            lore.add(MessageUtil.colorize(""));
            lore.add(MessageUtil.colorize("&e点击领取红包!"));
        } else {
            for (String line : loreTemplate) {
                lore.add(MessageUtil.colorize(line
                        .replace("{name}", envelope.getName())
                        .replace("{id}", envelope.getShortId())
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

    private ItemStack createCreateButtonItem() {
        ItemStack item = new ItemStack(Material.NETHER_STAR);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(MessageUtil.colorize(MessageUtil.getRawMessage("gui.create-name", "&a&l创建红包")));
        List<String> lore = new ArrayList<>();
        List<String> loreTemplate = MessageUtil.getRawMessageList("gui.create-lore");
        if (loreTemplate.isEmpty()) {
            lore.add(MessageUtil.colorize("&e点击创建一个新红包!"));
            lore.add(MessageUtil.colorize("&7需要输入: 名称、金额、个数"));
        } else {
            for (String line : loreTemplate) {
                lore.add(MessageUtil.colorize(line));
            }
        }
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
        if (slot < 0 || slot >= 54) {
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

        // 创建红包按钮
        if (slot == SLOT_CREATE_BUTTON) {
            startCreateSession(player);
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

        RedEnvelopeManager.ClaimResult result = plugin.getRedEnvelopeManager().claimEnvelope(envelopeId, player.getUniqueId());

        if (result.isSuccess()) {
            sendClaimSuccessMessage(player, result);
            player.closeInventory();

            Bukkit.getScheduler().runTaskLater(plugin, () -> openGUI(player, currentPage), 2L);
        } else {
            player.sendMessage(MessageUtil.getMessage("error.envelope-not-found"));
            player.closeInventory();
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
        }
    }

    // ==================== 创建红包聊天输入 ====================

    /**
     * 开始创建红包的聊天输入流程：依次输入名称、金额、个数
     */
    private void startCreateSession(Player player) {
        if (!player.hasPermission("syextract.create")) {
            player.sendMessage(MessageUtil.getMessage("error.no-permission"));
            return;
        }

        if (!plugin.getBanManager().canCreateEnvelope(player.getUniqueId())) {
            player.sendMessage(MessageUtil.getMessage("error.banned-create",
                Map.of("expire", formatTime(plugin.getBanManager().getBan(player.getUniqueId()).getExpireTime()))));
            return;
        }

        player.closeInventory();

        CreateSession session = new CreateSession();
        createSessions.put(player.getUniqueId(), session);

        player.sendMessage(MessageUtil.getMessage("input.create-name"));
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPlayerChat(AsyncPlayerChatEvent event) {
        Player player = event.getPlayer();
        CreateSession session = createSessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }

        // 取消聊天事件，防止消息发送给其他玩家
        event.setCancelled(true);

        String message = event.getMessage().trim();

        // 取消创建
        if (message.equalsIgnoreCase("cancel") || message.equalsIgnoreCase("取消")) {
            createSessions.remove(player.getUniqueId());
            player.sendMessage(MessageUtil.getMessage("input.cancelled"));
            return;
        }

        int step = session.step;

        // 在主线程处理（涉及经济操作）
        Bukkit.getScheduler().runTask(plugin, () -> processCreateInput(player, session, message, step));
    }

    private void processCreateInput(Player player, CreateSession session, String input, int step) {
        switch (step) {
            case 0 -> { // 输入名称
                session.name = input;
                session.step = 1;
                player.sendMessage(MessageUtil.getMessage("input.create-amount"));
            }
            case 1 -> { // 输入金额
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
            case 2 -> { // 输入个数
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
                executeCreate(player, session.name, session.amount, count);
            }
        }
    }

    private void executeCreate(Player player, String name, double amount, int count) {
        double fee = calculateFee(amount);
        double totalCost = amount + fee;

        if (!plugin.getEconomyManager().hasEnough(player.getUniqueId(), totalCost)) {
            player.sendMessage(MessageUtil.getMessage("error.insufficient-balance",
                Map.of("amount", String.format("%.2f", totalCost))));
            return;
        }

        if (!plugin.getEconomyManager().withdraw(player.getUniqueId(), totalCost)) {
            player.sendMessage(MessageUtil.getMessage("error.insufficient-balance",
                Map.of("amount", String.format("%.2f", totalCost))));
            return;
        }

        RedEnvelope envelope = plugin.getRedEnvelopeManager().createEnvelope(
            player.getUniqueId(),
            player.getName(),
            name,
            amount,
            count
        );

        player.sendMessage(MessageUtil.getMessage("success.create",
            Map.of("amount", String.format("%.2f", amount),
                   "fee", String.format("%.2f", fee),
                   "total", String.format("%.2f", totalCost),
                   "id", envelope.getShortId())));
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

    /**
     * 发送领取成功消息（含税收信息）
     */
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

    /**
     * 创建红包的输入会话状态
     */
    private static class CreateSession {
        int step = 0; // 0=名称, 1=金额, 2=个数
        String name;
        double amount;
    }
}
