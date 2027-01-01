package io.github.resetsai.witherstorm.flex.motion;

import java.util.Objects;
import org.joml.Vector3d;

/**
 * Open-closed intent interface for procedural arm motions (slam, grab, recoil, IK)
 * blending additive tangent deltas in segment-tangent space before curvature relaxation.
 */
@FunctionalInterface
public interface ArmMotionIntent {
    /** Zero-contribution intent. */
    ArmMotionIntent NONE = (path, current, deltas, weight) -> {};

    /**
     * Contribute weighted additive tangent offsets into {@code deltas[root + 1 .. last]}.
     * Implementations must not mutate {@code path} or {@code current}, and must not retain arrays.
     */
    void contribute(ArmPath path, Vector3d[] current, Vector3d[] deltas, double weight);

    /** Scale this intent's contribution weight. */
    default ArmMotionIntent scaled(double factor) {
        if (!Double.isFinite(factor)) throw new IllegalArgumentException("Invalid intent scale");
        if (factor == 0.0) return NONE;
        return (path, current, deltas, weight) -> contribute(path, current, deltas, weight * factor);
    }

    /** Combine two intents additively in segment-tangent space. */
    static ArmMotionIntent blend(ArmMotionIntent first, ArmMotionIntent second) {
        if (first == null || first == NONE) return second == null ? NONE : second;
        if (second == null || second == NONE) return first;
        return (path, current, deltas, weight) -> {
            first.contribute(path, current, deltas, weight);
            second.contribute(path, current, deltas, weight);
        };
    }

    /**
     * Apply tangent-space deltas in place while preserving dock stations ({@code i <= root})
     * and exact per-segment lengths.
     */
    static void apply(ArmPath path, Vector3d[] points, ArmMotionIntent intent, double weight) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(points, "points");
        int n = path.size();
        if (points.length != n) {
            throw new IllegalArgumentException("Wrong station count: expected " + n + ", got " + points.length);
        }
        if (!Double.isFinite(weight)) throw new IllegalArgumentException("Non-finite weight: " + weight);
        if (intent == null || intent == NONE || weight == 0.0) return;
        int root = path.root();
        var deltas = new Vector3d[n];
        var lengths = new double[n];
        var origDirs = new Vector3d[n];
        var dir = new Vector3d();
        for (int i = root + 1; i < n; i++) {
            deltas[i] = new Vector3d();
            double len = points[i].distance(points[i - 1]);
            lengths[i] = len;
            if (len > 0.0 && Double.isFinite(len)) {
                origDirs[i] = new Vector3d(points[i]).sub(points[i - 1]).div(len);
            }
        }
        intent.contribute(path, points, deltas, weight);
        for (int i = root + 1; i < n; i++) {
            double len = lengths[i];
            if (!(len > 0.0 && Double.isFinite(len)) || origDirs[i] == null) continue;
            dir.set(origDirs[i]);
            var delta = deltas[i];
            if (delta != null && delta.isFinite()) {
                dir.add(delta);
            }
            if (!dir.isFinite() || !(dir.lengthSquared() > 1.0e-12)) {
                dir.set(origDirs[i]).mul(len);
            } else {
                dir.normalize(len);
            }
            points[i].set(points[i - 1]).add(dir);
        }
    }
}
