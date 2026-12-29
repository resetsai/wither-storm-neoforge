package io.github.resetsai.witherstorm.flex;

import java.util.UUID;
import net.minecraft.world.phys.Vec3;

import static io.github.resetsai.witherstorm.flex.StormShotPacket.Phase.*;

/** One visual slot per mouth. We interpolate only between confirmed centres.
 * An impact can finish a segment, never authorize a follow-through. */
final class StormShotTrack {
    record Sample(UUID id,Vec3 center,Vec3 velocity,float radius,double age,double travelled,Vec3 hit,double after) {}

    private final Lane[] lanes={new Lane(),new Lane(),new Lane()};
    private long cleared=-1;

    private static final class Lane {
        StormShotPacket packet;
        Vec3 start;
        double received,shown;
        int first;
        void offer(StormShotPacket next,long now) {
            var old=packet;
            if (old!=null && next.tick()<old.tick()) return;
            boolean same=old!=null && old.id().equals(next.id());
            if (same && (old.phase()!=FLYING || next.age()<old.age()
                    || next.age()==old.age() && next.phase()==FLYING)) return;
            if (!same && old!=null && next.tick()==old.tick() && next.age()>0) return;
            first=next.age();
            start=next.center();
            if (same && next.age()==old.age()+1) {
                start=old.center();
                first=old.age();
            } else if (!same && next.age()==1) {
                start=next.launch();
                first=0;
            }
            packet=next;
            received=now;
            shown=0;
        }

        Sample sample(double now,long frozenAt) {
            if (packet==null || packet.phase()==END) return null;
            // During /tick step the client can advance by >10 ticks before
            // its clock is corrected. Use the latest authoritative stage time
            // for expiry, and finish only the received segment. Rebase the
            // local timer so unfreezing cannot play that segment backwards.
            double elapsed;
            if (frozenAt>=0) {
                elapsed=Math.max(shown,Math.max(1L,frozenAt-packet.tick()));
                received=now-elapsed;
            } else elapsed=Math.max(shown,now-received);
            shown=elapsed;
            if (elapsed>=8 || packet.phase()==FLYING && elapsed>4) return null;
            double t=Math.min(1,elapsed);
            var p=start.lerp(packet.center(),t);
            boolean impact=packet.phase()==HIT && t>=1;
            return new Sample(packet.id(),p,packet.velocity(),packet.radius(),first+(packet.age()-first)*t,
                    packet.launch().distanceTo(p),impact?packet.hit():null,impact?elapsed-1:0);
        }
    }

    void reset() {
        for (var lane:lanes) lane.packet=null;
        cleared=-1;
    }

    void accept(StormShotPacket packet,long clientTick) {
        if (packet.tick()<cleared) return;
        if (packet.phase()==CLEAR) {
            cleared=packet.tick();
            for (var lane:lanes) if (lane.packet!=null && lane.packet.tick()<=cleared) lane.packet=null;
        } else if (packet.tick()!=cleared || packet.age()==0) {
            lanes[packet.lead()].offer(packet,clientTick);
        }
    }

    Sample sample(int lead,double now) { return sample(lead,now,-1); }
    Sample sample(int lead,double now,long frozenAt) { return lanes[lead].sample(now,frozenAt); }
}
