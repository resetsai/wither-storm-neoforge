package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Collections;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Measured lower boundary. The upper geometry is an independent validation fixture only. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class NeckMotionTests {
    @GameTest(template="joint",timeoutTicks=1040,batch="motion_neck")
    public static void neckLookDown(GameTestHelper h) { new Trial(h,292,-1).run(); }
    @GameTest(template="joint",timeoutTicks=1040,batch="motion_neck")
    public static void neckLookUp(GameTestHelper h) { new Trial(h,296,1).run(); }

    private static final class Trial {
        final GameTestHelper h;
        final ServerLevel world;
        final BlockPos base;
        final int sign;
        final BodyAction action;
        final ArrayList<ChunkPos> tickets=new ArrayList<>();
        final NeckEnvelope.Bounds neck=new NeckEnvelope.Bounds(),jaws=new NeckEnvelope.Bounds();
        final ArrayList<NeckEnvelope.Base> samples=new ArrayList<>();
        final Vector3d pivot=new Vector3d(6.5,14,2.5);
        BodyMotor motor;
        PoseSample pose;
        Lattice map;
        ProjectedGrid scene;
        int age,t;
        boolean done;
        Vector3d[] before,up,down,outer;
        double peak,neckStep,gap,maxUpper,maxYaw;

        Trial(GameTestHelper h,int index,int sign) {
            this.h=h; this.sign=sign;
            world=h.getLevel();
            h.assertTrue(world.getServer() instanceof GameTestServer,"GameTest only");
            base=new BlockPos(1220+96*index,153,69);
            action=new BodyAction(1,1,-17*sign,-12*sign,6,12,27);
        }

        void run() {
            for (int i=1;i<=950;i++) h.runAfterDelay(i,this::tick);
        }

        void start() {
            // Immutable material load fixture, with a 912-cell central weight. No fake entities.
            var cells=CellGrid.of(new BlockPos(-36,-2,-7),new BlockPos(47,23,9),p->{
                int x=p.getX(),y=p.getY(),z=p.getZ();
                if (y==0 && x>=-32 && x<44 && z>=2 && z<=3) return Blocks.STONE.defaultBlockState();
                if (!BodyLattice.domain(p) || y<=0) return Blocks.AIR.defaultBlockState();
                boolean torso=y<=6 && x>=2 && x<=9;
                boolean upper=y>=7 && x>=4 && x<=8 && (z>=1 && z<=4 || z<1 &&
                        (z>=-6 || x==6 && y<=19));
                return (torso || upper ? Blocks.AMETHYST_BLOCK : Blocks.AIR).defaultBlockState();
            });
            var links=Connectivity.analyze(cells,true);
            h.assertTrue(links.rootMass()==1064,"fixture mass");
            pose=new PoseSample(Vec3.atLowerCornerOf(base).add(6,.5,3),Collections.nCopies(9,new Quaterniond()),1);
            motor=new BodyMotor(world,cells,links,pose);
            map=new BodyLattice(pose,BodyAngles.of(action.head()));
            scene=new ProjectedGrid(cells,map);
            h.assertTrue(SweepGuard.obstacle(world,scene,scene)==null,"occupied fixture");
            measure(action.head());
        }

        void tick() {
            if (done) return;
            try {
                h.assertTrue(++age<950,"neck timed out");
                if (age==1) {
                    int cx=base.getX()>>4,cz=base.getZ()>>4;
                    for (int x=cx-3;x<=cx+3;x++) for (int z=cz-2;z<=cz+1;z++)
                        if (world.setChunkForced(x,z,true)) tickets.add(new ChunkPos(x,z));
                }
                if (motor==null) {
                    for (var ticket : tickets) if (!world.isPositionEntityTicking(ticket.getMiddleBlockPosition(150))) return;
                    start();
                }
                if (step()) {
                    finish();
                    h.succeed();
                }
            } catch (RuntimeException | AssertionError failure) {
                if (!done) finish();
                throw failure;
            }
        }

        Vector3d hub(Vector3d p) {
            return pose.middle().transform(p.sub(6,.5,3)).add(pose.start().x,pose.start().y,pose.start().z);
        }

        Vector3d head(Vector3d p,Quaterniond q) {
            return hub(q.transform(p.sub(pivot)).add(pivot));
        }

        double move(Vector3d[] a,Vector3d[] b) {
            double d=0;
            if (a!=null) for (int i=0;i<a.length;i++) d=Math.max(d,a[i].distanceSquared(b[i]));
            return Math.sqrt(d);
        }

        void measure(HeadMotion.Pose p) {
            var q=new Quaterniond().rotationY(Math.toRadians(p.yaw())).rotateX(Math.toRadians(p.pitch()))
                    .rotateZ(-Math.toRadians(p.roll()));
            var inverse=new Quaterniond(pose.middle()).conjugate();
            var lower=new Vector3d[30];
            var vertical=new Vector3d[6];
            for (int x=4;x<=9;x++) for (int z=1;z<=5;z++) {
                var point=map.project(x,7,z).subtract(pose.start());
                if (z==1) {
                    var y=map.project(x,7,z).subtract(map.project(x,6,z));
                    vertical[x-4]=inverse.transform(new Vector3d(y.x,y.y,y.z));
                }
                lower[x-4+6*(z-1)]=inverse.transform(new Vector3d(point.x,point.y,point.z)).add(6,.5,3);
            }
            var bottom=new NeckEnvelope.Base("t"+t,lower,vertical);
            if (t%32==0 || t==401) samples.add(bottom);
            var v=NeckEnvelope.neck(bottom,q,NeckEnvelope.Model.BALANCED);
            for (var point : v) hub(point);
            for (int x=4;x<=9;x++) for (int z=1;z<=5;z++) {
                var a=map.project(x,7,z);
                int i=x-4+48*(z-1);
                for (int j=0;j<=7;j++) {
                    var actual=map.project(x,7+j,z);
                    gap=Math.max(gap,v[i+6*j].distance(actual.x,actual.y,actual.z));
                }
                gap=Math.max(gap,v[i].distance(a.x,a.y,a.z));
                gap=Math.max(gap,v[i+42].distance(head(new Vector3d(x,14,z),q)));
            }
            neck.all(v,6,8,5,4,7,1,"t"+t,before);
            neckStep=Math.max(neckStep,move(before,v));
            before=v;
            var u=NeckEnvelope.jawGrid(18,24,18,p.upper());
            var d=NeckEnvelope.jawGrid(14,16,16,-p.lower());
            for (int z=-7;z<=1;z++) for (int y=14;y<=24;y++) if (y!=17) {
                var cell=map.project(0,y,z);
                int offset=y<=16 ? y-14+3*(z+7) : y-18+7*(z+7);
                var expected=head(new Vector3d(y<=16?d[2*offset]:u[2*offset]),q);
                gap=Math.max(gap,expected.distance(cell.x,cell.y,cell.z));
            }
            for (var point : u) head(point,q);
            for (var point : d) head(point,q);
            jaws.all(u,2,7,9,0,18,-7,"u"+t,up);
            jaws.all(d,2,3,9,0,14,-7,"d"+t,down);
            up=u; down=d;
            // Each jaw is an extrusion in X. At each integer Z the largest displacement is
            // attained on the Y edges. The rigid rear is bounded by the eight outside corners.
            var edges=new ArrayList<Vector3d>();
            for (int x : new int[]{-3,16}) {
                for (int z=-7;z<=1;z++) for (int y : new int[]{14,16,18,24})
                    edges.add(head(NeckEnvelope.jawPoint(x,y,z,y<18?16:18,y<18?-p.lower():p.upper()),q));
                for (int z : new int[]{1,10}) for (int y : new int[]{14,24})
                    edges.add(head(new Vector3d(x,y,z),q));
            }
            var now=edges.toArray(Vector3d[]::new);
            peak=Math.max(peak,move(outer,now));
            outer=now;
            h.assertTrue(neck.safe() && jaws.safe() && gap<1e-8 && neckStep<.22 && peak<.22,"neck t="+t);
        }

        boolean step() {
            ++t;
            if (t==135) h.assertTrue(action.bind(new Vec3(-sign,sign,-4)),"bind after restart");
            boolean hurt=sign<0 && t==391;
            var frame=action.update(t,17*sign,12*sign,false,false,hurt,hurt?-1:0);
            pose=motor.advance(Vec3.atLowerCornerOf(base),frame.controls());
            var next=new BodyLattice(pose,BodyAngles.of(frame.head()));
            h.assertTrue(map.safeTo(next) && map.withinStep(next,.22),"unsafe deck");
            var candidate=new ProjectedGrid(scene.cells,next);
            h.assertTrue(SweepGuard.obstacle(world,scene,candidate)==null,"deck sweep");
            scene=candidate;
            map=next;
            measure(frame.head());
            var result=action.resolve(true);
            h.assertTrue(!result.fire() && result.power()==0,"no target permission");
            if (t>=200) {
                maxYaw=Math.max(maxYaw,Math.abs(result.yaw()));
                maxUpper=Math.max(maxUpper,result.upper());
            }
            if (t<690) return false;
            var closed=NeckEnvelope.sweep(samples,NeckEnvelope.Model.CLOSE,1);
            var balanced=NeckEnvelope.sweep(samples,NeckEnvelope.Model.BALANCED,1);
            LogUtils.getLogger().info("NECK_TRIAL sign={} actual={}/{} jaws={}/{} step={}/{} gap={} "
                    +"closed={}/{} failures={} balanced={}/{} failures={} n={} mix={}/{} maxYaw={} upper={}",
                    sign,Math.sqrt(neck.lo),Math.sqrt(neck.hi),Math.sqrt(jaws.lo),Math.sqrt(jaws.hi),
                    neckStep,peak,gap,Math.sqrt(closed.lo),Math.sqrt(closed.hi),closed.fail,
                    Math.sqrt(balanced.lo),Math.sqrt(balanced.hi),balanced.fail,balanced.n,
                    neck.mixedFailed,jaws.mixedFailed,maxYaw,maxUpper);
            h.assertTrue(maxYaw>16.9 && maxUpper>11.8 && balanced.safe(),"insufficient neck envelope");
            return true;
        }

        void finish() {
            done=true;
            if (motor!=null) motor.close();
            for (var ticket : tickets) world.setChunkForced(ticket.x,ticket.z,false);
            h.assertTrue(motor==null || !motor.live(),"neck leaked a drive");
        }
    }
}
