package io.github.resetsai.witherstorm.flex.motion;

import java.util.Objects;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * Coupled centerline curvature relaxation targeting the exact parallel-transported
 * quaternion delta {@code qCur * qPrev^-1} before {@link StormFrame}'s transport pass.
 *
 * <p>Applies only the incremental clamp correction {@code corr[i] = target[i] * rot[i]^-1}
 * to each posed chord direction, so poses already within curvature limits are untouched
 * (zero rest-kink bias) while excess curvature is smoothly relaxed out of the centerline
 * with zero post-hoc frame-clamp lag.
 *
 * <p>Preserves dock stations ({@code i <= root}) identically and exact segment lengths
 * (strain ~ 1e-14) across all 13 arms ({@code g < 4}, {@code g = 4..9}, {@code g = 16..20}).
 */
public final class CoupledCurvatureSolver {
    private static final int MAX_STATIONS = 48;
    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(() -> new Scratch(MAX_STATIONS));

    private static final class Scratch {
        final double[] segLen;
        final Vector3d[] oldT;
        final Vector3d[] newT;
        final Vector3d[] curDir;
        final Quaterniond[] rot;
        final Quaterniond[] target;
        final Quaterniond[] corr;
        final Quaterniond previous = new Quaterniond();
        final Quaterniond oldTransport = new Quaterniond();
        final Quaterniond newTransport = new Quaterniond();
        final Quaterniond rollQ = new Quaterniond();
        final Quaterniond qDelta = new Quaterniond();
        final Quaterniond rotInv = new Quaterniond();
        final Quaterniond corrMid = new Quaterniond();
        final Vector3d targetDir = new Vector3d();
        final Vector3d prevAnchor = new Vector3d();

        Scratch(int capacity) {
            segLen = new double[capacity];
            oldT = new Vector3d[capacity];
            newT = new Vector3d[capacity];
            curDir = new Vector3d[capacity];
            rot = new Quaterniond[capacity];
            target = new Quaterniond[capacity];
            corr = new Quaterniond[capacity];
            for (int i = 0; i < capacity; i++) {
                oldT[i] = new Vector3d();
                newT[i] = new Vector3d();
                curDir[i] = new Vector3d();
                rot[i] = new Quaterniond();
                target[i] = new Quaterniond();
                corr[i] = new Quaterniond();
            }
        }
    }

    /** Iteration and convergence budget for {@link #relax}. */
    public record Budget(int maxIterations, double toleranceRad, double blend) {
        public Budget {
            if (maxIterations < 0) throw new IllegalArgumentException("maxIterations must be >= 0");
            if (!(toleranceRad >= 0.0 && Double.isFinite(toleranceRad)))
                throw new IllegalArgumentException("Invalid toleranceRad");
            if (!(blend > 0.0 && blend <= 1.0)) throw new IllegalArgumentException("Invalid blend");
        }

        public static final Budget DEFAULT = new Budget(10, 1.75e-3, 0.90);
    }

    /** Convergence diagnostics from one {@link #relax} call. */
    public record Result(int iterations, double maxAngleExcessRad, double maxLagRad, boolean converged) {}

    private CoupledCurvatureSolver() {}

    /**
     * Relax {@code next[]} in place so that its bisector parallel-transported frame stays
     * within the per-arm curvature rate limit with near-zero frame-clamp lag.
     */
    public static Result relax(ArmPath a, Vector3d[] next, double[] rolls, Budget budget) {
        Objects.requireNonNull(a, "a");
        Objects.requireNonNull(next, "next");
        if (budget == null) budget = Budget.DEFAULT;
        int n = a.size();
        int root = a.root();
        if (next.length != n) throw new IllegalArgumentException("Wrong station count");
        for (int i = 0; i < n; i++) {
            if (next[i] == null) throw new NullPointerException("next[" + i + "] is null");
        }
        if (root >= n - 1) return new Result(0, 0.0, 0.0, true);
        if (budget.maxIterations() <= 0) return new Result(0, 0.0, 0.0, n <= root + 2);

        Scratch s = n <= MAX_STATIONS ? SCRATCH.get() : new Scratch(n);
        double[] segLen = s.segLen;
        Vector3d[] oldT = s.oldT;
        Vector3d[] newT = s.newT;
        Quaterniond[] rot = s.rot;
        Quaterniond[] target = s.target;
        Quaterniond[] corr = s.corr;
        Vector3d[] curDir = s.curDir;

        for (int i = 0; i <= root; i++) {
            rot[i].identity();
            target[i].identity();
            corr[i].identity();
        }
        for (int i = root; i < n; i++) {
            if (!writeTangent(a, null, i, oldT[i])) throw new IllegalArgumentException("Folded centreline");
        }
        for (int i = root + 1; i < n; i++) {
            double len = next[i].distance(next[i - 1]);
            if (!(len > 0.0 && Double.isFinite(len))) return new Result(0, Double.POSITIVE_INFINITY, 0.0, false);
            double ratio = len / a.segment(i);
            if (!(ratio >= 0.90 && ratio <= 1.10)) return new Result(0, Double.POSITIVE_INFINITY, 0.0, false);
            segLen[i] = len;
            rot[i].identity();
            target[i].identity();
            corr[i].identity();
        }

        // Scratch objects reused across iterations.
        var previous = s.previous;
        var oldTransport = s.oldTransport;
        var newTransport = s.newTransport;
        var rollQ = s.rollQ;
        var qDelta = s.qDelta;
        var rotInv = s.rotInv;
        var corrMid = s.corrMid;
        var targetDir = s.targetDir;
        var prevAnchor = s.prevAnchor;
        double blend = budget.blend();
        boolean isGiant = a.group() < 4;

        double maxExcess = 0.0;
        double maxLag = 0.0;
        int iters = 0;

        for (int iter = 0; iter < budget.maxIterations(); iter++) {
            // 1. Compute posed bisector tangents.
            for (int i = root; i < n; i++) {
                if (!writeTangent(a, next, i, newT[i])) {
                    return new Result(iter, Double.POSITIVE_INFINITY, maxLag, false);
                }
            }

            // 2. Unconstrained bisector parallel transport + roll + hemisphere sign.
            previous.rotationTo(oldT[root], newT[root]);
            maxExcess = 0.0;
            maxLag = 0.0;

            for (int i = root + 1; i < n; i++) {
                oldTransport.rotationTo(oldT[i - 1], oldT[i]);
                newTransport.rotationTo(newT[i - 1], newT[i]);
                previous.mul(oldTransport.conjugate()).premul(newTransport).normalize();
                double roll = rolls != null && i < rolls.length ? rolls[i] : 0.0;
                rollQ.rotationAxis(roll, newT[i].x, newT[i].y, newT[i].z);
                rollQ.mul(previous, rot[i]).normalize();
                if (rot[i].dot(rot[i - 1]) < 0.0) {
                    rot[i].set(-rot[i].x, -rot[i].y, -rot[i].z, -rot[i].w);
                }

                // Exact delta quaternion qCur * qPrev^-1 for the transported frame.
                var qPrev = target[i - 1];
                rot[i - 1].conjugate(oldTransport);
                rot[i].mul(oldTransport, qDelta).normalize();
                if (qDelta.w < 0.0) qDelta.set(-qDelta.x, -qDelta.y, -qDelta.z, -qDelta.w);
                // Rebase delta onto the relaxed predecessor orientation.
                qDelta.mul(qPrev, target[i]).normalize();
                if (target[i].dot(qPrev) < 0.0) {
                    target[i].set(-target[i].x, -target[i].y, -target[i].z, -target[i].w);
                }

                double length = a.segment(i);
                double width = Math.max(a.radius(i - 1), a.radius(i));
                double angle = 2.0 * Math.acos(Math.min(1.0, Math.abs(qPrev.dot(target[i]))));
                double limitAngle = angle;

                if (width > 0.0 && Double.isFinite(width) && length > 0.0 && Double.isFinite(length)) {
                    double rate = angle * width / length;
                    if (isGiant && rate > 0.167) {
                        double peak = 4.0 * Math.tan(angle * 0.25) * width / length;
                        double limited = 0.167 + 0.066 * Math.tanh((peak - 0.167) / 0.066);
                        limitAngle = 4.0 * Math.atan(limited * length / (4.0 * width));
                    } else if (!isGiant && rate > 0.20) {
                        double limited = 0.20 + 0.075 * Math.tanh((rate - 0.20) / 0.075);
                        limitAngle = limited * length / width;
                    }
                }

                if (limitAngle < angle - 1.0e-12) {
                    maxExcess = Math.max(maxExcess, angle - limitAngle);
                    double t = limitAngle / angle;
                    qPrev.slerp(target[i], t, target[i]);
                }

                // Exact incremental clamp correction corr[i] = target[i] * rot[i]^-1.
                rot[i].conjugate(rotInv);
                target[i].mul(rotInv, corr[i]).normalize();
                if (corr[i].w < 0.0) {
                    corr[i].set(-corr[i].x, -corr[i].y, -corr[i].z, -corr[i].w);
                }
                double cw = corr[i].w;
                double corrAngle = Double.isFinite(cw) ? 2.0 * Math.acos(Math.clamp(cw, 0.0, 1.0)) : Math.PI;
                maxLag = Math.max(maxLag, corrAngle);
                curDir[i].set(next[i]).sub(next[i - 1]).div(segLen[i]);
            }

            iters = iter + 1;
            if (maxExcess <= budget.toleranceRad()) {
                return new Result(iters, maxExcess, maxLag, true);
            }

            // 3. Apply only the incremental clamp correction to each posed chord direction,
            //    preserving exact segment lengths and introducing zero rest-kink bias.
            double maxPosDeltaSq = 0.0;
            prevAnchor.set(next[root]);
            for (int i = root + 1; i < n; i++) {
                corr[i - 1].nlerp(corr[i], 0.5, corrMid);
                corrMid.transform(curDir[i], targetDir).normalize();
                if (blend < 1.0) {
                    targetDir.lerp(curDir[i], 1.0 - blend).normalize();
                }
                double ox = next[i].x, oy = next[i].y, oz = next[i].z;
                next[i].set(prevAnchor).fma(segLen[i], targetDir);
                double dx = next[i].x - ox, dy = next[i].y - oy, dz = next[i].z - oz;
                double dSq = dx * dx + dy * dy + dz * dz;
                if (dSq > maxPosDeltaSq) maxPosDeltaSq = dSq;
                prevAnchor.set(next[i]);
            }
            if (maxPosDeltaSq < 1.0e-18) {
                break;
            }
        }

        return new Result(iters, maxExcess, maxLag, maxExcess <= budget.toleranceRad());
    }

    private static Vector3d tangent(ArmPath a, Vector3d[] points, int i) {
        var out = new Vector3d();
        if (!writeTangent(a, points, i, out)) throw new IllegalArgumentException("Folded centreline");
        return out;
    }

    private static boolean writeTangent(ArmPath a, Vector3d[] points, int i, Vector3d out) {
        var p = points == null ? a.point(i) : points[i];
        var prev = points == null ? a.point(i - 1) : points[i - 1];
        out.set(p).sub(prev);
        double l0 = out.length();
        if (!(l0 > 0.0 && Double.isFinite(l0))) return false;
        out.div(l0);
        if (i < a.last()) {
            var nxt = points == null ? a.point(i + 1) : points[i + 1];
            double dx = nxt.x() - p.x(), dy = nxt.y() - p.y(), dz = nxt.z() - p.z();
            double l1 = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (!(l1 > 0.0 && Double.isFinite(l1))) return false;
            out.add(dx / l1, dy / l1, dz / l1);
            double l2 = out.length();
            if (!(l2 > 1.0e-12 && Double.isFinite(l2))) return false;
            out.div(l2);
        }
        return out.isFinite();
    }
}
