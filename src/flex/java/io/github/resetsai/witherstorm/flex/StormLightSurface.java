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
    private static final int MAX_STEPS=12_288;
    private static final BlockPos UNKNOWN=new BlockPos(0,Integer.MIN_VALUE,0);
    private final Vector3f vertex=new Vector3f();
    private ClientLevel level;
    private int budget;

    private BlockState cell(BlockPos p) {
        var chunk=level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4);
        return chunk==null?null:chunk.getBlockState(p);
    }

    // All rays that end on this face patch stay in this axis-aligned box.
    // The target plane itself is excluded. Read the loaded sections on every
    // draw; a single unknown/filled voxel falls back to actual per-face rays.
    private boolean open(Vec3 eye, Vec3 onFace, Vec3 normal, int tiles) {
        double ex=normal.x==0?tiles+.5:0;
        double ey=normal.y==0?tiles+.5:0;
        double ez=normal.z==0?tiles+.5:0;
        int x0=(int)Math.floor(Math.min(eye.x,onFace.x-ex)-1e-6);
        int y0=(int)Math.floor(Math.min(eye.y,onFace.y-ey)-1e-6);
        int z0=(int)Math.floor(Math.min(eye.z,onFace.z-ez)-1e-6);
        int x1=(int)Math.floor(Math.max(eye.x,onFace.x+ex)+1e-6);
        int y1=(int)Math.floor(Math.max(eye.y,onFace.y+ey)+1e-6);
        int z1=(int)Math.floor(Math.max(eye.z,onFace.z+ez)+1e-6);
        if (normal.x>0) x0=(int)onFace.x;
        if (normal.y>0) y0=(int)onFace.y;
        if (normal.z>0) z0=(int)onFace.z;
        if (normal.x<0) x1=(int)onFace.x-1;
        if (normal.y<0) y1=(int)onFace.y-1;
        if (normal.z<0) z1=(int)onFace.z-1;
        y0=Math.max(level.getMinBuildHeight(),y0);
        y1=Math.min(level.getMaxBuildHeight()-1,y1);
        if ((long)(x1-x0+1)*(y1-y0+1)*(z1-z0+1)>320_000) return false;
        int remaining=12_288;
        for (int cx=x0>>4;cx<=x1>>4;cx++) for (int cz=z0>>4;cz<=z1>>4;cz++) {
            var chunk=level.getChunkSource().getChunkNow(cx,cz);
            if (chunk==null) return false;
            for (int cy=y0>>4;cy<=y1>>4;cy++) {
                var section=chunk.getSection(chunk.getSectionIndex(cy<<4));
                if (section.hasOnlyAir()) continue;
                int sx=Math.max(0,x0-(cx<<4)),ex1=Math.min(15,x1-(cx<<4));
                int sy=Math.max(0,y0-(cy<<4)),ey1=Math.min(15,y1-(cy<<4));
                int sz=Math.max(0,z0-(cz<<4)),ez1=Math.min(15,z1-(cz<<4));
                int count=(ex1-sx+1)*(ey1-sy+1)*(ez1-sz+1);
                if (count>remaining) return false;
                remaining-=count;
                for (int y=sy;y<=ey1;y++) for (int z=sz;z<=ez1;z++) for (int x=sx;x<=ex1;x++)
                    if (!section.getBlockState(x,y,z).isAir()) return false;
            }
        }
        return true;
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
        double radius=Math.min(22,(beam.aperture()+center.distanceTo(eye)*beam.spread()/beam.length())*.91);
        double envelope=Math.clamp((48-camera.distanceTo(center))*.125,0,1);
        double energy=envelope*incidence*beam.power()*(.49+.30*beam.boost());
        int tiles=Math.min(20,(int)Math.ceil(radius+.71));
        boolean common=tiles>=6 && open(eye,solidCenter.add(normal.scale(.5)),normal,tiles);
        if (!common) {
            // Reserve the central part of the footprint first. Reduce a large
            // footprint smoothly when a long ray would exhaust the fallback.
            double estimate=1+Math.abs(eye.x-center.x)+Math.abs(eye.y-center.y)+
                    Math.abs(eye.z-center.z)+radius*1.5;
            radius=Math.min(radius,Math.sqrt((double)budget/(Math.PI*estimate)));
            tiles=Math.min(tiles,(int)Math.ceil(radius+.71));
        }
        int parts=radius<4 ? Math.clamp((int)Math.ceil(2.5/radius),2,16):1;
        var cursor=new BlockPos.MutableBlockPos();
        double shiftU=solidCenter.subtract(center).dot(u);
        double shiftV=solidCenter.subtract(center).dot(v);
        double inv=1/(radius*radius);
        double cutoff=(radius+.71)*(radius+.71);
        var modelView=event.getModelViewMatrix();
        var projection=event.getProjectionMatrix();
        int cells=(2*tiles+1)*(2*tiles+1);
        for (int n=0;n<cells;n++) {
            int i=OFFSET[n*2],j=OFFSET[n*2+1];
            double baseU=i+shiftU,baseV=j+shiftV;
            if (baseU*baseU+baseV*baseV>cutoff) continue;
            cursor.set(block.getX()+(int)(u.x*i+v.x*j),block.getY()+(int)(u.y*i+v.y*j),
                    block.getZ()+(int)(u.z*i+v.z*j));
            if (!solid(cursor)) continue;
            double x=cursor.getX()+.5+normal.x*.5;
            double y=cursor.getY()+.5+normal.y*.5;
            double z=cursor.getZ()+.5+normal.z*.5;
            if (!common) {
                if (budget<=0) break;
                var adjacent=cell(cursor.relative(face));
                if (adjacent==null || !adjacent.isAir()) continue;
                if (n!=0 && !first(eye,new Vec3(x,y,z).subtract(normal.scale(.01))).equals(cursor)) continue;
            }
            x+=normal.x*.001-camera.x;
            y+=normal.y*.001-camera.y;
            z+=normal.z*.001-camera.z;
            // Small contacts need interior samples even on a single block.
            for (int a=0;a<parts;a++) for (int b=0;b<parts;b++) for (int k=0;k<4;k++) {
                double du=(a+(k==0||k==3?0.:1.))/parts-.5;
                double dv=(b+(k<2?0.:1.))/parts-.5;
                double su=baseU+du,sv=baseV+dv;
                double f=Math.clamp(1-(su*su+sv*sv)*inv,0,1);
                int alpha=(int)Math.round(255*energy*f*f*(2.5-1.5*f));
                vertex.set((float)(x+du*u.x+dv*v.x),(float)(y+du*u.y+dv*v.y),(float)(z+du*u.z+dv*v.z));
                modelView.transformPosition(vertex);
                StormDepth.project(projection,vertex);
                writer.vertex(vertex.x,vertex.y,vertex.z,alpha<<24 | 0xfe91ff);
            }
        }
    }

    private static final byte[] OFFSET=nearestFirst();
    private static byte[] nearestFirst() {
        var order=new byte[2*41*41];
        int n=0;
        for (int ring=0;ring<=20;ring++) for (int i=-ring;i<=ring;i++) for (int j=-ring;j<=ring;j++) {
            if (Math.max(Math.abs(i),Math.abs(j))!=ring) continue;
            order[n++]=(byte)i;
            order[n++]=(byte)j;
        }
        return order;
    }
}
