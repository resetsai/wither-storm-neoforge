package io.github.resetsai.witherstorm.flex;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Dual-lane (DEBIT + REPAIR) per-tick CPU and synchronous disk-commit throttle.
 * Shares the M5.2 20 ms tick budget while enforcing anti-starvation floors (DEBIT >= 20t, REPAIR >= 8t).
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
    private final long[] samples;
    private int head;
    private int count;
    private long sumNs;
    private long lastCostNs;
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
        this.samples = new long[windowSize];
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
        if (lastRepairTick != Long.MIN_VALUE && gameTime - lastRepairTick >= REPAIR_FLOOR_TICKS) {
            return true;
        }
        if (lastDebitTick == gameTime && lastCostNs >= tickBudgetNs) {
            return false;
        }
        return repairCooldownUntilTick == Long.MIN_VALUE || gameTime >= repairCooldownUntilTick;
    }

    long begin() {
        return clockNanos.getAsLong();
    }

    long elapsed(long startNanos) {
        return Math.max(0L, clockNanos.getAsLong() - startNanos);
    }

    int record(long gameTime, long costNs) {
        int cd = recordSample(gameTime, costNs);
        lastDebitTick = gameTime;
        if (cd > 0) {
            long until = gameTime > Long.MAX_VALUE - cd - 1L ? Long.MAX_VALUE : gameTime + cd + 1L;
            cooldownUntilTick = cooldownUntilTick == Long.MIN_VALUE ? until : Math.max(cooldownUntilTick, until);
        }
        return cd;
    }

    int recordRepair(long gameTime, long costNs) {
        int cd = recordSample(gameTime, costNs);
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

    private int recordSample(long gameTime, long costNs) {
        long clamped = Math.min(Math.max(0L, costNs), Long.MAX_VALUE / samples.length);
        if (lastRecordedTick != Long.MIN_VALUE && gameTime < lastRecordedTick) {
            reset();
        }
        lastRecordedTick = gameTime;
        lastCostNs = clamped;
        if (count == samples.length) {
            sumNs -= samples[head];
        } else {
            count++;
        }
        samples[head] = clamped;
        sumNs += clamped;
        head = (head + 1) % samples.length;
        long effectiveNs = clamped > tickBudgetNs / 2L ? Math.max(clamped, averageNs()) : clamped;
        if (effectiveNs <= tickBudgetNs || maxCooldownTicks == 0) {
            return 0;
        }
        long excess = (effectiveNs - 1L) / tickBudgetNs;
        return (int) Math.min(maxCooldownTicks, Math.max(1L, excess));
    }

    long averageNs() {
        return count == 0 ? 0L : sumNs / count;
    }

    long lastCostNs() {
        return lastCostNs;
    }

    long cooldownRemaining(long gameTime) {
        if (cooldownUntilTick == Long.MIN_VALUE || gameTime >= cooldownUntilTick) return 0L;
        return cooldownUntilTick - gameTime;
    }

    void reset() {
        Arrays.fill(samples, 0L);
        head = 0;
        count = 0;
        sumNs = 0L;
        lastCostNs = 0L;
        lastRecordedTick = Long.MIN_VALUE;
        cooldownUntilTick = Long.MIN_VALUE;
        repairCooldownUntilTick = Long.MIN_VALUE;
        lastDebitTick = Long.MIN_VALUE;
        lastRepairTick = Long.MIN_VALUE;
    }
}
