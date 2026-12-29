package io.github.resetsai.witherstorm.flex;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Non-world obstacles only veto a path. They never become a paid hit. */
final class StormBarrier {
    static final double CLEAR=Double.POSITIVE_INFINITY;
    private static final double EPS=1.e-6;
    private StormBarrier() {}

    /** One set of small per-block bounds per accepted chart and pose. Do not
     * treat the gap between two separate attachments as a solid wall. */
    static final class Cover {
        private StormFixtures cells;
        private StormFrame frame;
        private AABB[] boxes;
        private AABB total;
        private net.minecraft.core.BlockPos origin;

        double first(StormSupport accepted,StormFrame pose,Vec3 a,Vec3 b,double radius) {
            if (accepted==null || accepted.cells().parts.isEmpty()) return CLEAR;
            if (pose==null) pose=accepted.frame();
            if (pose.rig()!=accepted.frame().rig()) return 0;
            if (pose!=frame || cells!=accepted.cells() || !accepted.origin().equals(origin))
                fill(accepted,pose);
            if (fraction(total,a,b,radius+EPS)>1) return CLEAR;
            double limit=CLEAR;
            for (var bound:boxes) limit=Math.min(limit,fraction(bound,a,b,radius+EPS));
            return limit;
        }
        private void fill(StormSupport s,StormFrame pose) {
            // Work.tick can check a beam before Support.accept receives this pose.
            // Use the already accepted materials in the actual testing frame.
            var surface=s.frame()==pose?s:new StormSupport(s.id(),s.tick(),s.revision(),
                    s.origin(),pose,s.cells(),s.epoch(),s.mode());
            var byCell=new AABB[s.cells().parts.size()];
            int n=0;
            AABB all=null;
            for (var part:s.cells().parts.entrySet()) {
                var pos=part.getKey();
                var v=surface.corner(pos,0);
                double x=v.x,y=v.y,z=v.z,xx=x,yy=y,zz=z;
                for (int i=1;i<8;i++) {
                    v=surface.corner(pos,i);
                    x=Math.min(x,v.x); y=Math.min(y,v.y); z=Math.min(z,v.z);
                    xx=Math.max(xx,v.x); yy=Math.max(yy,v.y); zz=Math.max(zz,v.z);
                }
                // Like a native sight ray, treat the whole occupied cell as opaque.
                var box=new AABB(x,y,z,xx,yy,zz);
                if (part.getValue().state().hasLargeCollisionShape()) box=box.inflate(1);
                byCell[n++]=box;
                all=all==null?box:all.minmax(box);
            }
            cells=s.cells();
            origin=s.origin();
            boxes=byCell;
            frame=pose;
            total=all;
        }
    }

    static double first(ServerLevel world,StormFrame frame,Vec3 a,Vec3 b,double radius) {
        double t=StormSupport.obstacle(world,frame,a,b,radius);
        var rig=FlexRig.find(world);
        if (rig!=null && rig.projected()!=null)
            t=Math.min(t,fraction(rig.projected().bounds,a,b,radius+EPS));
        var spaces=SubLevelContainer.getContainer(world);
        if (spaces.getLoadedCount()>512) return 0;
        StormPlotTrace trace=null;
        for (var body:spaces.getAllSubLevels()) {
            // Cached world bounds can lag a freshly assembled or translated plot.
            var pose=body.logicalPose();
            var bounds=body.getPlot().getBoundingBox();
            var plot=new AABB(bounds.minX(),bounds.minY(),bounds.minZ(),
                    bounds.maxX()+1.,bounds.maxY()+1.,bounds.maxZ()+1.).inflate(StormPlotTrace.PAD+1);
            // World and plot axes are both separating axes. A rotated local
            // enclosure alone can swallow a perfectly clear parallel lane.
            double before=0;
            if (radius>0) {
                before=fraction(new BoundingBox3d(plot).transform(pose).toMojang(),a,b,radius+EPS);
                if (before>1) continue;
            }
            var start=pose.transformPositionInverse(a);
            var end=pose.transformPositionInverse(b);
            double rx=0,ry=0,rz=0;
            if (radius>0) {
                // The projectile is a world-axis-aligned cube. Rotate its complete
                // cross section to plot space and keep a conservative enclosure.
                var box=new BoundingBox3d(new AABB(a,a).inflate(radius)).transformInverse(pose).toMojang();
                rx=box.getXsize()*.5; ry=box.getYsize()*.5; rz=box.getZsize()*.5;
                plot=plot.inflate(rx,ry,rz);
            }
            double veto=Math.max(before,fraction(plot,start,end,EPS));
            if (veto>1 || veto>=t) continue;
            if (trace==null) trace=new StormPlotTrace(spaces,a,b,radius);
            t=Math.min(t,trace.first(body,start,end,rx,ry,rz,veto));
        }
        return t;
    }

    // Closed interval. Contact on an edge or at the endpoint cannot grant passage.
    static double fraction(AABB b,Vec3 from,Vec3 to,double pad) {
        double start=0, end=1;
        for (int i=0;i<3;i++) {
            double a=i==0?from.x:i==1?from.y:from.z;
            double delta=(i==0?to.x:i==1?to.y:to.z)-a;
            double lo=(i==0?b.minX:i==1?b.minY:b.minZ)-pad-a;
            double hi=(i==0?b.maxX:i==1?b.maxY:b.maxZ)+pad-a;
            if (delta==0) {
                if (lo>0 || hi<0) return CLEAR;
            } else {
                start=Math.max(start,(delta>0?lo:hi)/delta);
                end=Math.min(end,(delta>0?hi:lo)/delta);
                if (start>end) return CLEAR;
            }
        }
        return Double.isFinite(start)?start:0;
    }
}
