package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Collections;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class BodyLatticeTests {
    private static final BodyAngles OPEN=new BodyAngles(-17,-12,6,12,27);
    private static final BlockPos LO=new BlockPos(-36,-2,-7), HI=new BlockPos(47,23,9);

    private static PoseSample pose(Vec3 pivot) {
        var arms=new PairedMotion();
        var q=Collections.<Quaterniondc>nCopies(9,new Quaterniond());
        for (int i=1;i<=360;i++) {
            q=arms.update(i,i<175?Motion.Stage.REACH:Motion.Stage.HOLD,-17,i==301?1:0);
            arms.resolve(true);
        }
        var root=new Quaterniond().rotationY(.12).rotateX(.03);
        return new PoseSample(pivot,q.stream().<Quaterniondc>map(p->new Quaterniond(root).mul(p)).toList(),1);
    }

    @GameTest(template="joint",batch="body_lattice")
    public static void bodyInverse(GameTestHelper h) {
        var sample=pose(new Vec3(12_354_321,178,-10_434_212));
        var first=new BodyLattice(sample,OPEN);
        var next=new BodyLattice(sample,new BodyAngles(-16.7,-11.8,5.9,11.86,26.8));
        var old=GridLayout.TWIN.map(sample,1);
        h.assertTrue(first.safe() && first.safeTo(next) && first.withinStep(next,.22)
                && !first.safeTo(old) && !old.safeTo(first),"bad body envelope");
        var mid=first.between(next,.37);
        int cells=0;
        double error=0,lerp=0;
        for (var p : BlockPos.betweenClosed(LO,HI)) {
            if (!BodyLattice.domain(p)) continue;
            cells++;
            var low=Vec3.atLowerCornerOf(p);
            for (int i=0;i<6;i++) {
                double x=i<2?.13:i<4?.46:.71;
                double y=i<2?.46:.13,z=i<4?.71:.46;
                var point=low.add(x,i%2==0?y:z,i%2==0?z:y);
                var a=first.project(point);
                var b=next.project(point);
                var c=mid.project(point);
                var inv=first.inverseInCell(a,p);
                var between=mid.inverseInCell(c,p);
                h.assertTrue(inv!=null && between!=null,"missing inverse "+p);
                error=Math.max(error,Math.max(inv.distanceTo(point),between.distanceTo(point)));
                lerp=Math.max(lerp,c.distanceTo(a.lerp(b,.37)));
                if (p.getY()<7 || p.getY()<9 && (p.getX()<3 || p.getX()>=10))
                    h.assertTrue(a.equals(old.project(point)),"span changed");
            }
        }
        LogUtils.getLogger().info("BODY_INVERSE cells={} samples={} minDet={} error={} lerp={}",
                cells,12*cells,first.minDet(),error,lerp);
        h.assertTrue(cells==8526 && error<2e-8 && lerp<3e-8,"bad inverse");
        h.succeed();
    }

    @GameTest(template="joint",batch="body_lattice")
    public static void bodyJunction(GameTestHelper h) {
        var sample=pose(new Vec3(100,145,72));
        var map=new BodyLattice(sample,OPEN);
        var rest=new BodyLattice(sample,BodyAngles.REST);
        h.assertTrue(map.safe() && !rest.withinStep(map,.22),"jaw escaped step cap");
        for (var current : new Lattice[]{map,rest.between(map,.3),rest}) {
            for (int x=4;x<=8;x++) {
                for (double d : new double[]{0,.25,.5,.75,1}) {
                    var p=new Vec3(x+d,14,1);
                    var world=current.project(p);
                    for (var cell : new BlockPos[]{new BlockPos(x,13,1),new BlockPos(x,14,0),new BlockPos(x,14,1)}) {
                        var local=current.inverseInCell(world,cell);
                        h.assertTrue(local!=null && local.distanceTo(p)<1e-9,"open seam");
                    }
                }
                for (int z=1;z<=4;z++) for (int y : new int[]{7,14}) {
                    var cell=new BlockPos(x,y,z);
                    for (var face : Facet.box(new AABB(cell),Direction.DOWN)) {
                        var center=current.project(face.center());
                        var avg=current.project(face.a()).add(current.project(face.b())).add(current.project(face.c())).scale(1./3);
                        var local=current.inverseInCell(center,cell.below());
                        h.assertTrue(avg.distanceTo(center)<1e-9 && local!=null && local.distanceTo(face.center())<1e-9,
                                "shared triangle disconnected");
                    }
                }
            }
        }
        var marker=new BlockPos(6,17,2);
        var grid=CellGrid.of(new BlockPos(4,14,-7),new BlockPos(8,23,2),p->
                (p.equals(marker) || p.getZ()<1 && BodyLattice.domain(p)?Blocks.STONE:Blocks.AIR).defaultBlockState());
        var scene=new ProjectedGrid(grid,map);
        var hit=scene.pick(map.project(6.5,17,-7),map.project(6.5,17,3));
        h.assertTrue(hit!=null && hit.pos().equals(marker) && hit.face()==Direction.NORTH,"blocked opening "+hit);
        var tip=new BlockPos(6,14,-7);
        var one=CellGrid.of(tip,tip,p->Blocks.STONE.defaultBlockState());
        var before=new ProjectedGrid(one,rest);
        var after=new ProjectedGrid(one,map);
        var center=Vec3.atCenterOf(tip);
        var box=AABB.ofSize(rest.project(center).lerp(map.project(center),.5),.04,.04,.04);
        h.assertTrue(SweepGuard.hits(before,after,box,Vec3.ZERO)
                && !SweepGuard.hits(before,after,box.move(12,0,0),Vec3.ZERO),"jaw sweep missing");
        h.succeed();
    }

    @GameTest(template="joint",batch="body_lattice")
    public static void bodyBudget(GameTestHelper h) {
        var neutral=new PoseSample(Vec3.ZERO,Collections.nCopies(9,new Quaterniond()),1);
        var rest=new BodyLattice(neutral,BodyAngles.REST);
        int stops=0;
        for (int yaw=12;yaw<=36;yaw+=2) for (int pitch=-6;pitch<=6;pitch+=2) {
            var q=new ArrayList<>(neutral.controls());
            var shoulder=new Quaterniond().rotationY(Math.toRadians(yaw)).rotateZ(Math.toRadians(pitch));
            for (int i=5;i<=8;i++) q.set(i,shoulder);
            var proposed=new PoseSample(Vec3.ZERO,q,1);
            var span=new Lattice(proposed,76,.5,3,GridLayout.TWIN.min(),GridLayout.TWIN.max(),-32,6,1);
            if (!span.safe()) continue;
            var body=new BodyLattice(proposed,new BodyAngles(-17,-12,-6,12,27));
            if (!body.safe()) {
                stops++;
                h.assertTrue(!rest.safeTo(body) && Lattice.accept(rest,body)==rest,"unsafe neck admitted");
            }
        }
        h.assertTrue(stops>0,"missing negative control");
        LogUtils.getLogger().info("BODY_NEGATIVE unsafeNeck={} angles={}",stops,OPEN);
        h.succeed();
    }
}
