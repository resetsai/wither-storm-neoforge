package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Visual-only first opaque intersections on the five 24-sided optical sheets.
 * Unknown/remote cells are never loaded. Only an observed hit shortens a rail. */
final class StormLightClips {
    private static final int SIDES=StormMouth.SIDES;
    private static final int EDGES=5*SIDES;
    final float[] filaments=new float[StormHeart.SIDES*StormHeart.SHELLS];
    final float[] ends=new float[EDGES+1];
    private final Vector3d temp=new Vector3d();
    private ClientLevel level;
    private boolean unsupported;
    void reset() { unsupported=false; }
    private Vec3 a,b;
    private int budget;
    private static final Vec3 UNKNOWN=Vec3.ZERO;

    private Vec3 intersect(BlockPos pos) {
        if (--budget<0) return UNKNOWN;
        if (level.isOutsideBuildHeight(pos)) return null;
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        if (chunk==null) return null;
        var state=chunk.getBlockState(pos);
        if (state.isAir() || !state.canOcclude() || state.getBlock().hasDynamicShape()) return null;
        var hit=state.getOcclusionShape(EmptyBlockGetter.INSTANCE,pos).clip(a,b,pos);
        return hit==null?null:hit.getLocation();
    }
    // Restrict tracing to a sphere around the observer. There is deliberately
    // no query beyond the local visibility budget or through terrain loading.
    private float trace(Vec3 eye,Vec3 far,Vec3 camera,float low,float high) {
        double dx=far.x-eye.x,dy=far.y-eye.y,dz=far.z-eye.z;
        double xx=camera.x-eye.x,yy=camera.y-eye.y,zz=camera.z-eye.z;
        double len=dx*dx+dy*dy+dz*dz;
        if (len<1.e-10 || budget<0) return 1;
        double mid=(xx*dx+yy*dy+zz*dz)/len;
        double off=xx*xx+yy*yy+zz*zz-mid*mid*len;
        if (off>64*64) return 1;
        double range=Math.sqrt((64*64-off)/len);
        double start=Math.max(0,mid-range),end=Math.min(1,mid+range);
        if (start>=end) return 1;
        a=eye.lerp(far,start);
        b=eye.lerp(far,end);
        if (Math.min(a.y,b.y)>=level.getMaxBuildHeight() || Math.max(a.y,b.y)<level.getMinBuildHeight()) return 1;
        var hit=BlockGetter.traverseBlocks(a,b,this,StormLightClips::intersect,ignored->UNKNOWN);
        return hit==UNKNOWN?1:low+(high-low)*(float)Math.sqrt(eye.distanceToSqr(hit)/len);
    }

    private Vec3 place(Vec3 origin,Quaterniond q,double x,double y,double z) {
        q.transform(temp.set(x,y,z));
        return origin.add(temp.x,temp.y,temp.z);
    }
    void sample(ClientLevel world,Vec3 cam,StormPacket stage,StormFrame frame,int i,
                StormLightShape shape,float length) {
        var m=shape.mouth();
        java.util.Arrays.fill(filaments,1f);
        java.util.Arrays.fill(ends,1f);
        ends[EDGES]=m.patches.size()*4;
        if (world==null || unsupported || Boolean.getBoolean("witherstorm.noClip")) return;
        var h=frame.rig().head(i);
        var q=new Quaterniond(frame.rotation()).mul(frame.orientation(h.group(),1)).mul(h.basis());
        var p=frame.eye(i).div(stage.divisor());
        var origin=Vec3.atLowerCornerOf(stage.origin()).add(p.x,p.y,p.z);
        double radius=shape.aperture(),slope=shape.spread()/shape.length();
        double unit=radius/m.radii[0];
        float throat=Math.min(.18f,(float)(3.8*radius/length));
        var v=cam.subtract(origin);
        var forward=frame.forward(i);
        var along=v.x*forward.x+v.y*forward.y+v.z*forward.z;
        if (along< -64-radius || along>length+64) return;
        var reach=64+1.6*radius+.25*Math.max(0,along+64);
        if (v.lengthSqr()-along*along>reach*reach) return;
        if (cam.y>=world.getMaxBuildHeight()+64 || cam.y<world.getMinBuildHeight()-64) return;
        budget=64_000;
        level=world;
        try {
            for (int j=0;j<EDGES;j++) {
                int layer=j/SIDES;
                var point=m.ray[layer][j%SIDES];
                double k=m.ratio(layer)/Math.hypot(point.x(),point.y());
                float previous=0;
                var from=place(origin,q,point.x()*unit,point.y()*unit,point.z()*unit);
                for (int s=1;s<=3;s++) {
                    float t=(s==1?.5f*throat:s==2?throat:1f);
                    double blend=s==1?.46875:1;
                    double factor=(radius+slope*t*length)*((1-blend)/m.radii[0]+blend*k);
                    var to=place(origin,q,point.x()*factor,point.y()*factor,t*length+point.z()*unit*(1-blend));
                    var clip=trace(from,to,cam,previous,t);
                    if (clip<1) {
                        ends[j]=clip;
                        break;
                    }
                    previous=t;
                    from=to;
                }
            }
            for (int j=0;j<filaments.length;j++) {
                double theta=j%StormHeart.SIDES*(2*Math.PI/StormHeart.SIDES);
                double ratio=StormHeart.ratio(j/StormHeart.SIDES);
                double x=Math.cos(theta)*ratio,y=Math.sin(theta)*ratio;
                double near=.148*radius,far=near+length*.0028;
                var from=place(origin,q,x*near,y*near,0);
                var to=place(origin,q,x*far,y*far,length);
                float t=trace(from,to,cam,0,1);
                filaments[j]=t;
            }
        } catch (RuntimeException badShape) {
            // A modded occlusion shape may require a richer view of the world.
            // Revert just this overlay to the ordinary depth test until reload.
            java.util.Arrays.fill(filaments,1f);
            java.util.Arrays.fill(ends,0,EDGES,1f);
            unsupported=true;
            com.mojang.logging.LogUtils.getLogger().warn("Opaque light stops disabled until reload",badShape);
        } finally {
            level=null;
            a=b=null;
        }
    }
}
