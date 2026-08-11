package com.shiyuan.syextract.model;

import java.util.*;

public class RedEnvelope {

    private static int nextId = 1;

    private final UUID id;
    private final int numericId;
    private final String shortId;
    private final UUID sender;
    private final String senderName;
    private final String name;
    private final double totalAmount;
    private final int totalCount;
    private final long createTime;
    private final long expireTime;
    private final List<Double> amounts;
    private final Set<UUID> claimedPlayers;
    private final Map<UUID, Double> claimedAmounts;
    private int remainingCount;
    private boolean refunded;

    public RedEnvelope(UUID sender, String senderName, String name, double totalAmount, int totalCount, long expireHours) {
        this.id = UUID.randomUUID();
        this.numericId = nextId++;
        this.shortId = String.valueOf(this.numericId);
        this.sender = sender;
        this.senderName = senderName;
        this.name = name;
        this.totalAmount = totalAmount;
        this.totalCount = totalCount;
        this.createTime = System.currentTimeMillis();
        this.expireTime = this.createTime + (expireHours * 60 * 60 * 1000);
        this.remainingCount = totalCount;
        this.claimedPlayers = new LinkedHashSet<>();
        this.claimedAmounts = new HashMap<>();
        this.amounts = generateRandomAmounts(totalAmount, totalCount);
        this.refunded = false;
    }

    /**
     * 用于从存档加载红包数据时使用的构造方法，直接传入已生成的金额列表，避免重新生成
     */
    public RedEnvelope(UUID id, int numericId, UUID sender, String senderName, String name,
                       double totalAmount, int totalCount, long createTime, long expireTime,
                       List<Double> amounts, boolean refunded) {
        this.id = id;
        this.numericId = numericId;
        this.shortId = String.valueOf(numericId);
        this.sender = sender;
        this.senderName = senderName;
        this.name = name;
        this.totalAmount = totalAmount;
        this.totalCount = totalCount;
        this.createTime = createTime;
        this.expireTime = expireTime;
        this.amounts = new ArrayList<>(amounts);
        this.remainingCount = totalCount;
        this.claimedPlayers = new LinkedHashSet<>();
        this.claimedAmounts = new HashMap<>();
        this.refunded = refunded;
    }

    public static void setNextId(int id) {
        nextId = id;
    }

    public static int getNextId() {
        return nextId;
    }

    public int getNumericId() {
        return numericId;
    }

    /**
     * 使用"切线法"生成红包金额，保证每个人获得的金额分布完全均匀，不存在先领多/后领少的问题。
     * 原理：在 [0, total] 区间内随机生成 count-1 个切点，排序后相邻切点之差即为各份金额。
     * 这种方法产生的金额服从对称 Dirichlet 分布，每份金额的边缘分布完全相同。
     */
    private List<Double> generateRandomAmounts(double total, int count) {
        List<Double> result = new ArrayList<>();
        if (count <= 1) {
            result.add(Math.round(total * 100.0) / 100.0);
            return result;
        }

        Random random = new Random();

        // 生成 count-1 个随机切点
        List<Double> cuts = new ArrayList<>();
        for (int i = 0; i < count - 1; i++) {
            cuts.add(random.nextDouble() * total);
        }
        Collections.sort(cuts);

        // 相邻切点之差即为各份金额
        double prev = 0;
        double sum = 0;
        for (double cut : cuts) {
            double amount = cut - prev;
            amount = Math.round(amount * 100.0) / 100.0;
            if (amount < 0.01) amount = 0.01;
            result.add(amount);
            sum += amount;
            prev = cut;
        }
        double lastAmount = total - prev;
        lastAmount = Math.round(lastAmount * 100.0) / 100.0;
        if (lastAmount < 0.01) lastAmount = 0.01;
        result.add(lastAmount);
        sum += lastAmount;

        // 修正四舍五入导致的误差，将差额加到最大的一份上
        double diff = Math.round((total - sum) * 100.0) / 100.0;
        if (Math.abs(diff) >= 0.01) {
            int maxIdx = 0;
            for (int i = 1; i < result.size(); i++) {
                if (result.get(i) > result.get(maxIdx)) {
                    maxIdx = i;
                }
            }
            double adjusted = Math.round((result.get(maxIdx) + diff) * 100.0) / 100.0;
            if (adjusted >= 0.01) {
                result.set(maxIdx, adjusted);
            }
        }

        // 打乱顺序，使得领取顺序与金额大小无关
        Collections.shuffle(result);
        return result;
    }

    public double claim(UUID playerId) {
        if (isExpired() || remainingCount <= 0 || claimedPlayers.contains(playerId)) {
            return -1;
        }

        claimedPlayers.add(playerId);
        remainingCount--;

        int index = totalCount - remainingCount - 1;
        double amount = amounts.get(index);
        claimedAmounts.put(playerId, amount);
        return amount;
    }

    public boolean hasClaimed(UUID playerId) {
        return claimedPlayers.contains(playerId);
    }

    public boolean isExpired() {
        return System.currentTimeMillis() > expireTime;
    }

    public boolean isFullyClaimed() {
        return remainingCount <= 0;
    }

    public double getRemainingAmount() {
        double claimed = 0;
        int claimedCount = totalCount - remainingCount;
        for (int i = 0; i < claimedCount; i++) {
            claimed += amounts.get(i);
        }
        return Math.round((totalAmount - claimed) * 100.0) / 100.0;
    }

    public double getUnclaimedAmount() {
        return getRemainingAmount();
    }

    public boolean isRefunded() {
        return refunded;
    }

    public void setRefunded(boolean refunded) {
        this.refunded = refunded;
    }

    public UUID getId() {
        return id;
    }

    public String getShortId() {
        return shortId;
    }

    public UUID getSender() {
        return sender;
    }

    public String getSenderName() {
        return senderName;
    }

    public String getName() {
        return name;
    }

    public double getTotalAmount() {
        return totalAmount;
    }

    public int getTotalCount() {
        return totalCount;
    }

    public int getRemainingCount() {
        return remainingCount;
    }

    public long getCreateTime() {
        return createTime;
    }

    public long getExpireTime() {
        return expireTime;
    }

    public Set<UUID> getClaimedPlayers() {
        return new LinkedHashSet<>(claimedPlayers);
    }

    public Map<UUID, Double> getClaimedAmounts() {
        return new HashMap<>(claimedAmounts);
    }

    /**
     * 返回已生成的金额列表（用于存档保存）
     */
    public List<Double> getAmounts() {
        return new ArrayList<>(amounts);
    }

    public LuckiestPlayerInfo getLuckiestPlayer() {
        if (claimedAmounts.isEmpty()) {
            return null;
        }

        UUID luckiestPlayerId = null;
        double maxAmount = 0;

        for (Map.Entry<UUID, Double> entry : claimedAmounts.entrySet()) {
            if (entry.getValue() > maxAmount) {
                maxAmount = entry.getValue();
                luckiestPlayerId = entry.getKey();
            }
        }

        if (luckiestPlayerId == null) {
            return null;
        }

        return new LuckiestPlayerInfo(luckiestPlayerId, maxAmount);
    }

    public static class LuckiestPlayerInfo {
        private final UUID playerId;
        private final double amount;

        public LuckiestPlayerInfo(UUID playerId, double amount) {
            this.playerId = playerId;
            this.amount = amount;
        }

        public UUID getPlayerId() {
            return playerId;
        }

        public double getAmount() {
            return amount;
        }
    }
}
