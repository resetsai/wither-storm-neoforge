package io.github.resetsai.witherstorm.flex.motion;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Locale;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Cross-check continuous jaw stops against the normal, full-volume game query.
 * This test does not call the continuous solver to determine voxel overlap. */
public final class StormBiteAudit {
    private static final int[][] SITES={
        {1,-64,-478,894},{1,-25,-477,1008},{1,18,-477,1008},{1,6,-477,1008},
        {1,93,-488,996},{0,-277,-279,929},{2,304,-344,935},{1,-43,-464,990},{1,6,-477,995}
    };
    private static final int[] HEIGHTS={1,7,10,12,14,18,20,22,24,26,28,30,32};

    private static void check(boolean ok,String why) {
        if (!ok) throw new AssertionError(why);
    }

    private static void verifyPoint(StormRig rig,int head,int x,int y,int z,StormBite.Stop stop) {
        var p=stop.touch();
        var mount=rig.head(head);
        var axis=mount.basis().transform(new Vector3d(1,0,0)).normalize();
        var angle=new Quaterniond().rotationAxis(mount.angle(stop.gape()),axis.x,axis.y,axis.z);
        var local=angle.transformInverse(new Vector3d(p.from()).sub(mount.hinge())).add(mount.hinge());
        int group=11+2*head;
        var volume=rig.design().volume();
        check(Math.floor(local.x)==p.x() && Math.floor(local.y)==p.y() && Math.floor(local.z)==p.z()
                && volume.groupAt(p.x(),p.y(),p.z())==group,"Missed material cell "+p);
        var frame=rig.frame(StormScore.closure(0,head,stop.gape()));
        var world=frame.project(rig.bind(group,local.x,local.y,local.z),local);
        check(world.distance(p.from())<1.e-7,"Witness and skin disagree "+p);
        check(p.px()>x && p.px()<x+1 && p.pz()>z && p.pz()<z+1 && p.from().y()<y
                && p.from().distance(p.px(),y,p.pz())<.002001,"Non-upward or remote witness "+p);
    }

    public static void main(String[] args) throws Exception {
        var rig=new StormRig(StormDesign.from(Path.of(args[0])));
        var counts=new EnumMap<StormBite.Kind,Integer>(StormBite.Kind.class);
        int[] pinch=new int[3];
        int queries=0;
        double rear=0,front=0;
        for (int[] site:SITES) {
            int h=site[0],x=site[1],top=site[2],z=site[3];
            var jaw=new StormBite(rig,h);
            for (int height:HEIGHTS) {
                int y=top-height;
                var hit=jaw.close(x,y,z,height);
                counts.merge(hit.kind(),1,Integer::sum);
                boolean captured=hit.kind()==StormBite.Kind.PINCH;
                String where=" site="+Arrays.toString(site)+" height="+height+" stop="+hit;
                check(captured==(hit.touch()!=null),"Incorrect debit witness"+where);
                double g=hit.gape();
                check(g>=jaw.limit() && g<=1,"Outside range"+where);
                if (x==93 && height==12)
                    check(hit.kind()==StormBite.Kind.BRUSH,"Missed dark tooth bed"+where);
                if (hit.kind()==StormBite.Kind.INITIAL || hit.kind()==StormBite.Kind.UNCERTAIN) continue;
                double e=1.e-6;
                var lo=new Vector3d(x+e,y+e,z+e);
                var hi=new Vector3d(x+1-e,top-e,z+1-e);
                for (double step:new double[]{1,(1+g)*.5,Math.min(1,g+.001),g}) {
                    var pose=StormScore.closure(0,h,step);
                    var result=StormSpatial.box(rig.frame(pose),lo,hi);
                    queries++;
                    check(result.clear(),"Early contact at "+step+where+" actual="+result);
                }
                if (!captured) continue;
                pinch[h]++;
                verifyPoint(rig,h,x,y,z,hit);
                var past=rig.frame(StormScore.closure(0,h,Math.max(jaw.limit(),g-.002)));
                var crossed=StormSpatial.box(past,lo,hi);
                queries++;
                check(crossed.hit()!=null && crossed.hit().group()==11+2*h,"False stop"+where);
                if (x==-64 && height==24) rear=g;
                if (x==-25 && height==24) front=g;
            }
        }
        check(Arrays.equals(pinch,new int[]{4,31,1}),"Unaudited closure distribution "+counts);
        check(rear>.69 && rear<.70 && front>.13 && front<.14,"Unexpected leverage anchors");
        check(counts.get(StormBite.Kind.CLEAR)==55 && counts.get(StormBite.Kind.BRUSH)==22
                && counts.get(StormBite.Kind.INITIAL)==2 && counts.get(StormBite.Kind.UNCERTAIN)==2,
                "Contact classification changed "+counts);
        var mid=new StormBite(rig,1);
        check(mid.close(-25,-501,1008,23).kind()==StormBite.Kind.BRUSH,"One block gap above a post");
        System.out.printf(Locale.ROOT,"BITE_OK samples=%d queries=%d %s byHead=%s rear=%.6f front=%.6f%n",
                SITES.length*HEIGHTS.length,queries,counts,Arrays.toString(pinch),rear,front);
    }
}
