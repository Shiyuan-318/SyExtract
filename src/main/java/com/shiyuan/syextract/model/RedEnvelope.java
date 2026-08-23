package com.shiyuan.syextract.model;

import java.util.*;

public class RedEnvelope {

    private static int nextId = 1;

    /**
     * 红包类型
     * - LUCKY: 拼手气红包（随机金额）
     * - NORMAL: 普通红包（平均分配）
     */
    public enum Type {
        LUCKY,
        NORMAL
    }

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
    private final Type type;
    private final Set<UUID> claimedPlayers;
    private final Map<UUID, Double> claimedAmounts;
    private final Map<UUID, Long> claimTimes;
    private final Map<UUID, String> claimIps;
    private int remainingCount;
    private boolean refunded;

    public RedEnvelope(UUID sender, String senderName, String name, double totalAmount, int totalCount, long expireHours) {
        this(sender, senderName, name, totalAmount, totalCount, expireHours, Type.LUCKY);
    }

    public RedEnvelope(UUID sender, String senderName, String name, double totalAmount, int totalCount, long expireHours, Type type) {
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
        this.claimTimes = new LinkedHashMap<>();
        this.claimIps = new LinkedHashMap<>();
        this.type = type;
        this.amounts = generateAmounts(totalAmount, totalCount, type);
        this.refunded = false;
    }

    /**
     * 用于从存档加载红包数据时使用的构造方法，直接传入已生成的金额列表，避免重新生成
     */
    public RedEnvelope(UUID id, int numericId, UUID sender, String senderName, String name,
                       double totalAmount, int totalCount, long createTime, long expireTime,
                       List<Double> amounts, boolean refunded) {
        this(id, numericId, sender, senderName, name, totalAmount, totalCount, createTime, expireTime, amounts, refunded, Type.LUCKY);
    }

    public RedEnvelope(UUID id, int numericId, UUID sender, String senderName, String name,
                       double totalAmount, int totalCount, long createTime, long expireTime,
                       List<Double> amounts, boolean refunded, Type type) {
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
        this.claimTimes = new LinkedHashMap<>();
        this.claimIps = new LinkedHashMap<>();
        this.refunded = refunded;
        this.type = type;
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

    public Type getType() {
        return type;
    }

    public boolean isNormal() {
        return type == Type.NORMAL;
    }

    public boolean isLucky() {
        return type == Type.LUCKY;
    }

    /**
     * 根据红包类型生成金额列表
     */
    private List<Double> generateAmounts(double total, int count, Type type) {
        if (type == Type.NORMAL) {
            return generateNormalAmounts(total, count);
        }
        return generateRandomAmounts(total, count);
    }

    /**
     * 普通红包：平均分配，每份金额相同，余数分配到前几份
     */
    private List<Double> generateNormalAmounts(double total, int count) {
        List<Double> result = new ArrayList<>();
        if (count <= 0) {
            return result;
        }
        if (count == 1) {
            result.add(Math.round(total * 100.0) / 100.0);
            return result;
        }

        double baseAmount = Math.floor((total / count) * 100.0) / 100.0;
        double totalBase = Math.round(baseAmount * count * 100.0) / 100.0;
        double remainder = Math.round((total - totalBase) * 100.0) / 100.0;

        int extraCount = (int) Math.round(remainder * 100.0);
        for (int i = 0; i < count; i++) {
            double amount = baseAmount;
            if (i < extraCount) {
                amount += 0.01;
            }
            result.add(Math.round(amount * 100.0) / 100.0);
        }

        Collections.shuffle(result);
        return result;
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

        List<Double> cuts = new ArrayList<>();
        for (int i = 0; i < count - 1; i++) {
            cuts.add(random.nextDouble() * total);
        }
        Collections.sort(cuts);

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

        Collections.shuffle(result);
        return result;
    }

    /**
     * 领取红包
     * @param ip 领取者的IP地址（用于防小号限制），可为null
     */
    public double claim(UUID playerId, String ip) {
        if (isExpired() || remainingCount <= 0 || claimedPlayers.contains(playerId)) {
            return -1;
        }

        claimedPlayers.add(playerId);
        remainingCount--;

        int index = totalCount - remainingCount - 1;
        double amount = amounts.get(index);
        claimedAmounts.put(playerId, amount);
        claimTimes.put(playerId, System.currentTimeMillis());
        if (ip != null) {
            claimIps.put(playerId, ip);
        }
        return amount;
    }

    /**
     * 该IP地址是否已领取过此红包
     */
    public boolean hasClaimedIp(String ip) {
        if (ip == null) {
            return false;
        }
        return claimIps.containsValue(ip);
    }

    /**
     * 按领取顺序恢复领取者的IP记录（与claimedPlayers顺序对齐，缺少的记为null跳过）
     */
    public void restoreClaimIps(List<String> ips) {
        int i = 0;
        for (UUID playerId : claimedPlayers) {
            if (i >= ips.size()) {
                break;
            }
            String ip = ips.get(i);
            if (ip != null && !ip.isEmpty()) {
                claimIps.put(playerId, ip);
            }
            i++;
        }
    }

    /**
     * 从存档恢复领取记录（保留原始金额与领取时间）
     */
    public void restoreClaims(List<UUID> players, List<Double> amounts, List<Long> times) {
        for (int i = 0; i < players.size(); i++) {
            UUID playerId = players.get(i);
            double amount = (i < amounts.size()) ? amounts.get(i) : 0.0;
            long time = (i < times.size()) ? times.get(i) : createTime;
            claimedPlayers.add(playerId);
            claimedAmounts.put(playerId, amount);
            claimTimes.put(playerId, time);
            remainingCount--;
        }
        if (remainingCount < 0) {
            remainingCount = 0;
        }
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

    public Map<UUID, Long> getClaimTimes() {
        return new LinkedHashMap<>(claimTimes);
    }

    /**
     * 按领取顺序返回各领取者的IP地址（未记录的为null），供存档使用
     */
    public List<String> getClaimIpList() {
        List<String> ips = new ArrayList<>();
        for (UUID playerId : claimedPlayers) {
            ips.add(claimIps.get(playerId));
        }
        return ips;
    }

    /**
     * 按领取顺序返回领取记录（玩家、金额、时间）
     */
    public List<ClaimRecord> getClaimRecords() {
        List<ClaimRecord> records = new ArrayList<>();
        for (UUID playerId : claimedPlayers) {
            records.add(new ClaimRecord(
                playerId,
                claimedAmounts.getOrDefault(playerId, 0.0),
                claimTimes.getOrDefault(playerId, createTime)));
        }
        return records;
    }

    public List<Double> getAmounts() {
        return new ArrayList<>(amounts);
    }

    public LuckiestPlayerInfo getLuckiestPlayer() {
        if (claimedAmounts.isEmpty()) {
            return null;
        }

        UUID luckiestPlayerId = null;
        double maxAmount = -1;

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

    /**
     * 单条领取记录：玩家ID、金额、领取时间
     */
    public static class ClaimRecord {
        private final UUID playerId;
        private final double amount;
        private final long time;

        public ClaimRecord(UUID playerId, double amount, long time) {
            this.playerId = playerId;
            this.amount = amount;
            this.time = time;
        }

        public UUID getPlayerId() {
            return playerId;
        }

        public double getAmount() {
            return amount;
        }

        public long getTime() {
            return time;
        }
    }
}
