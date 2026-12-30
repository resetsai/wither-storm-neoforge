package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;

/** A switch is two actual material samples on one accepted endpoint.
 * The old source finishes its own swept step. Only after both agree does
 * the new chart get to provide the next contact. Never guess a partner. */
final class StormJoin {
    static final int MAX_SHIFT=6;
    private static final double EPS=1e-5;

    /** Outgoing endpoint and one synchronized arrival. Never reinterpret
     * an arriving chart as earlier support for a missing material packet. */
    record Pending(java.util.List<StormSupport> outgoing,StormSupport arrival) {
        Pending {
            outgoing=java.util.List.copyOf(outgoing);
            if (outgoing.isEmpty() || !paired(outgoing.getLast(),arrival))
                throw new IllegalArgumentException("Unpaired endpoint");
        }

        StormSupport endpoint() { return outgoing.getLast(); }

        boolean available(StormSupport previous, StormSupport requested) {
            return requested==arrival && previous!=null && arrival.tick()-previous.tick()<=3
                    && StormSupport.chain(outgoing,previous,endpoint(),ignored->{});
        }
    }

    static boolean overlapMatches(StormSupport a,StormSupport b) {
        var left=a.cells().grid;
        var right=b.cells().grid;
        int x0=Math.max(left.x0(),right.x0()),y0=Math.max(left.y0(),right.y0()),z0=Math.max(left.z0(),right.z0());
        int x1=Math.min(left.x1(),right.x1())-1,y1=Math.min(left.y1(),right.y1())-1,z1=Math.min(left.z1(),right.z1())-1;
        if (x0>x1 || y0>y1 || z0>z1) return false;
        int owner=-1;
        for (var p:BlockPos.betweenClosed(x0,y0,z0,x1,y1,z1)) {
            if (a.realState(p)!=b.realState(p)) return false;
            if (a.state(p)==0) continue;
            int group=a.group(p);
            if (group<0 || group!=b.group(p) || owner>=0 && owner!=group) return false;
            owner=group;
        }
        return owner>=0;
    }

    static boolean paired(StormSupport a,StormSupport b) {
        if (a==null || b==null || a.cells().site==null || b.cells().site==null
                || a.cells().site.equals(b.cells().site)
                || a.mode()!=StormPacket.Mode.LIVE || b.mode()!=StormPacket.Mode.LIVE
                || !a.id().equals(b.id()) || a.epoch()!=b.epoch() || a.tick()!=b.tick()
                || a.frame()==null || a.frame()!=b.frame() || !a.origin().equals(b.origin())) return false;
        var offset=a.cells().site.subtract(b.cells().site);
        if (Math.abs(offset.getX())>MAX_SHIFT || Math.abs(offset.getY())>MAX_SHIFT
                || Math.abs(offset.getZ())>MAX_SHIFT) return false;
        return overlapMatches(a,b);
    }

    // Share the verified target chart only within this endpoint. The swept
    // movement, occupied body and foot witness are always checked per actor.
    static final class Landing {
        private StormSupport previous,arrival;
        private ContactGrid<StormChart> target;

        boolean test(StormSupport old,ContactGrid<?> grid,StormSupport next,AABB body) {
            if (grid==null || old==null || next==null) return false;
            if (previous!=old || arrival!=next) {
                previous=old;
                arrival=next;
                target=null;
                if (!paired(old,next)) return false;
                var material=StormFloor.material(next);
                if (material==null) return false;
                var chart=new StormChart(next,material);
                if (!chart.positive(material,chart)) return false;
                target=new ContactGrid<>(material,chart);
            }
            return target!=null && lands(old,grid,next,target,body);
        }
    }

    private static boolean lands(StormSupport old,ContactGrid<?> oldGrid,StormSupport next,
                                 ContactGrid<StormChart> nextGrid,AABB body) {
        var left=new SurfaceMotion(oldGrid);
        if (!covered(old,next,oldGrid,body) || !covered(old,next,nextGrid,body)) return false;
        var right=new SurfaceMotion(nextGrid);
        var first=left.support(body,EPS,EPS);
        var second=right.support(body,EPS,EPS);
        return first!=null && second!=null && first.cell().equals(second.cell())
                && inner(old,first.cell()) && inner(next,first.cell())
                && first.point().distanceToSqr(second.point())<=EPS*EPS
                && !left.intersects(body.deflate(EPS)) && !right.intersects(body.deflate(EPS));
    }

    private static boolean covered(StormSupport a,StormSupport b,ContactGrid<?> grid,AABB body) {
        var area=body.inflate(EPS);
        for (var part:grid.parts) if (part.bounds().intersects(area)
                && (!inner(a,part.cell().pos()) || !inner(b,part.cell().pos()))) return false;
        return true;
    }

    private static boolean inner(StormSupport s,BlockPos p) {
        return s.includes(p.offset(-1,-1,-1)) && s.includes(p.offset(1,1,1));
    }

    private StormJoin() {}
}
