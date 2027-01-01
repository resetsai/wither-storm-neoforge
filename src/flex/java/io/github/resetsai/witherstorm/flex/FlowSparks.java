package io.github.resetsai.witherstorm.flex;

/**
 * Fixed-capacity 512-slot zero-GC micro-voxel spark ring buffer for glass-lining deflection
 * and repair arrival bursts. Pure headless primitive SoA (zero client imports, zero allocation).
 */
final class FlowSparks {
    static final int CAPACITY = 512;
    private static final float GRAVITY_PER_TICK = 0.018f;
    private static final float DRAG_PER_TICK = 0.88f;

    @FunctionalInterface
    interface Visitor {
        void accept(float x, float y, float z, float halfExtent, int rgb);
    }

    private final float[] px = new float[CAPACITY];
    private final float[] py = new float[CAPACITY];
    private final float[] pz = new float[CAPACITY];
    private final float[] vx = new float[CAPACITY];
    private final float[] vy = new float[CAPACITY];
    private final float[] vz = new float[CAPACITY];
    private final float[] age = new float[CAPACITY];
    private final float[] life = new float[CAPACITY];
    private final float[] baseHalf = new float[CAPACITY];
    private final int[] rgb = new int[CAPACITY];
    private final boolean[] active = new boolean[CAPACITY];
    private int cursor;
    private int activeCount;
    private long rng = 0x5DEECE66DL;

    int activeCount() {
        return activeCount;
    }

    void clear() {
        for (int i = 0; i < CAPACITY; i++) {
            active[i] = false;
        }
        cursor = 0;
        activeCount = 0;
    }

    /** Emits a single micro-voxel spark into the ring buffer, overwriting the oldest slot if full. */
    void emit(float x, float y, float z, float dx, float dy, float dz, float lifetimeTicks, float halfExtent, int colorRgb) {
        if (!(lifetimeTicks > 0.0f) || !(halfExtent > 0.0f)
                || !Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)
                || !Float.isFinite(dx) || !Float.isFinite(dy) || !Float.isFinite(dz)
                || !Float.isFinite(lifetimeTicks) || !Float.isFinite(halfExtent)) {
            return;
        }
        int slot = cursor;
        cursor = (cursor + 1) & (CAPACITY - 1);
        if (!active[slot]) {
            active[slot] = true;
            activeCount++;
        }
        px[slot] = x;
        py[slot] = y;
        pz[slot] = z;
        vx[slot] = dx;
        vy[slot] = dy;
        vz[slot] = dz;
        age[slot] = 0.0f;
        life[slot] = lifetimeTicks;
        baseHalf[slot] = halfExtent;
        rgb[slot] = colorRgb & 0xFFFFFF;
    }

    /** Emits cool-white + magenta discrete micro-voxel sparks along outward glass normal (+n). */
    void emitDeflect(double x, double y, double z, double nx, double ny, double nz, int count, long seed) {
        if (count <= 0) {
            return;
        }
        rng ^= mix(seed);
        double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
        float unx = nLen > 1e-6 ? (float) (nx / nLen) : 0.0f;
        float uny = nLen > 1e-6 ? (float) (ny / nLen) : 1.0f;
        float unz = nLen > 1e-6 ? (float) (nz / nLen) : 0.0f;
        for (int i = 0; i < count; i++) {
            float sx = nextSigned();
            float sy = nextSigned();
            float sz = nextSigned();
            float push = 0.22f + nextUnit() * 0.26f;
            float spread = 0.18f;
            float dx = unx * push + sx * spread;
            float dy = uny * push + sy * spread + 0.04f;
            float dz = unz * push + sz * spread;
            float ttl = 6.0f + nextUnit() * 8.0f;
            float half = 0.06f + nextUnit() * 0.06f;
            int color = (i & 1) == 0 ? FlowPath.DEFLECT_SPARK_RGB : FlowPath.MAGENTA_COMBAT_RGB;
            emit((float) x, (float) y, (float) z, dx, dy, dz, ttl, half, color);
        }
    }

    /** Emits magenta micro-voxel arrival burst when a repair unit reaches its target cell. */
    void emitArrival(double x, double y, double z, int count, long seed) {
        if (count <= 0) {
            return;
        }
        rng ^= mix(seed);
        for (int i = 0; i < count; i++) {
            float dx = nextSigned() * 0.20f;
            float dy = nextSigned() * 0.18f + 0.06f;
            float dz = nextSigned() * 0.20f;
            float ttl = 5.0f + nextUnit() * 5.0f;
            float half = 0.06f + nextUnit() * 0.05f;
            int color = (i % 3 == 0) ? FlowPath.DEFLECT_SPARK_RGB : FlowPath.MAGENTA_COMBAT_RGB;
            emit((float) x, (float) y, (float) z, dx, dy, dz, ttl, half, color);
        }
    }

    /** Advances all active sparks by {@code dtTicks} (clamped to >= 0), expiring completed sparks. */
    void step(float dtTicks) {
        if (activeCount == 0 || !(dtTicks > 0.0f) || !Float.isFinite(dtTicks)) {
            return;
        }
        float dt = Math.min(dtTicks, 2.0f);
        float drag = (float) Math.pow(DRAG_PER_TICK, dt);
        for (int i = 0; i < CAPACITY; i++) {
            if (!active[i]) {
                continue;
            }
            float nextAge = age[i] + dt;
            if (nextAge >= life[i]) {
                active[i] = false;
                activeCount--;
                continue;
            }
            age[i] = nextAge;
            px[i] += vx[i] * dt;
            py[i] += vy[i] * dt;
            pz[i] += vz[i] * dt;
            vy[i] -= GRAVITY_PER_TICK * dt;
            vx[i] *= drag;
            vy[i] *= drag;
            vz[i] *= drag;
        }
    }

    /** Zero-allocation iteration over all currently active micro-voxel sparks. */
    void forEachActive(Visitor visitor) {
        if (activeCount == 0) {
            return;
        }
        for (int i = 0; i < CAPACITY; i++) {
            if (!active[i]) {
                continue;
            }
            float frac = age[i] / life[i];
            float half = baseHalf[i] * (1.0f - 0.65f * frac);
            if (half > 0.005f) {
                visitor.accept(px[i], py[i], pz[i], half, rgb[i]);
            }
        }
    }

    private float nextUnit() {
        rng = mix(rng + 0x9E3779B97F4A7C15L);
        return ((int) (rng >>> 40) & 0xFFFFFF) / (float) 0x1000000;
    }

    private float nextSigned() {
        return nextUnit() * 2.0f - 1.0f;
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
