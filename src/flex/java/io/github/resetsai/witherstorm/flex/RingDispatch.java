package io.github.resetsai.witherstorm.flex;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.world.phys.Vec3;

/** A+B+C wound dispatch. Selection only; placement stays with the sink. */
final class RingDispatch {
    static final int LARGE = 4;

    private RingDispatch() {}

    static int budget(RingControl control) {
        if (control == null || !control.attended() || control.sink() == null) return 0;
        int wounds = control.sink().readyWounds();
        if (wounds <= 0) return 0;
        return wounds >= LARGE ? 2 : 1;
    }

    static StageSupply.Flight pick(List<StageSupply.Flight> orbit, RingControl control,
            Vec3 center, double radius, long clock) {
        if (orbit.isEmpty() || control == null || control.sink() == null) return null;
        var debris = newest(orbit, StageSupply.Origin.DEBRIS);
        if (debris != null) return debris;
        if (!control.beamBusy()) {
            var fresh = newest(orbit, StageSupply.Origin.ATTRACTED);
            if (fresh != null) return fresh;
        }
        var anchor = control.sink().woundAnchor();
        return orbit.stream().min(Comparator
                .comparingDouble((StageSupply.Flight f) -> FlowPath.position(f.unit(), center, radius, clock)
                        .distanceToSqr(anchor))
                .thenComparing(f -> f.unit().id())).orElse(null);
    }

    static List<StageSupply.Flight> orbiting(Iterable<StageSupply.Flight> flights) {
        var rows = new ArrayList<StageSupply.Flight>();
        for (var flight : flights) if (flight.phase() == StageSupply.Phase.ORBIT) rows.add(flight);
        return rows;
    }

    private static StageSupply.Flight newest(List<StageSupply.Flight> orbit, StageSupply.Origin origin) {
        return orbit.stream().filter(f -> f.origin() == origin)
                .max(Comparator.comparingLong((StageSupply.Flight f) -> f.unit().born())
                        .thenComparing(f -> f.unit().id())).orElse(null);
    }
}
