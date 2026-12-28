package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.TriangleClip.coord;
import static io.github.resetsai.witherstorm.flex.TriangleClip.high;
import static io.github.resetsai.witherstorm.flex.TriangleClip.low;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Continuous sweeps against actual piecewise-affine collision faces, in vanilla Y then X/Z order. */
final class SurfaceMotion {
    private static final double EPS = 1e-6;
    record Support(BlockPos cell, Vec3 point, Vec3 local) {}

    private final ContactGrid<?> grid;
    private final TriangleClip cut = new TriangleClip();

    SurfaceMotion(ContactGrid<?> grid) { this.grid = grid; }

    Vec3 collide(AABB body, Vec3 motion, double step, boolean grounded) {
        if (motion.lengthSqr() == 0 || !grid.bounds.intersects(body.expandTowards(motion).inflate(EPS))) return motion;
        double y = axis(body,1,motion.y);
        if (motion.y > 0) {
            var rung = ladderAt(new Vec3(body.getCenter().x,body.minY,body.getCenter().z));
            if (rung != null) {
                var slide = climb(body,motion,rung);
                if (slide != null) return slide;
            }
        }
        AABB start = body.move(0,y,0);
        Vec3 flat = horizontal(start,motion.x,motion.z);
        boolean floor = motion.y < 0 && y > motion.y;
        if (step > 0 && (floor || grounded && motion.y <= 0)
                && flat.horizontalDistanceSqr()+1e-11 < motion.horizontalDistanceSqr()) {
            double up = axis(start,1,step);
            if (up > EPS) {
                var raised = start.move(0,up,0);
                Vec3 attempt = horizontal(raised,motion.x,motion.z);
                if (attempt.horizontalDistanceSqr() > flat.horizontalDistanceSqr()+1e-11) {
                    var top = raised.move(attempt);
                    double down = axis(top,1,-up);
                    y += up+down;
                    flat = attempt;
                }
            }
        }
        // Follow a descending slope only over the distance covered by the original gravity step.
        if (floor && flat.horizontalDistanceSqr() > EPS*EPS && y > motion.y) {
            var end = body.move(flat.x,y,flat.z);
            double down = axis(end,1,motion.y-y);
            if (down > motion.y-y+EPS) y += down;
        }
        return new Vec3(flat.x,y,flat.z);
    }

    private Vec3 horizontal(AABB body, double x, double z) {
        if (Math.abs(x) < Math.abs(z)) {
            z = axis(body,2,z);
            x = axis(body.move(0,0,z),0,x);
        } else {
            x = axis(body,0,x);
            z = axis(body.move(x,0,0),2,z);
        }
        return new Vec3(x,0,z);
    }

    double axis(AABB body, int axis, double amount) {
        if (amount == 0) return 0;
        var broad = body.expandTowards(axis == 0 ? amount : 0,axis == 1 ? amount : 0,axis == 2 ? amount : 0).inflate(EPS);
        if (!grid.bounds.intersects(broad)) return amount;
        var prism = body.deflate(EPS);
        boolean positive = amount > 0;
        double edge = positive ? high(body,axis) : low(body,axis);
        double sign = positive ? 1 : -1;
        double limit = Math.abs(amount);
        for (var part : grid.parts) {
            if (!part.bounds().intersects(broad)) continue;
            for (var face : part.cell().collision()) {
                var tri = face.triangle();
                var a = grid.map.project(tri.a());
                var b = grid.map.project(tri.b());
                var c = grid.map.project(tri.c());
                if (coord(b.subtract(a).cross(c.subtract(a)),axis)*sign >= -1e-11) continue;
                Vec3 near = cut.limit(a,b,c,axis,prism,positive);
                if (near == null) continue;
                double travel = (coord(near,axis)-edge)*sign;
                // Millimetric solver drift can leave a body just behind a moving wall's face.
                if (travel < -.001 || travel >= limit) continue;
                if (travel < EPS) return 0;
                limit = travel;
            }
        }
        return sign*limit;
    }

    /** Highest actual surface under the foot rectangle. The contact is kept in rest coordinates for carry. */
    Support support(AABB body, double below, double above) {
        var slab = new AABB(body.minX+EPS,body.minY-below,body.minZ+EPS,body.maxX-EPS,body.minY+above,body.maxZ-EPS);
        if (!grid.bounds.intersects(slab)) return null;
        Support result = null;
        for (var part : grid.parts) {
            if (!part.bounds().intersects(slab)) continue;
            for (var face : part.cell().collision()) {
                var tri = face.triangle();
                var a = grid.map.project(tri.a());
                var b = grid.map.project(tri.b());
                var c = grid.map.project(tri.c());
                Vec3 normal = b.subtract(a).cross(c.subtract(a));
                if (normal.y <= 0 || normal.y*normal.y < .49*normal.lengthSqr()) continue;
                var point = cut.limit(a,b,c,1,slab,false);
                if (point == null || point.y < slab.minY || point.y > slab.maxY
                        || result != null && point.y <= result.point.y) continue;
                var cell = part.cell().pos();
                var local = grid.map.inverseInCell(point,cell);
                for (var neighbor : part.cell().overhang()) {
                    if (local != null) break;
                    local = grid.map.inverseInCell(point,neighbor);
                }
                if (local != null) result = new Support(cell,point,local);
            }
        }
        return result;
    }

    boolean intersects(AABB box) {
        if (!grid.bounds.intersects(box)) return false;
        for (var part : grid.parts) {
            if (!part.bounds().intersects(box)) continue;
            var cell = part.cell();
            for (var face : cell.collision()) {
                var tri = face.triangle();
                if (cut.intersects(grid.map.project(tri.a()),grid.map.project(tri.b()),grid.map.project(tri.c()),box)) return true;
            }
            // Entirely contained, so there may be no boundary triangle inside the test box.
            var p = grid.map.inverseInCell(box.getCenter(),cell.pos());
            for (var neighbor : cell.overhang()) {
                if (p != null) break;
                p = grid.map.inverseInCell(box.getCenter(),neighbor);
            }
            if (p != null) for (var volume : cell.solids()) if (volume.contains(p)) return true;
        }
        return false;
    }

    boolean ladder(Vec3 feet) { return ladderAt(feet) != null; }

    private CellGrid.Cell ladderAt(Vec3 feet) {
        Vec3 point = feet.add(0,1e-4,0);
        for (var part : grid.parts) {
            if (!part.cell().state().is(Blocks.LADDER) || !part.bounds().contains(point)) continue;
            if (grid.map.inverseInCell(point,part.cell().pos()) != null) return part.cell();
        }
        return null;
    }

    /** A tilted vertical face can block a pure Y sweep. Stand off briefly and slide back against it. */
    private Vec3 climb(AABB body, Vec3 motion, CellGrid.Cell rung) {
        var face = rung.state().getValue(LadderBlock.FACING);
        var center = Vec3.atCenterOf(rung.pos());
        var out = grid.map.project(center.add(Vec3.atLowerCornerOf(face.getNormal()).scale(.45)))
                .subtract(grid.map.project(center)).multiply(1,0,1).normalize();
        double clearance = Math.min(.13,.01+motion.y*.45);
        var offset = horizontal(body,out.x*clearance,out.z*clearance);
        var shifted = body.move(offset);
        if (axis(shifted,1,motion.y) < motion.y-EPS) return null;
        var dest = shifted.move(0,motion.y,0);
        var flat = horizontal(dest,motion.x-offset.x,motion.z-offset.z).add(offset);
        var net = new Vec3(flat.x,motion.y,flat.z);
        return intersects(body.move(net).deflate(1e-5)) ? null : net;
    }

    /** Lost/coalesced network frames may leave the feet slightly below the new deck. Only
     * extrude upward through a shallow contact, with the entire torso sweep clear. */
    double footLift(AABB body) {
        if (!grid.bounds.intersects(body)) return 0;
        var hit = support(body,0,.22);
        if (hit == null) return 0;
        double dy = hit.point().y-body.minY;
        if (dy < 1e-5 || dy >= body.getYsize() || !intersects(body.deflate(EPS))) return 0;
        // The new bottom is already above the initially occupied part of the leg.
        if (intersects(body.move(0,dy,0).deflate(EPS))) return 0;
        return dy;
    }

    Support supportAtCentre(AABB body, double below, double above) {
        var mid = body.getCenter();
        var line = new AABB(mid.x-.00001,body.minY,mid.z-.00001,mid.x+.00001,body.maxY,mid.z+.00001);
        return support(line,below,above);
    }

    static Vec3 carry(ContactGrid<?> previous, ContactGrid<?> current, AABB body) {
        if (previous == current || !previous.bounds.intersects(body.inflate(.03))) return Vec3.ZERO;
        var before = new SurfaceMotion(previous);
        var anchor = before.support(body,.025,.025);
        if (anchor == null || current.cells.getBlockState(anchor.cell()).isAir()) return Vec3.ZERO;
        // Anchor horizontal motion at the material below the foot centre. A highest corner can change
        // on every pitch reversal, which otherwise produces a long-term lateral drift on a wide deck.
        var center = before.supportAtCentre(body,.18,.025);
        if (center != null && !current.cells.getBlockState(center.cell()).isAir()) anchor = center;
        var delta = current.map.project(anchor.local()).subtract(anchor.point());
        if (delta.lengthSqr() > 2.25) return Vec3.ZERO;
        var end = body.move(delta);
        var after = new SurfaceMotion(current);
        var contact = after.support(end,.08,.08);
        if (contact == null) return Vec3.ZERO;
        delta = delta.add(0,contact.point().y-end.minY,0);
        return after.intersects(body.move(delta).deflate(1e-5)) ? Vec3.ZERO : delta;
    }
}
