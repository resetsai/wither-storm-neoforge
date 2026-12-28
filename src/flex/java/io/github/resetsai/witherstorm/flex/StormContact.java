package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.ArmPath;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Fixed material tracks for one authorization. Owns no world, inventory or motion state. */
final class StormContact {
    private static final int SEGMENTS=64;
    private static final double STEP=5.999;

    // The midpoint of the shared 000--111 body diagonal belongs to the cell's six
    // tetrahedra. Use the same corner bindings as the mesh, including at a seam.
    private record Probe(BlockPos address,StormRig.Skin lo,StormRig.Skin hi) {
        Vec3 world(StormFrame frame,Vec3 origin,int divisor) {
            var a=new Vector3d(address.getX(),address.getY(),address.getZ());
            var b=new Vector3d(a).add(1,1,1);
            frame.deform(lo,a);
            frame.deform(hi,b);
            var p=frame.transform(a.lerp(b,.5));
            return origin.add(p.x/divisor,p.y/divisor,p.z/divisor);
        }
    }

    private record Ranked(Probe probe,double distance,double center) {}

    private final StormRig rig;
    private final Vec3 origin;
    private final int divisor;
    private final List<Probe> tracks;

    StormContact(StormFrame initial,Vec3 origin,int divisor,int group,BlockPos from,BlockPos to) {
        this(initial,origin,divisor,group,AABB.encapsulatingFullBlocks(from,to));
    }

    StormContact(StormFrame initial,Vec3 origin,int divisor,int group,AABB target) {
        check(origin,divisor,group);
        this.origin=origin;
        this.divisor=divisor;
        this.rig=initial.rig();
        var arm=rig.arm(group);
        var aim=target.getCenter().subtract(origin).scale(divisor);
        if (!Double.isFinite(aim.lengthSqr()) || !Double.isFinite(target.getSize()))
            throw new IllegalArgumentException("Invalid contact region");
        var local=initial.toLocal(new Vector3d(aim.x,aim.y,aim.z));
        var tip=end(rig,group);
        var options=new LinkedHashMap<BlockPos,Probe>();
        // An inverse estimate only selects candidates. It never becomes a contact point.
        var guess=nearest(initial,arm,local);
        var rest=arm.point(guess.index).lerp(arm.point(guess.index+1),guess.mix,new Vector3d());
        double radius=Math.max(arm.radius(guess.index),arm.radius(guess.index+1));
        var bounds=rig.design().volume().groups().get(group).bounds();
        if (guess.point.x>=bounds.x0()-1 && guess.point.x<=bounds.x1()+1
                && guess.point.y>=bounds.y0()-1 && guess.point.y<=bounds.y1()+1
                && guess.point.z>=bounds.z0()-1 && guess.point.z<=bounds.z1()+1) {
            var nearest=BlockPos.containing(guess.point.x,guess.point.y,guess.point.z);
            for (var p:BlockPos.betweenClosed(nearest.offset(-1,-1,-1),nearest.offset(1,1,1)))
                add(options,rig,group,p.immutable());
        }
        var radial=new Vector3d(guess.point).sub(rest);
        if (radial.lengthSquared()>1.e-10) radial.normalize();
        else radial.zero();
        for (int i=0;i<=12;i++) {
            var p=new Vector3d(rest).fma(radius*i/8.,radial);
            add(options,rig,group,BlockPos.containing(p.x,p.y,p.z));
        }
        // Keep some coverage around the active wrist if the target is still far away.
        int spread=Math.max(1,(int)Math.round(.72*arm.radius(arm.last())));
        for (var direction:Direction.values()) {
            add(options,rig,group,tip.address.relative(direction));
            add(options,rig,group,tip.address.relative(direction,spread));
        }
        options.remove(tip.address);
        var candidates=new ArrayList<Ranked>(options.size());
        for (var p:options.values()) {
            var point=p.world(initial,origin,divisor);
            candidates.add(new Ranked(p,target.distanceToSqr(point),point.distanceToSqr(target.getCenter())));
        }
        candidates.sort(Comparator.comparingDouble(Ranked::distance).thenComparingDouble(Ranked::center));
        // Leave room for fast movement at full scale. Actual lengths are checked again every tick.
        int travel=group<4 ? 176 : group<10 ? 82 : 54;
        int capacity=Math.min(24,SEGMENTS/(int)Math.ceil(travel/(STEP*divisor)));
        var lanes=new ArrayList<Probe>(capacity);
        lanes.add(tip);
        for (var p:candidates) {
            if (lanes.size()==capacity) break;
            lanes.add(p.probe);
        }
        tracks=List.copyOf(lanes);
    }

    private record Estimate(int index,double mix,Vector3d point) {}

    private static Estimate nearest(StormFrame frame,ArmPath arm,Vector3d target) {
        int g=arm.group(),index=arm.root();
        double mix=0,best=Double.POSITIVE_INFINITY;
        var delta=new Vector3d();
        var off=new Vector3d();
        for (int i=arm.root();i<arm.last();i++) {
            var a=frame.station(g,i);
            delta.set(frame.station(g,i+1)).sub(a);
            double t=Math.clamp(off.set(target).sub(a).dot(delta)/delta.lengthSquared(),0,1);
            double d=off.fma(-t,delta).lengthSquared();
            if (d<best) { best=d; index=i; mix=t; }
        }
        var q=frame.orientation(g,index).nlerp(frame.orientation(g,index+1),mix,new Quaterniond());
        var p=frame.station(g,index).lerp(frame.station(g,index+1),mix,off);
        q.transformInverse(p.negate().add(target));
        return new Estimate(index,mix,p.add(arm.point(index).lerp(arm.point(index+1),mix,delta)));
    }

    private static void check(Vec3 origin,int divisor,int group) {
        if (origin==null || !Double.isFinite(origin.lengthSqr()) || divisor<1 || divisor>128
                || !TendrilCut.group(group)) throw new IllegalArgumentException("Invalid arm or transform");
    }

    private static Probe material(StormRig rig,int group,BlockPos p) {
        int x=p.getX(),y=p.getY(),z=p.getZ();
        var volume=rig.design().volume();
        if (volume.groupAt(x,y,z)!=group || volume.stateAt(x,y,z)==0) return null;
        return new Probe(p,rig.corner(x,y,z),rig.corner(x+1,y+1,z+1));
    }

    private static void add(LinkedHashMap<BlockPos,Probe> options,StormRig rig,int group,BlockPos p) {
        options.computeIfAbsent(p,key->material(rig,group,key));
    }

    private static Probe end(StormRig rig,int group) {
        var p=rig.design().volume().groups().get(group).path().getLast();
        return Objects.requireNonNull(material(rig,group,new BlockPos(p.x(),p.y(),p.z())),"Missing tip material");
    }

    static Vec3 tip(StormFrame frame,Vec3 origin,int divisor,int group) {
        check(origin,divisor,group);
        return end(frame.rig(),group).world(frame,origin,divisor);
    }

    Vec3 grip(StormFrame frame) {
        if (frame.rig()!=rig) throw new IllegalArgumentException("Wrong material binding");
        return tracks.getFirst().world(frame,origin,divisor);
    }

    List<BlockPos> sources() { return tracks.stream().map(Probe::address).toList(); }

    /** Empty signals failure. Never skip a prefix or change material lanes mid-permit. */
    List<List<TendrilCut.Sweep>> paths(StormFrame before,StormFrame after) {
        if (before==null || after==null || before.rig()!=rig || after.rig()!=rig) return List.of();
        var result=new ArrayList<List<TendrilCut.Sweep>>(tracks.size());
        int remaining=SEGMENTS;
        for (var track:tracks) {
            var a=track.world(before,origin,divisor);
            var b=track.world(after,origin,divisor);
            int steps=Math.max(1,(int)Math.ceil(a.distanceTo(b)/STEP));
            if (steps>remaining) return List.of();
            remaining-=steps;
            var pieces=new ArrayList<TendrilCut.Sweep>(steps);
            Vec3 from=a;
            for (int i=1;i<=steps;i++) {
                Vec3 to=i==steps ? b : a.lerp(b,(double)i/steps);
                var segment=new TendrilCut.Sweep(from,to);
                if (!TendrilTrace.valid(segment)) return List.of();
                pieces.add(segment);
                from=to;
            }
            result.add(List.copyOf(pieces));
        }
        return List.copyOf(result);
    }
}
