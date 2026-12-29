package io.github.resetsai.witherstorm.flex;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Narrow an intersecting rigid hull using resident blocks only. One budget
 * covers every plot on this segment. A missing column or exhausted budget
 * leaves the conservative hull veto in force. */
final class StormPlotTrace {
    static final double PAD=1./16;
    private int columns=64;
    private int cells;
    private final SubLevelContainer spaces;
    private final Vec3 a,b;
    private final double radius;

    StormPlotTrace(SubLevelContainer spaces,Vec3 a,Vec3 b,double radius) {
        this.spaces=spaces;
        this.a=a;
        this.b=b;
        this.radius=radius;
        cells=radius>0?65536:4096;
    }

    double first(SubLevel body,Vec3 from,Vec3 to,double rx,double ry,double rz,double veto) {
        var plot=body.getPlot();
        var bounds=plot.getBoundingBox();
        // Add one candidate cell on each side for overhanging native shapes.
        double margin=1+PAD+1.e-6;
        var path=new AABB(from,to).inflate(rx+margin,ry+margin,rz+margin);
        int x0=Math.max(Mth.floor(path.minX),bounds.minX());
        int x1=Math.min(Mth.floor(path.maxX),bounds.maxX());
        int y0=Math.max(Mth.floor(path.minY),bounds.minY());
        int y1=Math.min(Mth.floor(path.maxY),bounds.maxY());
        int z0=Math.max(Mth.floor(path.minZ),bounds.minZ());
        int z1=Math.min(Mth.floor(path.maxZ),bounds.maxZ());
        if (x1<x0 || y1<y0 || z1<z0) return veto;
        double hit=StormBarrier.CLEAR;
        for (int cx=x0>>4;cx<=x1>>4;cx++) for (int cz=z0>>4;cz<=z1>>4;cz++) {
            if (--columns<0) return veto;
            int loX=Math.max(cx<<4,x0), hiX=Math.min((cx<<4)+15,x1);
            int loZ=Math.max(cz<<4,z0), hiZ=Math.min((cz<<4)+15,z1);
            var column=new AABB(loX,y0,loZ,hiX+1,y1+1,hiZ+1).inflate(rx,ry,rz);
            if (StormBarrier.fraction(column,from,to,margin)>1) continue;
            var cp=new ChunkPos(cx,cz);
            if (!plot.contains(cp) || spaces.getPlot(cp)!=plot) return veto;
            // Container addresses are absolute plot-space chunk coordinates.
            // Never use Level.getChunk or trigger a load in the projectile path.
            var holder=spaces.getChunkHolder(cp);
            var chunk=holder==null?null:holder.getChunk();
            if (chunk==null || !chunk.getPos().equals(cp)
                    || y0<chunk.getMinBuildHeight() || y1>=chunk.getMaxBuildHeight()) return veto;
            for (int sy=y0>>4;sy<=y1>>4;sy++) {
                int loY=Math.max(sy<<4,y0), hiY=Math.min((sy<<4)+15,y1);
                var slice=new AABB(loX,loY,loZ,hiX+1,hiY+1,hiZ+1).inflate(rx,ry,rz);
                if (StormBarrier.fraction(slice,from,to,margin)>1) continue;
                var section=chunk.getSection(chunk.getSectionIndexFromSectionY(sy));
                if (section.hasOnlyAir()) continue;
                cells-=(hiX-loX+1)*(hiZ-loZ+1)*(hiY-loY+1);
                if (cells<0) return veto;
                for (int y=loY;y<=hiY;y++) for (int z=loZ;z<=hiZ;z++) for (int x=loX;x<=hiX;x++) {
                    var state=section.getBlockState(x&15,y&15,z&15);
                    if (state.isAir()) continue;
                    double pad=PAD+(state.hasLargeCollisionShape()?1:0);
                    var box=new AABB(x,y,z,x+1,y+1,z+1);
                    double t=StormBarrier.fraction(box.inflate(rx,ry,rz),from,to,pad);
                    if (t>1 || t>=hit) continue;
                    if (radius>0) {
                        var outer=new BoundingBox3d(box.inflate(pad)).transform(body.logicalPose()).toMojang();
                        t=Math.max(t,StormBarrier.fraction(outer,a,b,radius));
                    }
                    hit=Math.min(hit,t);
                    if (hit==0) return 0;
                }
            }
        }
        return hit;
    }
}
