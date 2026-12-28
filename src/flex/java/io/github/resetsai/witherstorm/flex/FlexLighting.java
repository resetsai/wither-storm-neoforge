package io.github.resetsai.witherstorm.flex;

import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.lighting.LightEngine;
import net.minecraft.world.phys.Vec3;

/** Snapshot-local light field. Bake once per mesh, before any deformation or camera transform. */
final class FlexLighting {
    record Sample(int block, int sky, float ao) {
        int shade(int tint) {
            if (ao == 1) return tint;
            return (tint & 0xFF000000) | Math.round((tint >> 16 & 255) * ao) << 16
                    | Math.round((tint >> 8 & 255) * ao) << 8 | Math.round((tint & 255) * ao);
        }
    }

    private static final Sample OUTSIDE = new Sample(0, 15, 1);
    private static final Direction[] DIRECTIONS = Direction.values();
    private final int x0, y0, z0, width, height, depth, plane;
    private final int[] stride;
    private final byte[] block, sky, opacity, emission, closed;
    private final float[] shade;

    FlexLighting(CellGrid cells) {
        var first = cells.occupied().isEmpty() ? BlockPos.ZERO : cells.occupied().getFirst().pos();
        int left = first.getX(), bottom = first.getY(), back = first.getZ();
        int right = left, top = bottom, front = back;
        for (var cell : cells.occupied()) {
            var p = cell.pos();
            left = Math.min(left, p.getX());
            bottom = Math.min(bottom, p.getY());
            back = Math.min(back, p.getZ());
            right = Math.max(right, p.getX());
            top = Math.max(top, p.getY());
            front = Math.max(front, p.getZ());
        }
        // One layer of exterior air for light paths around the shell, then a closed guard layer.
        x0 = left - 2;
        y0 = bottom - 2;
        z0 = back - 2;
        width = right - left + 5;
        height = top - bottom + 5;
        depth = front - back + 5;
        plane = width * height;
        stride = new int[]{-width, width, -plane, plane, -1, 1};
        int size = plane * depth;
        block = new byte[size];
        sky = new byte[size];
        emission = new byte[size];
        closed = new byte[size];
        opacity = new byte[size];
        shade = new float[size];
        Arrays.fill(shade, 1);
        Arrays.fill(opacity, (byte) 15);
        for (int z = 1; z < depth - 1; z++) for (int y = 1; y < height - 1; y++) {
            int row = plane * z + width * y;
            Arrays.fill(opacity, row + 1, row + width - 1, (byte) 0);
        }
        for (var cell : cells.occupied()) {
            var state = cell.state();
            var p = cell.pos();
            int i = index(p);
            block[i] = emission[i] = (byte) Math.clamp(state.getLightEmission(cells, p), 0, 15);
            opacity[i] = (byte) Math.clamp(state.getLightBlock(cells, p), 0, 15);
            if (!state.canOcclude()) continue;
            shade[i] = Math.clamp(state.getShadeBrightness(cells, p), 0, 1);
            if (!state.useShapeForLightOcclusion()) continue;
            for (var face : DIRECTIONS) {
                var other = p.relative(face);
                if (LightEngine.getLightBlockInto(cells, state, p, cells.getBlockState(other), other, face, 0) > 0) {
                    closed[i] |= (byte) (1 << face.get3DDataValue());
                    closed[index(other)] |= (byte) (1 << face.getOpposite().get3DDataValue());
                }
            }
        }
        // Direct skylight is lossless down open columns. All remaining propagation costs >= 1.
        for (int z = 1; z < depth - 1; z++) for (int x = 1; x < width - 1; x++) {
            int i = z * plane + (height - 2) * width + x;
            while (opacity[i] == 0 && (closed[i] & (1 << Direction.UP.get3DDataValue())) == 0) {
                sky[i] = 15;
                i -= width;
            }
        }
        spread(sky);
        spread(block);
    }

    private int index(BlockPos p) {
        return p.getX() - x0 + (p.getY() - y0) * width + (p.getZ() - z0) * plane;
    }

    // At most fourteen relaxation passes, independent of the number of sources. No queue objects.
    private void spread(byte[] field) {
        for (int level = 15; level >= 2; level--) for (int i = 0; i < field.length; i++) {
            if (field[i] != level) continue;
            for (int d = 0; d < stride.length; d++) {
                if ((closed[i] & (1 << d)) != 0) continue;
                int next = i + stride[d];
                int incoming = level - Math.max(1, opacity[next]);
                if (field[next] < incoming) field[next] = (byte) incoming;
            }
        }
    }

    /** The owner and vertex use the same local coordinates as CellGrid. Inset models sample their cell. */
    Sample sample(BlockPos owner, Direction face, Vec3 point) {
        int x = owner.getX() - x0, y = owner.getY() - y0, z = owner.getZ() - z0;
        if (x < 2 || x >= width - 2 || y < 2 || y >= height - 2 || z < 2 || z >= depth - 2) return OUTSIDE;
        double dx = point.x - owner.getX(), dy = point.y - owner.getY(), dz = point.z - owner.getZ();
        var axis = face.getAxis();
        double normal = axis.choose(dx, dy, dz);
        boolean outer = face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? normal >= .99999 : normal <= .00001;
        int source = index(owner);
        int base = outer ? source + stride[face.get3DDataValue()] : source;
        int du = axis == Direction.Axis.X ? plane : 1;
        int dv = axis == Direction.Axis.Y ? plane : width;
        int uBit = (axis == Direction.Axis.X ? Direction.NORTH : Direction.WEST).get3DDataValue();
        int vBit = (axis == Direction.Axis.Y ? Direction.NORTH : Direction.DOWN).get3DDataValue();
        float u = (float) Math.clamp(axis == Direction.Axis.X ? dz : dx, 0, 1);
        float v = (float) Math.clamp(axis == Direction.Axis.Y ? dz : dy, 0, 1);

        // Bilinear interpolation also covers vertices introduced by tetrahedral cuts.
        float glow = 0, sun = 0, ao = 0;
        for (int corner = 0; corner < 4; corner++) {
            boolean right = (corner & 1) != 0, up = (corner & 2) != 0;
            float weight = (right ? u : 1 - u) * (up ? v : 1 - v) * .25f;
            if (weight == 0) continue;
            int a = base + (right ? du : -du);
            int b = base + (up ? dv : -dv);
            int diagonal = a + b - base;
            int maskA = 1 << (uBit + (right ? 1 : 0));
            int maskB = 1 << (vBit + (up ? 1 : 0));
            // Don't average across a sealed face (e.g. the underside of a slab). Both routes
            // to a diagonal must be closed before ignoring the light coming around a corner.
            boolean stopA = opacity[a] == 15 || (closed[base] & maskA) != 0;
            boolean stopB = opacity[b] == 15 || (closed[base] & maskB) != 0;
            boolean shut = (stopA || (closed[a] & maskB) != 0) && (stopB || (closed[b] & maskA) != 0);
            ao += weight * (shade[base] + shade[a] + shade[b] + (shut ? Math.min(shade[a], shade[b]) : shade[diagonal]));
            if (stopA) a = base;
            if (stopB) b = base;
            if (shut || opacity[diagonal] == 15) diagonal = base;
            glow += weight * (block[base] + block[a] + block[b] + block[diagonal]);
            sun += weight * (sky[base] + sky[a] + sky[b] + sky[diagonal]);
        }
        return new Sample(Math.max(emission[source], Math.round(glow)), Math.round(sun),
                emission[source] == 0 ? Math.clamp(ao, 0, 1) : 1);
    }
}
