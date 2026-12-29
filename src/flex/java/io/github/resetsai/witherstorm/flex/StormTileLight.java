package io.github.resetsai.witherstorm.flex;

import java.util.Arrays;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

/** Read-only host light for near opaque faces. Scoped to one pack draw on the render thread. */
final class StormTileLight {
    private static final boolean ENABLED=!Boolean.getBoolean("witherstorm.noHostLight");
    static final StormTileLight ACTIVE=new StormTileLight();
    private final Matrix4f inverse=new Matrix4f();
    private final Vector3f center=new Vector3f();
    private final BlockPos.MutableBlockPos cell=new BlockPos.MutableBlockPos();
    private final long[] keys=new long[4096];
    private final int[] light=new int[keys.length];
    private final long[] columns=new long[64];
    private final boolean[] ready=new boolean[columns.length];
    private ClientLevel host;
    private Vec3 eye;

    void begin(ClientLevel level,Vec3 camera,Matrix4fc view) {
        if (!ENABLED || level==null) return;
        inverse.set(view).invert();
        if (!inverse.isFinite()) return;
        Arrays.fill(keys,Long.MIN_VALUE);
        Arrays.fill(columns,Long.MIN_VALUE);
        eye=camera;
        host=level;
    }

    void end() {
        host=null;
        eye=null;
    }

    // lightOnInSection in 1.21.1 checks column availability. A chunk can
    // arrive before its light, so getChunkNow alone is not enough here.
    private boolean ready(int cx,int cz) {
        int i=(cx&7)|((cz&7)<<3);
        long column=((long)cx<<32)|(cz&0xffffffffL);
        if (columns[i]!=column) {
            columns[i]=column;
            ready[i]=host.getChunkSource().getChunkNow(cx,cz)!=null
                    && host.getLightEngine().lightOnInSection(SectionPos.of(cx,0,cz));
        }
        return ready[i];
    }

    int sample(Vector3f[] face,Vector3f normal,int original) {
        if (host==null) return original;
        // An outward offset samples the cell immediately in front of the
        // projected face. It never moves a vertex or creates a light source.
        if (!StormAtlas.lightPosition(inverse,face,normal,center)) return original;
        cell.set(eye.x+center.x,eye.y+center.y,eye.z+center.z);
        int x=cell.getX(),y=cell.getY(),z=cell.getZ();
        if (host.isOutsideBuildHeight(y) || !ready(x>>4,z>>4)) return original;
        int i=(x*37 ^ y*821 ^ z*1693)&(keys.length-1);
        long key=cell.asLong();
        if (keys[i]!=key) {
            keys[i]=key;
            light[i]=LightTexture.pack(host.getBrightness(LightLayer.BLOCK,cell),host.getBrightness(LightLayer.SKY,cell));
        }
        int received=light[i];
        return LightTexture.pack(Math.max(LightTexture.block(original),LightTexture.block(received)),LightTexture.sky(received));
    }
}
