package com.shiyuan.syextract.gui;

import com.shiyuan.syextract.SyExtractPlugin;
import com.shiyuan.syextract.model.RedEnvelope;
import com.shiyuan.syextract.util.MessageUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.text.SimpleDateFormat;
import java.util.*;

/**
 * 管理员红包管理面板
 * - 列出所有未领完的红包
 * - 点击红包可删除（含确认步骤）
 */
public class AdminGUIManager implements Listener {

    private final SyExtractPlugin plugin;
    private final Map<UUID, Map<Integer, UUID>> playerSlotMaps;
    private final Map<UUID, UUID> pendingDeleteMap;  // 玩家 -> 待删除的红包ID
    private final Map<UUID, Inventory> openInventories;
    private static final SimpleDateFormat DATE_FORMAT = new SimpleDateFormat("yyyy-MM-dd HH:mm");
    private static final int ITEMS_PER_PAGE = 45;
    private static final int SLOT_PREVIOUS_PAGE = 45;
    private static final int SLOT_INFO = 49;
    private static final int SLOT_NEXT_PAGE = 53;
    private static final int SLOT_CONFIRM_DELETE = 22;

    public AdminGUIManager(SyExtractPlugin plugin) {
        this.plugin = plugin;
        this.playerSlotMaps = new HashMap<>();
        this.pendingDeleteMap = new HashMap<>();
        this.openInventories = new HashMap<>();
    }

    public void openAdminGUI(Player player) {
        openAdminGUI(player, 0);
    }

    public void openAdminGUI(Player player, int page) {
        List<RedEnvelope> envelopes = plugin.getRedEnvelopeManager().getAvailableEnvelopes();

        int totalPages = Math.max(1, (int) Math.ceil((double) envelopes.size() / ITEMS_PER_PAGE));
        if (page < 0) page = 0;
        if (page >= totalPages) page = totalPages - 1;

        String title = MessageUtil.colorize(MessageUtil.getRawMessage("admin.gui-title", "&c&l红包管理面板"));
        title += " &7(" + (page + 1) + "/" + totalPages + ")";

        Inventory inventory = Bukkit.createInventory(null, 54, title);

        Map<Integer, UUID> slotMap = new HashMap<>();
        playerSlotMaps.put(player.getUniqueId(), slotMap);

        if (!envelopes.isEmpty()) {
            int startIndex = page * ITEMS_PER_PAGE;
            int endIndex = Math.min(startIndex + ITEMS_PER_PAGE, envelopes.size());
            for (int i = startIndex; i < endIndex; i++) {
                RedEnvelope envelope = envelopes.get(i);
                ItemStack item = createEnvelopeAdminItem(envelope);
                int slot = i - startIndex;
                inventory.setItem(slot, item);
                slotMap.put(slot, envelope.getId());
            }
        } else {
            inventory.setItem(22, createEmptyItem());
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

        inventory.setItem(SLOT_INFO, createInfoItem(envelopes.size()));

        for (int i = 45; i < 54; i++) {
            if (inventory.getItem(i) == null) {
                inventory.setItem(i, createGlassPane());
            }
        }

        // 清除待删除状态
        pendingDeleteMap.remove(player.getUniqueId());
        openInventories.put(player.getUniqueId(), inventory);
        player.openInventory(inventory);
    }

    private ItemStack createEnvelopeAdminItem(RedEnvelope envelope) {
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

        String nameTemplate = MessageUtil.getRawMessage("admin.envelope-name", "&6&l{sender} &e的红包 &7- &c{type}");
        String typeText = envelope.isNormal()
            ? MessageUtil.getRawMessage("gui.type-normal", "&b普通")
            : MessageUtil.getRawMessage("gui.type-lucky", "&b拼手气");
        String name = nameTemplate
            .replace("{sender}", envelope.getSenderName())
            .replace("{type}", typeText);
        meta.setDisplayName(MessageUtil.colorize(name));

        List<String> lore = new ArrayList<>();
        lore.add(MessageUtil.colorize("&7红包名称: &f" + envelope.getName()));
        lore.add(MessageUtil.colorize("&7红包ID: &e" + envelope.getShortId()));
        lore.add(MessageUtil.colorize("&7总金额: &a" + String.format("%.2f", envelope.getTotalAmount())));
        lore.add(MessageUtil.colorize("&7总数量: &e" + envelope.getTotalCount()));
        lore.add(MessageUtil.colorize("&7剩余数量: &b" + envelope.getRemainingCount()));
        lore.add(MessageUtil.colorize("&7过期时间: &c" + DATE_FORMAT.format(new Date(envelope.getExpireTime()))));
        lore.add(MessageUtil.colorize(""));
        lore.add(MessageUtil.colorize("&c&l点击删除此红包"));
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
        meta.setDisplayName(MessageUtil.colorize(MessageUtil.getRawMessage("admin.info-name", "&6&l管理信息")));
        List<String> lore = new ArrayList<>();
        String loreText = MessageUtil.getRawMessage("admin.info-lore", "&7当前红包总数: &e{count}").replace("{count}", String.valueOf(total));
        lore.add(MessageUtil.colorize(loreText));
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createEmptyItem() {
        ItemStack item = new ItemStack(Material.BARRIER);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(MessageUtil.colorize(MessageUtil.getRawMessage("admin.empty-title", "&c&l暂无红包")));
        List<String> lore = new ArrayList<>();
        lore.add(MessageUtil.colorize("&7当前没有需要管理的红包"));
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

    /**
     * 创建确认删除按钮
     */
    private ItemStack createConfirmDeleteItem(RedEnvelope envelope) {
        ItemStack item = new ItemStack(Material.TNT);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(MessageUtil.colorize(MessageUtil.getRawMessage("admin.confirm-delete-name", "&c&l确认删除红包")));
        List<String> lore = new ArrayList<>();
        lore.add(MessageUtil.colorize("&7即将删除红包: &f" + envelope.getName()));
        lore.add(MessageUtil.colorize("&7红包ID: &e" + envelope.getShortId()));
        lore.add(MessageUtil.colorize("&7发放者: &6" + envelope.getSenderName()));
        lore.add(MessageUtil.colorize(""));
        lore.add(MessageUtil.colorize("&c&l再次点击此按钮确认删除"));
        lore.add(MessageUtil.colorize("&7点击其他红包可切换删除目标"));
        meta.setLore(lore);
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

        // 翻页按钮
        if (slot == SLOT_PREVIOUS_PAGE) {
            // 简化处理：重新打开第一页（实际可扩展分页状态）
            return;
        }
        if (slot == SLOT_NEXT_PAGE) {
            return;
        }

        // 确认删除按钮（槽位22在确认状态下显示）
        UUID pendingId = pendingDeleteMap.get(player.getUniqueId());
        if (slot == SLOT_CONFIRM_DELETE && pendingId != null) {
            // 执行删除
            RedEnvelope envelope = plugin.getRedEnvelopeManager().getEnvelope(pendingId);
            if (envelope == null) {
                player.sendMessage(MessageUtil.getMessage("admin.already-deleted"));
                pendingDeleteMap.remove(player.getUniqueId());
                openAdminGUI(player);
                return;
            }

            String envName = envelope.getName();
            String envId = envelope.getShortId();
            String senderName = envelope.getSenderName();

            boolean success = plugin.getRedEnvelopeManager().deleteEnvelope(envelope.getId(), player.getName());
            if (success) {
                player.sendMessage(MessageUtil.getMessage("admin.delete-success",
                    Map.of("name", envName, "id", envId, "sender", senderName)));
            } else {
                player.sendMessage(MessageUtil.getMessage("admin.delete-fail",
                    Map.of("name", envName, "id", envId)));
            }
            pendingDeleteMap.remove(player.getUniqueId());
            player.closeInventory();
            Bukkit.getScheduler().runTaskLater(plugin, () -> openAdminGUI(player), 2L);
            return;
        }

        // 点击红包项
        Map<Integer, UUID> slotMap = playerSlotMaps.get(player.getUniqueId());
        if (slotMap == null) {
            return;
        }

        UUID envelopeId = slotMap.get(slot);
        if (envelopeId == null) {
            return;
        }

        RedEnvelope envelope = plugin.getRedEnvelopeManager().getEnvelope(envelopeId);
        if (envelope == null) {
            player.sendMessage(MessageUtil.getMessage("admin.already-deleted"));
            player.closeInventory();
            Bukkit.getScheduler().runTaskLater(plugin, () -> openAdminGUI(player), 2L);
            return;
        }

        // 设置待删除状态，重新打开GUI显示确认按钮
        pendingDeleteMap.put(player.getUniqueId(), envelopeId);
        openAdminGUIWithConfirm(player, envelope);
    }

    /**
     * 打开带有确认删除按钮的GUI
     */
    private void openAdminGUIWithConfirm(Player player, RedEnvelope pendingEnvelope) {
        List<RedEnvelope> envelopes = plugin.getRedEnvelopeManager().getAvailableEnvelopes();
        String title = MessageUtil.colorize(MessageUtil.getRawMessage("admin.gui-title", "&c&l红包管理面板"));
        title += " &c&l[删除模式]";

        Inventory inventory = Bukkit.createInventory(null, 54, title);

        Map<Integer, UUID> slotMap = new HashMap<>();
        playerSlotMaps.put(player.getUniqueId(), slotMap);

        int maxShow = Math.min(envelopes.size(), ITEMS_PER_PAGE);
        for (int i = 0; i < maxShow; i++) {
            RedEnvelope envelope = envelopes.get(i);
            ItemStack item = createEnvelopeAdminItem(envelope);
            int slot = i;
            // 在确认模式下，被选中的红包高亮显示
            if (envelope.getId().equals(pendingEnvelope.getId())) {
                item = createSelectedEnvelopeItem(envelope);
            }
            // 跳过槽位22（保留给确认按钮）
            if (slot >= SLOT_CONFIRM_DELETE) slot++;
            inventory.setItem(slot, item);
            slotMap.put(slot, envelope.getId());
        }

        // 确认删除按钮
        inventory.setItem(SLOT_CONFIRM_DELETE, createConfirmDeleteItem(pendingEnvelope));
        inventory.setItem(SLOT_INFO, createInfoItem(envelopes.size()));

        for (int i = 45; i < 54; i++) {
            if (inventory.getItem(i) == null) {
                inventory.setItem(i, createGlassPane());
            }
        }

        openInventories.put(player.getUniqueId(), inventory);
        player.openInventory(inventory);
    }

    /**
     * 被选中的红包项（高亮显示）
     */
    private ItemStack createSelectedEnvelopeItem(RedEnvelope envelope) {
        ItemStack item = new ItemStack(Material.REDSTONE_BLOCK);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(MessageUtil.colorize("&c&l[已选中] &6" + envelope.getName()));
        List<String> lore = new ArrayList<>();
        lore.add(MessageUtil.colorize("&7红包ID: &e" + envelope.getShortId()));
        lore.add(MessageUtil.colorize("&7发放者: &6" + envelope.getSenderName()));
        lore.add(MessageUtil.colorize(""));
        lore.add(MessageUtil.colorize("&c&l已选中，点击下方TNT确认删除"));
        lore.add(MessageUtil.colorize("&7点击其他红包切换删除目标"));
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }

        Inventory openInv = openInventories.get(player.getUniqueId());
        if (openInv != null && event.getInventory().equals(openInv)) {
            openInventories.remove(player.getUniqueId());
            playerSlotMaps.remove(player.getUniqueId());
            pendingDeleteMap.remove(player.getUniqueId());
        }
    }
}
