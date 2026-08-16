package com.shiyuan.syextract.gui;

import com.shiyuan.syextract.SyExtractPlugin;
import com.shiyuan.syextract.model.RedEnvelope;
import com.shiyuan.syextract.util.MessageUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.text.SimpleDateFormat;
import java.util.*;

/**
 * 管理员红包管理面板
 * - 显示全部红包历史（含已领完、已过期）
 * - 底部按钮：筛选（全部/未领取完/已领取完）、排序方式（时间/金额/个数）、排序方向（正序/反序）、翻页
 * - 鼠标悬停红包显示时间、金额、个数等详情
 * - 点击红包进入领取情况页（每人的领取金额与时间，支持翻页和返回）
 * - 领取情况页内可通过TNT按钮删除红包（二次确认）
 */
public class AdminGUIManager implements Listener {

    private enum FilterMode {
        ALL, ACTIVE, COMPLETED
    }

    private enum SortField {
        TIME, AMOUNT, COUNT
    }

    private static class ViewState {
        FilterMode filter = FilterMode.ALL;
        SortField sortField = SortField.TIME;
        boolean sortAsc = false; // 默认按时间倒序（最新在前）
        int page = 0;
    }

    private static class DetailState {
        final UUID envelopeId;
        int page = 0;

        DetailState(UUID envelopeId) {
            this.envelopeId = envelopeId;
        }
    }

    private final SyExtractPlugin plugin;
    private final Map<UUID, ViewState> viewStates;
    private final Map<UUID, DetailState> detailStates;
    private final Map<UUID, Map<Integer, UUID>> playerSlotMaps;
    private final Map<UUID, UUID> pendingDeleteMap;  // 玩家 -> 待删除的红包ID（二次确认）
    private final Map<UUID, Inventory> openInventories;
    private final Set<UUID> inDetailMode;

    private static final SimpleDateFormat DATE_FORMAT = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
    private static final int ITEMS_PER_PAGE = 45;
    // 列表页底部按钮
    private static final int SLOT_PREVIOUS_PAGE = 45;
    private static final int SLOT_FILTER = 46;
    private static final int SLOT_SORT_FIELD = 47;
    private static final int SLOT_SORT_DIRECTION = 48;
    private static final int SLOT_INFO = 49;
    private static final int SLOT_NEXT_PAGE = 53;
    // 详情页底部按钮
    private static final int DSLOT_PREVIOUS_PAGE = 45;
    private static final int DSLOT_ENVELOPE_INFO = 48;
    private static final int DSLOT_BACK = 49;
    private static final int DSLOT_DELETE = 51;
    private static final int DSLOT_NEXT_PAGE = 53;

    public AdminGUIManager(SyExtractPlugin plugin) {
        this.plugin = plugin;
        this.viewStates = new HashMap<>();
        this.detailStates = new HashMap<>();
        this.playerSlotMaps = new HashMap<>();
        this.pendingDeleteMap = new HashMap<>();
        this.openInventories = new HashMap<>();
        this.inDetailMode = new HashSet<>();
    }

    /**
     * 入口：打开管理面板（回到第一页，保留筛选与排序设置）
     */
    public void openAdminGUI(Player player) {
        ViewState state = viewStates.computeIfAbsent(player.getUniqueId(), k -> new ViewState());
        state.page = 0;
        openAdminGUIAt(player, state.page);
    }

    private void openAdminGUIAt(Player player, int page) {
        ViewState state = viewStates.computeIfAbsent(player.getUniqueId(), k -> new ViewState());

        List<RedEnvelope> envelopes = getFilteredAndSortedEnvelopes(state);

        int totalPages = Math.max(1, (int) Math.ceil((double) envelopes.size() / ITEMS_PER_PAGE));
        if (page < 0) page = 0;
        if (page >= totalPages) page = totalPages - 1;
        state.page = page;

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
                int slot = i - startIndex;
                inventory.setItem(slot, createEnvelopeAdminItem(envelope));
                slotMap.put(slot, envelope.getId());
            }
        } else {
            inventory.setItem(22, createEmptyItem());
        }

        if (page > 0) {
            inventory.setItem(SLOT_PREVIOUS_PAGE, createNavigationItem(Material.ARROW,
                MessageUtil.getRawMessage("gui.previous-page", "&e上一页")));
        }
        if (page < totalPages - 1) {
            inventory.setItem(SLOT_NEXT_PAGE, createNavigationItem(Material.ARROW,
                MessageUtil.getRawMessage("gui.next-page", "&e下一页")));
        }

        inventory.setItem(SLOT_FILTER, createFilterItem(state));
        inventory.setItem(SLOT_SORT_FIELD, createSortFieldItem(state));
        inventory.setItem(SLOT_SORT_DIRECTION, createSortDirectionItem(state));
        inventory.setItem(SLOT_INFO, createInfoItem(envelopes.size(), state));

        for (int i = 45; i < 54; i++) {
            if (inventory.getItem(i) == null) {
                inventory.setItem(i, createGlassPane());
            }
        }

        pendingDeleteMap.remove(player.getUniqueId());
        inDetailMode.remove(player.getUniqueId());
        openInventories.put(player.getUniqueId(), inventory);
        player.openInventory(inventory);
    }

    /**
     * 根据当前视图状态（筛选+排序）返回红包列表
     */
    private List<RedEnvelope> getFilteredAndSortedEnvelopes(ViewState state) {
        List<RedEnvelope> all = plugin.getRedEnvelopeManager().getAllEnvelopes();

        List<RedEnvelope> filtered = new ArrayList<>();
        for (RedEnvelope envelope : all) {
            switch (state.filter) {
                case ACTIVE -> {
                    if (!envelope.isFullyClaimed()) filtered.add(envelope);
                }
                case COMPLETED -> {
                    if (envelope.isFullyClaimed()) filtered.add(envelope);
                }
                default -> filtered.add(envelope);
            }
        }

        Comparator<RedEnvelope> comparator = switch (state.sortField) {
            case AMOUNT -> Comparator.comparingDouble(RedEnvelope::getTotalAmount);
            case COUNT -> Comparator.comparingInt(RedEnvelope::getTotalCount);
            default -> Comparator.comparingLong(RedEnvelope::getCreateTime);
        };
        comparator = comparator.thenComparingInt(RedEnvelope::getNumericId);
        if (!state.sortAsc) {
            comparator = comparator.reversed();
        }
        filtered.sort(comparator);

        return filtered;
    }

    /**
     * 红包列表项（悬停显示时间、金额、个数等详情）
     */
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
            ? MessageUtil.getRawMessage("gui.type-normal", "&b普通红包")
            : MessageUtil.getRawMessage("gui.type-lucky", "&b拼手气红包");
        String name = nameTemplate
            .replace("{sender}", envelope.getSenderName())
            .replace("{type}", typeText);
        meta.setDisplayName(MessageUtil.colorize(name));

        List<String> lore = buildEnvelopeLore(envelope, "admin.envelope-lore");
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    /**
     * 组装红包详情Lore（列表项与详情页共用）
     */
    private List<String> buildEnvelopeLore(RedEnvelope envelope, String loreKey) {
        List<String> lore = new ArrayList<>();
        List<String> template = MessageUtil.getRawMessageList(loreKey);

        String typeText = envelope.isNormal()
            ? MessageUtil.getRawMessage("gui.type-normal", "&b普通红包")
            : MessageUtil.getRawMessage("gui.type-lucky", "&b拼手气红包");
        String statusText;
        if (envelope.isFullyClaimed()) {
            statusText = MessageUtil.getRawMessage("admin.status-completed", "&9已领取完");
        } else if (envelope.isExpired()) {
            statusText = MessageUtil.getRawMessage("admin.status-expired", "&c已过期");
        } else {
            statusText = MessageUtil.getRawMessage("admin.status-active", "&a进行中");
        }

        int claimedCount = envelope.getTotalCount() - envelope.getRemainingCount();

        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("{name}", envelope.getName());
        placeholders.put("{id}", envelope.getShortId());
        placeholders.put("{type}", typeText);
        placeholders.put("{sender}", envelope.getSenderName());
        placeholders.put("{amount}", String.format("%.2f", envelope.getTotalAmount()));
        placeholders.put("{count}", String.valueOf(envelope.getTotalCount()));
        placeholders.put("{claimed}", String.valueOf(claimedCount));
        placeholders.put("{remaining}", String.valueOf(envelope.getRemainingCount()));
        placeholders.put("{create}", DATE_FORMAT.format(new Date(envelope.getCreateTime())));
        placeholders.put("{expire}", DATE_FORMAT.format(new Date(envelope.getExpireTime())));
        placeholders.put("{status}", statusText);

        for (String line : template) {
            String replaced = line;
            for (Map.Entry<String, String> entry : placeholders.entrySet()) {
                replaced = replaced.replace(entry.getKey(), entry.getValue());
            }
            lore.add(MessageUtil.colorize(replaced));
        }
        return lore;
    }

    private ItemStack createFilterItem(ViewState state) {
        ItemStack item = new ItemStack(Material.HOPPER);
        ItemMeta meta = item.getItemMeta();

        String modeText = switch (state.filter) {
            case ACTIVE -> MessageUtil.getRawMessage("admin.filter-active", "未领取完");
            case COMPLETED -> MessageUtil.getRawMessage("admin.filter-completed", "已领取完");
            default -> MessageUtil.getRawMessage("admin.filter-all", "全部");
        };
        String name = MessageUtil.getRawMessage("admin.filter-name", "&6&l显示范围: &e{mode}")
            .replace("{mode}", modeText);
        meta.setDisplayName(MessageUtil.colorize(name));

        List<String> lore = new ArrayList<>();
        for (String line : MessageUtil.getRawMessageList("admin.filter-lore")) {
            lore.add(MessageUtil.colorize(line));
        }
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createSortFieldItem(ViewState state) {
        Material material = switch (state.sortField) {
            case AMOUNT -> Material.EMERALD;
            case COUNT -> Material.REPEATER;
            default -> Material.CLOCK;
        };
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();

        String fieldText = switch (state.sortField) {
            case AMOUNT -> MessageUtil.getRawMessage("admin.sort-amount", "按金额");
            case COUNT -> MessageUtil.getRawMessage("admin.sort-count", "按个数");
            default -> MessageUtil.getRawMessage("admin.sort-time", "按时间");
        };
        String name = MessageUtil.getRawMessage("admin.sort-field-name", "&6&l排序方式: &e{field}")
            .replace("{field}", fieldText);
        meta.setDisplayName(MessageUtil.colorize(name));

        List<String> lore = new ArrayList<>();
        for (String line : MessageUtil.getRawMessageList("admin.sort-field-lore")) {
            lore.add(MessageUtil.colorize(line));
        }
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createSortDirectionItem(ViewState state) {
        ItemStack item = new ItemStack(Material.SPECTRAL_ARROW);
        ItemMeta meta = item.getItemMeta();

        String directionText = state.sortAsc
            ? MessageUtil.getRawMessage("admin.sort-asc", "正序")
            : MessageUtil.getRawMessage("admin.sort-desc", "反序");
        String name = MessageUtil.getRawMessage("admin.sort-direction-name", "&6&l排序方向: &e{direction}")
            .replace("{direction}", directionText);
        meta.setDisplayName(MessageUtil.colorize(name));

        List<String> lore = new ArrayList<>();
        for (String line : MessageUtil.getRawMessageList("admin.sort-direction-lore")) {
            lore.add(MessageUtil.colorize(line));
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

    private ItemStack createInfoItem(int filteredCount, ViewState state) {
        ItemStack item = new ItemStack(Material.BOOK);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(MessageUtil.colorize(MessageUtil.getRawMessage("admin.info-name", "&6&l管理信息")));

        int totalCount = plugin.getRedEnvelopeManager().getAllEnvelopes().size();
        List<String> lore = new ArrayList<>();
        String loreText = MessageUtil.getRawMessage("admin.info-lore", "&7红包总数: &e{count} &7当前筛选: &e{filtered}")
            .replace("{count}", String.valueOf(totalCount))
            .replace("{filtered}", String.valueOf(filteredCount));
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
        for (String line : MessageUtil.getRawMessageList("admin.empty-lore")) {
            lore.add(MessageUtil.colorize(line));
        }
        if (lore.isEmpty()) {
            lore.add(MessageUtil.colorize("&7当前没有符合条件的红包"));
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

    // ==================== 领取详情页 ====================

    /**
     * 打开指定红包的领取情况页
     */
    private void openDetailGUI(Player player, UUID envelopeId, int page) {
        RedEnvelope envelope = plugin.getRedEnvelopeManager().getEnvelope(envelopeId);
        if (envelope == null) {
            player.sendMessage(MessageUtil.getMessage("admin.already-deleted"));
            openAdminGUI(player);
            return;
        }

        List<RedEnvelope.ClaimRecord> records = envelope.getClaimRecords();

        int totalPages = Math.max(1, (int) Math.ceil((double) records.size() / ITEMS_PER_PAGE));
        if (page < 0) page = 0;
        if (page >= totalPages) page = totalPages - 1;

        DetailState state = detailStates.get(player.getUniqueId());
        if (state == null || !state.envelopeId.equals(envelopeId)) {
            state = new DetailState(envelopeId);
            detailStates.put(player.getUniqueId(), state);
        }
        state.page = page;

        String title = MessageUtil.colorize(MessageUtil.getRawMessage("admin.detail-title", "&c&l红包详情 &7- &f{name}")
            .replace("{name}", envelope.getName()));
        title += " &7(" + (page + 1) + "/" + totalPages + ")";

        Inventory inventory = Bukkit.createInventory(null, 54, title);

        if (!records.isEmpty()) {
            int startIndex = page * ITEMS_PER_PAGE;
            int endIndex = Math.min(startIndex + ITEMS_PER_PAGE, records.size());
            for (int i = startIndex; i < endIndex; i++) {
                inventory.setItem(i - startIndex, createClaimRecordItem(records.get(i)));
            }
        } else {
            inventory.setItem(22, createDetailEmptyItem());
        }

        if (page > 0) {
            inventory.setItem(DSLOT_PREVIOUS_PAGE, createNavigationItem(Material.ARROW,
                MessageUtil.getRawMessage("gui.previous-page", "&e上一页")));
        }
        if (page < totalPages - 1) {
            inventory.setItem(DSLOT_NEXT_PAGE, createNavigationItem(Material.ARROW,
                MessageUtil.getRawMessage("gui.next-page", "&e下一页")));
        }

        inventory.setItem(DSLOT_ENVELOPE_INFO, createDetailInfoItem(envelope));
        inventory.setItem(DSLOT_BACK, createNavigationItem(Material.ARROW,
            MessageUtil.getRawMessage("admin.back-to-list", "&e返回红包列表")));

        UUID pendingId = pendingDeleteMap.get(player.getUniqueId());
        boolean confirmPending = pendingId != null && pendingId.equals(envelopeId);
        inventory.setItem(DSLOT_DELETE, createDeleteItem(envelope, confirmPending));

        for (int i = 45; i < 54; i++) {
            if (inventory.getItem(i) == null) {
                inventory.setItem(i, createGlassPane());
            }
        }

        inDetailMode.add(player.getUniqueId());
        openInventories.put(player.getUniqueId(), inventory);
        player.openInventory(inventory);
    }

    /**
     * 单条领取记录（玩家头颅，显示金额与时间）
     */
    private ItemStack createClaimRecordItem(RedEnvelope.ClaimRecord record) {
        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        ItemMeta rawMeta = item.getItemMeta();
        if (rawMeta instanceof SkullMeta skullMeta) {
            OfflinePlayer offlinePlayer = Bukkit.getOfflinePlayer(record.getPlayerId());
            skullMeta.setOwningPlayer(offlinePlayer);
            item.setItemMeta(skullMeta);
        }
        ItemMeta meta = item.getItemMeta();

        String playerName = getPlayerName(record.getPlayerId());
        String name = MessageUtil.getRawMessage("admin.claim-entry-name", "&e{player}")
            .replace("{player}", playerName);
        meta.setDisplayName(MessageUtil.colorize(name));

        List<String> lore = new ArrayList<>();
        for (String line : MessageUtil.getRawMessageList("admin.claim-entry-lore")) {
            lore.add(MessageUtil.colorize(line
                .replace("{player}", playerName)
                .replace("{amount}", String.format("%.2f", record.getAmount()))
                .replace("{time}", DATE_FORMAT.format(new Date(record.getTime())))));
        }
        if (lore.isEmpty()) {
            lore.add(MessageUtil.colorize("&7领取金额: &a" + String.format("%.2f", record.getAmount())));
            lore.add(MessageUtil.colorize("&7领取时间: &b" + DATE_FORMAT.format(new Date(record.getTime()))));
        }
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createDetailInfoItem(RedEnvelope envelope) {
        ItemStack item = new ItemStack(Material.BOOK);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(MessageUtil.colorize(MessageUtil.getRawMessage("admin.detail-info-name", "&6&l红包信息")));
        meta.setLore(buildEnvelopeLore(envelope, "admin.detail-info-lore"));
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack createDetailEmptyItem() {
        ItemStack item = new ItemStack(Material.BARRIER);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(MessageUtil.colorize(MessageUtil.getRawMessage("admin.detail-empty-title", "&c&l暂无领取记录")));
        List<String> lore = new ArrayList<>();
        for (String line : MessageUtil.getRawMessageList("admin.detail-empty-lore")) {
            lore.add(MessageUtil.colorize(line));
        }
        if (lore.isEmpty()) {
            lore.add(MessageUtil.colorize("&7还没有人领取这个红包"));
        }
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    /**
     * 删除按钮（首次点击进入确认状态，再次点击执行删除）
     */
    private ItemStack createDeleteItem(RedEnvelope envelope, boolean confirmPending) {
        Material material = confirmPending ? Material.RED_WOOL : Material.TNT;
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();

        if (confirmPending) {
            meta.setDisplayName(MessageUtil.colorize(MessageUtil.getRawMessage("admin.delete-confirm-name", "&c&l再次点击确认删除")));
            List<String> lore = new ArrayList<>();
            for (String line : MessageUtil.getRawMessageList("admin.delete-confirm-lore")) {
                lore.add(MessageUtil.colorize(line
                    .replace("{name}", envelope.getName())
                    .replace("{id}", envelope.getShortId())));
            }
            meta.setLore(lore);
        } else {
            meta.setDisplayName(MessageUtil.colorize(MessageUtil.getRawMessage("admin.delete-button-name", "&c&l删除此红包")));
            List<String> lore = new ArrayList<>();
            for (String line : MessageUtil.getRawMessageList("admin.delete-button-lore")) {
                lore.add(MessageUtil.colorize(line));
            }
            meta.setLore(lore);
        }
        item.setItemMeta(meta);
        return item;
    }

    private String getPlayerName(UUID playerId) {
        Player player = Bukkit.getPlayer(playerId);
        if (player != null) {
            return player.getName();
        }
        OfflinePlayer offlinePlayer = Bukkit.getOfflinePlayer(playerId);
        String name = offlinePlayer.getName();
        return name != null ? name : "Unknown";
    }

    // ==================== 事件处理 ====================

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

        if (inDetailMode.contains(player.getUniqueId())) {
            handleDetailClick(player, slot);
            return;
        }

        handleListClick(player, slot);
    }

    private void handleListClick(Player player, int slot) {
        ViewState state = viewStates.computeIfAbsent(player.getUniqueId(), k -> new ViewState());

        // 翻页
        if (slot == SLOT_PREVIOUS_PAGE && state.page > 0) {
            openAdminGUIAt(player, state.page - 1);
            return;
        }
        if (slot == SLOT_NEXT_PAGE) {
            openAdminGUIAt(player, state.page + 1);
            return;
        }

        // 切换显示范围
        if (slot == SLOT_FILTER) {
            state.filter = switch (state.filter) {
                case ALL -> FilterMode.ACTIVE;
                case ACTIVE -> FilterMode.COMPLETED;
                case COMPLETED -> FilterMode.ALL;
            };
            state.page = 0;
            openAdminGUIAt(player, 0);
            return;
        }

        // 切换排序方式
        if (slot == SLOT_SORT_FIELD) {
            state.sortField = switch (state.sortField) {
                case TIME -> SortField.AMOUNT;
                case AMOUNT -> SortField.COUNT;
                case COUNT -> SortField.TIME;
            };
            state.page = 0;
            openAdminGUIAt(player, 0);
            return;
        }

        // 切换排序方向
        if (slot == SLOT_SORT_DIRECTION) {
            state.sortAsc = !state.sortAsc;
            openAdminGUIAt(player, state.page);
            return;
        }

        // 点击红包进入领取详情页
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
            openAdminGUIAt(player, state.page);
            return;
        }

        pendingDeleteMap.remove(player.getUniqueId());
        openDetailGUI(player, envelopeId, 0);
    }

    private void handleDetailClick(Player player, int slot) {
        DetailState state = detailStates.get(player.getUniqueId());
        if (state == null) {
            openAdminGUI(player);
            return;
        }

        // 翻页
        if (slot == DSLOT_PREVIOUS_PAGE && state.page > 0) {
            openDetailGUI(player, state.envelopeId, state.page - 1);
            return;
        }
        if (slot == DSLOT_NEXT_PAGE) {
            openDetailGUI(player, state.envelopeId, state.page + 1);
            return;
        }

        // 返回列表
        if (slot == DSLOT_BACK) {
            pendingDeleteMap.remove(player.getUniqueId());
            inDetailMode.remove(player.getUniqueId());
            detailStates.remove(player.getUniqueId());
            ViewState vs = viewStates.computeIfAbsent(player.getUniqueId(), k -> new ViewState());
            openAdminGUIAt(player, vs.page);
            return;
        }

        // 删除（二次确认）
        if (slot == DSLOT_DELETE) {
            UUID pendingId = pendingDeleteMap.get(player.getUniqueId());
            if (pendingId == null || !pendingId.equals(state.envelopeId)) {
                // 第一次点击：进入确认状态
                pendingDeleteMap.put(player.getUniqueId(), state.envelopeId);
                openDetailGUI(player, state.envelopeId, state.page);
                return;
            }

            // 第二次点击：执行删除
            RedEnvelope envelope = plugin.getRedEnvelopeManager().getEnvelope(state.envelopeId);
            pendingDeleteMap.remove(player.getUniqueId());
            inDetailMode.remove(player.getUniqueId());
            detailStates.remove(player.getUniqueId());

            if (envelope == null) {
                player.sendMessage(MessageUtil.getMessage("admin.already-deleted"));
            } else {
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
            }

            player.closeInventory();
            Bukkit.getScheduler().runTaskLater(plugin, () -> openAdminGUI(player), 2L);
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
            playerSlotMaps.remove(player.getUniqueId());
            pendingDeleteMap.remove(player.getUniqueId());
            detailStates.remove(player.getUniqueId());
            inDetailMode.remove(player.getUniqueId());
            // 保留 viewStates 以记住筛选与排序偏好
        }
    }
}
