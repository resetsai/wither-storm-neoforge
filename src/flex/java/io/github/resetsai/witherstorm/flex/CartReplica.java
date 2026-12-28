package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.level.block.BaseRailBlock;

/** Interpolate two consecutive frames by real vehicle UUID. No client entity or inventory. */
final class CartReplica {
    static final CartReplica SCREEN = new CartReplica();
    private UUID id;
    private long version;
    private List<Motion> cars = List.of();

    record Motion(CartPacket.Car from, CartPacket.Car to) {
        Motion {
            if (from == null || from.chest() != to.chest() || from.point().distanceToSqr(to.point()) > 1)
                from = to;
            // Vanilla rail exit order changes at corners. Keep the same physical end in front.
            if (from.front().subtract(from.back()).dot(to.front().subtract(to.back())) < 0)
                to = new CartPacket.Car(to.id(), to.chest(), to.rail(), to.point(), to.back(), to.front());
        }

        CartPacket.Car sample(double t) {
            if (from == to || t >= 1) return to;
            if (t <= 0) return from;
            return new CartPacket.Car(to.id(), to.chest(), to.rail(), from.point().lerp(to.point(), t),
                    from.front().lerp(to.front(), t), from.back().lerp(to.back(), t));
        }
    }

    void accept(UUID owner, long frame, CellGrid cells, CartPacket packet) {
        if (!packet.id().equals(owner) || packet.version() != frame) return;
        var before = at(owner, frame - 1);
        var next = new ArrayList<Motion>(packet.cars().size());
        for (var car : packet.cars()) {
            // An out-of-bounds address is air too, including a long-arm packet on a short rig.
            if (!BaseRailBlock.isRail(cells.getBlockState(car.rail()))) continue;
            CartPacket.Car old = null;
            for (var m : before)
                if (m.to().id().equals(car.id())) { old = m.to(); break; }
            next.add(new Motion(old, car));
        }
        id = owner;
        version = frame;
        cars = List.copyOf(next);
    }

    List<Motion> at(UUID owner, long frame) {
        return frame == version && owner.equals(id) ? cars : List.of();
    }

    void clear() {
        id = null;
        cars = List.of();
    }
}
