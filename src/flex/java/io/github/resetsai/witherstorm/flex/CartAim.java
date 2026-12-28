package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Conservative oriented picking hulls in the same track frame used to draw the two vanilla models. */
final class CartAim {
    private static final AABB BODY = new AABB(-.625, .0625, -.5, .625, .6875, .5);
    private static final AABB BOX = new AABB(-.328125, .375, -.328125, .328125, 1.03125, .328125);

    record Hit(CartPacket.Car car, Vec3 point) {}

    static Hit client(Player player, Replica view, double partial) {
        var visible = CartReplica.SCREEN.at(view.id, view.version);
        if (visible.isEmpty()) return null;
        var samples = new ArrayList<CartPacket.Car>(visible.size());
        for (var motion : visible) samples.add(motion.sample(partial));
        return pick(player, view.grid, view.renderMap(partial), samples, null);
    }

    /** With a menu open the camera may look away. Aim at its live vehicle, retaining all occlusion tests. */
    static Hit pick(Player player, ProjectedGrid scene, Lattice map, List<CartPacket.Car> cars, UUID tracking) {
        if (cars.isEmpty()) return null;
        var eye = player.getEyePosition();
        Vec3 end;
        if (tracking == null) {
            double reach = Math.min(32, Math.max(player.blockInteractionRange(), player.entityInteractionRange()));
            end = eye.add(player.getViewVector(1).scale(reach));
        } else {
            var target = cars.stream().filter(c -> tracking.equals(c.id())).findFirst().orElse(null);
            var pose = target == null ? null : target.project(map);
            if (pose == null) return null;
            end = pose.center().add(pose.up().scale(.45));
        }
        double length = eye.distanceTo(end);
        if (length < 1e-8) return null;
        CartPacket.Car best = null;
        double distance = length;
        for (var car : cars) {
            var pose = car.project(map);
            if (pose == null) continue;
            var from = local(pose, eye);
            var to = local(pose, end);
            double candidate = clip(BODY, from, to);
            if (car.chest()) candidate = Math.min(candidate, clip(BOX, from, to));
            if (candidate < distance) {
                best = car;
                distance = candidate;
            }
        }
        if (best == null || tracking != null && !tracking.equals(best.id())) return null;
        var point = eye.lerp(end, distance / length);
        if (scene.pick(eye, point) != null || !Aim.clear(player, eye, point, tracking == null)) return null;
        return new Hit(best, point);
    }

    private static Vec3 local(CartPacket.Pose pose, Vec3 point) {
        var delta = point.subtract(pose.center());
        return new Vec3(delta.dot(pose.forward()), delta.dot(pose.up()), delta.dot(pose.side()));
    }

    private static double clip(AABB box, Vec3 a, Vec3 b) {
        if (box.contains(a)) return 0;
        var hit = box.clip(a, b);
        return hit.isPresent() ? a.distanceTo(hit.get()) : Double.POSITIVE_INFINITY;
    }

    private CartAim() {}
}
