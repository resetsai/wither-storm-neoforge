package io.github.resetsai.witherstorm.flex;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Per-tick CPU and synchronous disk-commit throttle for sustained real-terrain ring feeding.
 * Bounds debit cadence to keep server ticks within the M5.2 P95 budget (40 ms total, 20 ms feed share)
 * without starving single-block lifts or fast in-budget bursts.
 */
final class FeedThrottle {
    static final long DEFAULT_TICK_BUDGET_NS = 20_000_000L; // 20 ms (leaves >=20 ms under M5.2 40 ms P95)
    static final int DEFAULT_WINDOW = 8;
    // Bounded below StormLift.MAX_THROTTLE_DEFER_TICKS (32) so active multi-eye lifts survive back-pressure cooldowns.
    static final int DEFAULT_MAX_COOLDOWN_TICKS = 12;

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
        return cooldownUntilTick == Long.MIN_VALUE || gameTime >= cooldownUntilTick;
    }

    long begin() {
        return clockNanos.getAsLong();
    }

    long elapsed(long startNanos) {
        return Math.max(0L, clockNanos.getAsLong() - startNanos);
    }

    /**
     * Record measured nanoseconds for one tick's debit + fsync work (beam.update + cut.tickPaths + supply.receive).
     * Applies deterministic cooldown only when the commit or sliding average exceeds {@code tickBudgetNs}.
     */
    int record(long gameTime, long costNs) {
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
        int cooldown = (int) Math.min(maxCooldownTicks, Math.max(1L, excess));
        long until = gameTime > Long.MAX_VALUE - cooldown - 1L ? Long.MAX_VALUE : gameTime + cooldown + 1L;
        cooldownUntilTick = cooldownUntilTick == Long.MIN_VALUE ? until : Math.max(cooldownUntilTick, until);
        return cooldown;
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
    }
}
