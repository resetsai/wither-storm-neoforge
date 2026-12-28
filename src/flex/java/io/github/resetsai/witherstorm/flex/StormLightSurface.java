package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormSpatial;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Local, depth-tested incident colour on fully known opaque faces in an active
 * graphics pack. This path cannot edit lightmaps, terrain, or server contacts.
 */
final class StormLightSurface {
    private static final double MAX_TRACE=196;
    private static final int MAX_STEPS=4800;
    private static final BlockPos UNKNOWN=new BlockPos(0,Integer.MIN_VALUE,0);
    private final Vector3f vertex=new Vector3f();
    private ClientLevel level;
    private int budget;

    private BlockState cell(BlockPos p) {
        var chunk=level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4);
        return chunk==null?null:chunk.getBlockState(p);
    }

    private boolean solid(BlockPos p) {
        var state=cell(p);
        return state!=null && !state.getBlock().hasDynamicShape() && !state.hasBlockEntity()
                && state.isSolidRender(EmptyBlockGetter.INSTANCE,p)
                && state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,p);
    }

    private BlockPos stop(BlockPos p) {
        if (--budget<0) return UNKNOWN;
        if (level.isOutsideBuildHeight(p)) return null;
        var state=cell(p);
        return state==null?UNKNOWN:state.isAir()?null:p.immutable();
    }
    // Ignore only empty space strictly outside world build limits. Unknown
    // chunks, unloaded states and partial shapes do not transmit the local pass.
    private BlockPos first(Vec3 eye,Vec3 end) {
        double dy=end.y-eye.y;
        double entry=0,exit=1;
        double low=level.getMinBuildHeight(),high=level.getMaxBuildHeight();
        if (Math.abs(dy)<1.e-9) {
            if (eye.y<low || eye.y>=high) return UNKNOWN;
        } else {
            double a=(low-eye.y)/dy,b=(high-eye.y)/dy;
            entry=Math.max(0,Math.min(a,b));
            exit=Math.min(1,Math.max(a,b));
        }
        if (entry>=exit || budget<=0) return UNKNOWN;
        double length=eye.distanceTo(end);
        if (length<.05) return UNKNOWN;
        exit=Math.min(exit,entry+MAX_TRACE/length);
        return BlockGetter.traverseBlocks(eye.lerp(end,entry),eye.lerp(end,exit),this,
                StormLightSurface::stop,ignored->UNKNOWN);
    }

    private static Vec3 vec(Vector3d v) { return new Vec3(v.x,v.y,v.z); }

    void collect(ClientLevel level,StormFrame frame,StormPacket stage,RenderLevelStageEvent event,
                 int head,StormLightShape beam,StormLightRings.Sink writer) {
        this.level=level;
        budget=MAX_STEPS;
        try {
            shade(frame,stage,event,head,beam,writer);
        } finally {
            this.level=null;
        }
    }
    private void shade(StormFrame frame,StormPacket stage,RenderLevelStageEvent event,int head,
                       StormLightShape beam,StormLightRings.Sink writer) {
        double scale=stage.divisor();
        var camera=event.getCamera().getPosition();
        var origin=Vec3.atLowerCornerOf(stage.origin());
        var local=frame.eye(head);
        var eye=vec(local).scale(1/scale).add(origin);
        var axis=frame.forward(head);
        var end=eye.add(vec(axis).scale(beam.length()+.01));
        var block=first(eye,end);
        if (block==UNKNOWN || !solid(block)) return;
        var hit=Shapes.block().clip(eye,end,block);
        if (hit==null || hit.isInside()) return;
        var center=hit.getLocation();
        var face=hit.getDirection();
        var normal=Vec3.atLowerCornerOf(face.getNormal());
        double incidence=-normal.dot(vec(axis));
        if (incidence<.08 || normal.dot(camera.subtract(center))<=0 || camera.distanceToSqr(center)>48*48) return;
        // The visible eye surface and the camera may be on opposite sides of a
        // bent arm. Check the actual posed source mesh along the incoming line.
        var start=new Vector3d(local).fma(.0001,axis);
        var contact=new Vector3d(local).fma(center.distanceTo(eye)*scale,axis);
        if (!StormSpatial.beam(frame,start,contact).clear()) return;
        var u=face.getAxis()==Direction.Axis.X ? new Vec3(0,0,1):new Vec3(1,0,0);
        var v=normal.cross(u);
        var solidCenter=Vec3.atCenterOf(block);
        double radius=Math.clamp((beam.aperture()+center.distanceTo(eye)*.12)*.28,.72,2.52);
        double envelope=Math.clamp((48-camera.distanceTo(center))*.125,0,1);
        double energy=envelope*incidence*beam.power()*(.40+.41*beam.boost());
        for (int ring=0;ring<=2;ring++) for (int i=-ring;i<=ring;i++) for (int j=-ring;j<=ring;j++) {
            if (Math.max(Math.abs(i),Math.abs(j))!=ring || budget<=0) continue;
            var target=solidCenter.add(u.scale(i)).add(v.scale(j));
            var cell=BlockPos.containing(target);
            if (!solid(cell)) continue;
            var adjacent=cell(cell.relative(face));
            if (adjacent==null || !adjacent.isAir()) continue;
            var midpoint=target.add(normal.scale(.5));
            if (center.distanceTo(midpoint)>radius+.6) continue;
            if (ring!=0 && !first(eye,midpoint.subtract(normal.scale(.01))).equals(cell)) continue;
            for (int k=0;k<4;k++) {
                var point=midpoint.add(u.scale(k==0||k==3?-.5:.5)).add(v.scale(k<2?-.5:.5));
                var relative=point.add(normal.scale(.001)).subtract(camera);
                double f=Math.clamp(1-point.distanceToSqr(center)/(radius*radius),0,1);
                int alpha=(int)Math.round(255*energy*f*f);
                vertex.set((float)relative.x,(float)relative.y,(float)relative.z);
                event.getModelViewMatrix().transformPosition(vertex);
                StormDepth.project(event.getProjectionMatrix(),vertex);
                writer.vertex(vertex.x,vertex.y,vertex.z,alpha<<24 | 0xfe91ff);
            }
        }
    }
}
