package io.github.resetsai.witherstorm.flex;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Dual-lane (DEBIT + REPAIR) per-tick CPU and synchronous disk-commit throttle.
 * Shares the M5.2 20 ms tick budget via combined same-tick IO accounting with isolated
 * per-lane sliding windows and anti-starvation floors (DEBIT >= 20t, REPAIR >= 8t).
 */
final class FeedThrottle {
    static final long DEFAULT_TICK_BUDGET_NS = 20_000_000L;
    static final int DEFAULT_WINDOW = 8;
    static final int DEFAULT_MAX_COOLDOWN_TICKS = 12;
    static final int DEBIT_FLOOR_TICKS = 20;
    static final int REPAIR_FLOOR_TICKS = 8;

    private final long tickBudgetNs;
    private final int maxCooldownTicks;
    private final LongSupplier clockNanos;
    private final long[] debitSamples;
    private final long[] repairSamples;
    private int debitHead, debitCount;
    private int repairHead, repairCount;
    private long debitSumNs, repairSumNs;
    private long lastCostNs;
    private long sameTick = Long.MIN_VALUE;
    private long sameTickCostNs;
    private long lastRecordedTick = Long.MIN_VALUE;
    private long cooldownUntilTick = Long.MIN_VALUE;
    private long repairCooldownUntilTick = Long.MIN_VALUE;
    private long lastDebitTick = Long.MIN_VALUE;
    private long lastRepairTick = Long.MIN_VALUE;

    FeedThrottle() {
        this(DEFAULT_TICK_BUDGET_NS, DEFAULT_WINDOW, DEFAULT_MAX_COOLDOWN_TICKS, System::nanoTime);
    }

    FeedThrottle(long tickBudgetNs, int windowSize, int maxCooldownTicks, LongSupplier clockNanos) {
        if (tickBudgetNs <= 0L) throw new IllegalArgumentException("tickBudgetNs must be positive");
        if (windowSize <= 0) throw new IllegalArgumentException("windowSize must be positive");
        if (maxCooldownTicks < 0) throw new IllegalArgumentException("maxCooldownTicks must be non-negative");
        this.tickBudgetNs = tickBudgetNs;
        this.maxCooldownTicks = maxCooldownTicks;
        this.clockNanos = Objects.requireNonNull(clockNanos);
        this.debitSamples = new long[windowSize];
        this.repairSamples = new long[windowSize];
    }

    boolean allowDebit(long gameTime) {
        if (lastRecordedTick != Long.MIN_VALUE && gameTime < lastRecordedTick) {
            reset();
            return true;
        }
        if (lastDebitTick != Long.MIN_VALUE && gameTime - lastDebitTick >= DEBIT_FLOOR_TICKS) {
            return true;
        }
        return cooldownUntilTick == Long.MIN_VALUE || gameTime >= cooldownUntilTick;
    }

    boolean allowRepair(long gameTime) {
        if (lastRecordedTick != Long.MIN_VALUE && gameTime < lastRecordedTick) {
            reset();
            return true;
        }
        // Same-tick combined IO overshoot always defers repair to next tick (floor overrides cooldown, not overshoot).
        if (sameTick == gameTime && sameTickCostNs > tickBudgetNs) {
            return false;
        }
        if (lastRepairTick != Long.MIN_VALUE && gameTime - lastRepairTick >= REPAIR_FLOOR_TICKS) {
            return true;
        }
        return repairCooldownUntilTick == Long.MIN_VALUE || gameTime >= repairCooldownUntilTick;
    }

    /** Refreshes lastRepairTick on permitted zero-work ticks so quiet periods do not accumulate stale floor bypasses. */
    void markRepairChecked(long gameTime) {
        if (lastRecordedTick != Long.MIN_VALUE && gameTime < lastRecordedTick) {
            reset();
        }
        lastRepairTick = gameTime;
        lastRecordedTick = gameTime;
    }

    long begin() {
        return clockNanos.getAsLong();
    }

    long elapsed(long startNanos) {
        return Math.max(0L, clockNanos.getAsLong() - startNanos);
    }

    int record(long gameTime, long costNs) {
        long clamped = clampCost(gameTime, costNs);
        if (debitCount == debitSamples.length) debitSumNs -= debitSamples[debitHead];
        else debitCount++;
        debitSamples[debitHead] = clamped;
        debitSumNs += clamped;
        debitHead = (debitHead + 1) % debitSamples.length;
        long laneAvg = debitCount == 0 ? 0L : debitSumNs / debitCount;
        int cd = computeCooldown(clamped, laneAvg);
        lastDebitTick = gameTime;
        if (cd > 0) {
            long until = gameTime > Long.MAX_VALUE - cd - 1L ? Long.MAX_VALUE : gameTime + cd + 1L;
            cooldownUntilTick = cooldownUntilTick == Long.MIN_VALUE ? until : Math.max(cooldownUntilTick, until);
        }
        return cd;
    }

    int recordRepair(long gameTime, long costNs) {
        long clamped = clampCost(gameTime, costNs);
        if (repairCount == repairSamples.length) repairSumNs -= repairSamples[repairHead];
        else repairCount++;
        repairSamples[repairHead] = clamped;
        repairSumNs += clamped;
        repairHead = (repairHead + 1) % repairSamples.length;
        long laneAvg = repairCount == 0 ? 0L : repairSumNs / repairCount;
        int cd = computeCooldown(clamped, laneAvg);
        lastRepairTick = gameTime;
        if (cd > 0) {
            int repairCd = Math.min(cd, REPAIR_FLOOR_TICKS);
            long until = gameTime > Long.MAX_VALUE - repairCd - 1L ? Long.MAX_VALUE : gameTime + repairCd + 1L;
            repairCooldownUntilTick = repairCooldownUntilTick == Long.MIN_VALUE
                    ? until : Math.max(repairCooldownUntilTick, until);
            return repairCd;
        }
        return 0;
    }

    private long clampCost(long gameTime, long costNs) {
        long clamped = Math.min(Math.max(0L, costNs), Long.MAX_VALUE / debitSamples.length);
        if (lastRecordedTick != Long.MIN_VALUE && gameTime < lastRecordedTick) {
            reset();
        }
        lastRecordedTick = gameTime;
        lastCostNs = clamped;
        if (sameTick != gameTime) {
            sameTick = gameTime;
            sameTickCostNs = clamped;
        } else {
            sameTickCostNs = clamped > Long.MAX_VALUE - sameTickCostNs ? Long.MAX_VALUE : sameTickCostNs + clamped;
        }
        return clamped;
    }

    private int computeCooldown(long clamped, long laneAvg) {
        long laneEffective = clamped > tickBudgetNs / 2L ? Math.max(clamped, laneAvg) : clamped;
        long effectiveNs = Math.max(laneEffective, sameTickCostNs);
        if (effectiveNs <= tickBudgetNs || maxCooldownTicks == 0) {
            return 0;
        }
        long excess = (effectiveNs - 1L) / tickBudgetNs;
        return (int) Math.min(maxCooldownTicks, Math.max(1L, excess));
    }

    long averageNs() {
        return debitCount == 0 ? 0L : debitSumNs / debitCount;
    }

    long repairAverageNs() {
        return repairCount == 0 ? 0L : repairSumNs / repairCount;
    }

    long sameTickCostNs(long gameTime) {
        return sameTick == gameTime ? sameTickCostNs : 0L;
    }

    long lastCostNs() {
        return lastCostNs;
    }

    long cooldownRemaining(long gameTime) {
        if (cooldownUntilTick == Long.MIN_VALUE || gameTime >= cooldownUntilTick) return 0L;
        return cooldownUntilTick - gameTime;
    }

    long repairCooldownRemaining(long gameTime) {
        if (repairCooldownUntilTick == Long.MIN_VALUE || gameTime >= repairCooldownUntilTick) return 0L;
        return repairCooldownUntilTick - gameTime;
    }

    void reset() {
        Arrays.fill(debitSamples, 0L);
        Arrays.fill(repairSamples, 0L);
        debitHead = 0;
        debitCount = 0;
        debitSumNs = 0L;
        repairHead = 0;
        repairCount = 0;
        repairSumNs = 0L;
        lastCostNs = 0L;
        sameTick = Long.MIN_VALUE;
        sameTickCostNs = 0L;
        lastRecordedTick = Long.MIN_VALUE;
        cooldownUntilTick = Long.MIN_VALUE;
        repairCooldownUntilTick = Long.MIN_VALUE;
        lastDebitTick = Long.MIN_VALUE;
        lastRepairTick = Long.MIN_VALUE;
    }
}
