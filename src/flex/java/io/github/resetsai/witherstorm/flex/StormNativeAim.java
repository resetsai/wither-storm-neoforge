package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormSpatial;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/** First real cell seen within the loaded, unambiguous chart. A stale silhouette is
 * allowed to veto a click through a hole. It can never make a material selectable. */
final class StormNativeAim {
    static ProjectedGrid.Hit pick(Player p,StormSupport s) {
        double reach=Math.min(6,p.blockInteractionRange());
        Vec3 eye=p.getEyePosition();
        return pick(p,s,eye.add(p.getViewVector(1).scale(reach)),reach);
    }

    static ProjectedGrid.Hit pick(Player p,StormSupport s,Vec3 end,double reach) {
        Vec3 eye=p.getEyePosition();
        if (s==null || s.cells().site==null || !(reach>0 && eye.distanceToSqr(end)<=reach*reach+1.e-5)) return null;
        var level=p.level();
        var box=new AABB(eye,end).inflate(1.1);
        if (!level.hasChunksAt(BlockPos.containing(box.minX,box.minY,box.minZ),
                BlockPos.containing(box.maxX,box.maxY,box.maxZ))) return null;
        var hit=geometry(s,eye,end);
        if (hit==null || !Aim.clear(p,eye,hit.world(),true)) return null;
        return hit;
    }

    private record Cached(StormSupport sample,ContactGrid<StormChart> grid) {}
    private static final ThreadLocal<java.lang.ref.WeakReference<Cached>> last=new ThreadLocal<>();

    private static ContactGrid<StormChart> chart(StormSupport sample) {
        var ref=last.get();
        var old=ref==null?null:ref.get();
        boolean same=old!=null && sample.sameStream(old.sample);
        if (same && sample.frame()==old.sample.frame()) return old.grid;
        var cells=same?old.grid.cells:StormFloor.material(sample);
        if (cells==null || cells.occupied().isEmpty()) return null;
        var map=new StormChart(sample,cells);
        if (!map.positive(cells,map)) return null;
        var grid=new ContactGrid<>(cells,map);
        last.set(new java.lang.ref.WeakReference<>(new Cached(sample,grid)));
        return grid;
    }

    static ProjectedGrid.Hit geometry(StormSupport s,Vec3 eye,Vec3 end) {
        var grid=chart(s);
        if (grid==null) return null;
        var hit=ProjectedGrid.pick(grid,eye,end);
        if (hit==null || hit.fraction()<=1.e-6 || eye.distanceToSqr(hit.world())<1.e-7) return null;
        var d=eye.subtract(Vec3.atLowerCornerOf(s.origin()));
        var stop=eye.lerp(hit.world(),1-1.e-5).subtract(Vec3.atLowerCornerOf(s.origin()));
        if (!StormSpatial.ray(s.frame(),new Vector3d(d.x,d.y,d.z),
                new Vector3d(stop.x,stop.y,stop.z)).clear()) return null;
        if (new SurfaceMotion(grid).intersects(AABB.ofSize(eye,.002,.002,.002))) return null;
        return hit;
    }

    private StormNativeAim() {}
}
