package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import io.github.resetsai.witherstorm.flex.motion.StormBite;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * Small stationary contact patch surrounding an explicit post. Its only
 * authority is to shorten the stroke or cancel it. No neighbour is a debit
 * candidate. No tickets, resampling a changed obstacle or fallback to air.
 */
final class StormClampField {
    private static final int SIDE=12, DOWN=12, W=2*SIDE+1, LAYER=W*W, TILE=6;
    private final BlockPos lo,hi;
    private final int height;
    private final AABB bounds;
    private final BlockState[] cells;
    private int count;
    private final UUID id;
    private final ArrayList<StormBite.Obstacle> parts=new ArrayList<>();

    StormClampField(ServerLevel level,UUID id,BlockPos origin,BlockPos base,int height) {
        require(height>=1 && height<=32,"试柱高度越界");
        this.id=id;
        this.height=height;
        lo=base.offset(-SIDE,-DOWN,-SIDE);
        hi=base.offset(SIDE,height,SIDE);
        bounds=new AABB(lo.getX(),lo.getY(),lo.getZ(),hi.getX()+1,hi.getY()+1,hi.getZ()+1);
        cells=new BlockState[LAYER*(height+DOWN+1)];
        require(scan(level,true),"试柱周围 12 格未完整加载、有活动结构或配对玩家，或超过检查预算");
        shapes(origin);
    }

    StormBite.Restraint resolve(StormBite bite,StormBite.Stop selected) {
        return bite.constrain(selected,parts);
    }

    boolean unchanged(ServerLevel level) { return scan(level,false); }

    private boolean scan(ServerLevel level,boolean initial) {
        if (!level.isInWorldBounds(lo) || !level.isInWorldBounds(hi)
                || !level.getWorldBorder().isWithinBounds(lo) || !level.getWorldBorder().isWithinBounds(hi)
                || TendrilTrace.occupied(level,bounds) || StormSupport.attachmentsIn(level,bounds)) return false;
        var paired=StormStage.bonded(level,id);
        if (paired!=null && paired.getRootVehicle().getSelfAndPassengers().anyMatch(e->
                e.level()==level && bounds.intersects(e.getBoundingBox().expandTowards(0,-.0625,0)))) return false;
        int found=0;
        for (int cx=lo.getX()>>4;cx<=hi.getX()>>4;cx++) for (int cz=lo.getZ()>>4;cz<=hi.getZ()>>4;cz++) {
            var chunk=level.getChunkSource().getChunkNow(cx,cz);
            if (chunk==null) return false;
            int x0=Math.max(lo.getX(),cx*16),x1=Math.min(hi.getX(),cx*16+15);
            int z0=Math.max(lo.getZ(),cz*16),z1=Math.min(hi.getZ(),cz*16+15);
            for (int sy=lo.getY()>>4;sy<=hi.getY()>>4;sy++) {
                var section=chunk.getSection(level.getSectionIndexFromSectionY(sy));
                if (section.hasOnlyAir()) continue;
                for (int y=Math.max(lo.getY(),sy*16);y<=Math.min(hi.getY(),sy*16+15);y++)
                    for (int z=z0;z<=z1;z++) for (int x=x0;x<=x1;x++) {
                        var state=section.getBlockState(x&15,y&15,z&15);
                        if (state.isAir()) continue;
                        if (++found>2048) return false;
                        int at=(y-lo.getY())*LAYER+(z-lo.getZ())*W+x-lo.getX();
                        if (initial) cells[at]=state;
                        else if (cells[at]!=state) return false;
                    }
            }
        }
        if (initial) count=found;
        return found==count;
    }

    private void add(int x,int y,int z,double a,double b,double c,double d,double e,double f) {
        require(parts.size()<96,"邻近试件碰撞形状超出本口预算");
        parts.add(new StormBite.Obstacle(x+a,y+b,z+c,x+d,y+e,z+f));
    }

    private void shapes(BlockPos origin) {
        var solid=new BitSet(cells.length);
        var offset=lo.subtract(origin);
        for (int i=0;i<cells.length;i++) {
            var state=cells[i];
            if (state==null) continue;
            int x=i%W,y=i/LAYER,z=i/W%W;
            if (x==SIDE && z==SIDE && y>=DOWN && y<DOWN+height) continue;
            require(!state.getBlock().hasDynamicShape() && !state.hasBlockEntity() && state.getFluidState().isEmpty(),
                    "邻近试件含设备、流体或动态形状，无法安全合口");
            var pos=lo.offset(x,y,z);
            if (state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE,pos)) {
                solid.set(i);
                continue;
            }
            var shape=state.getCollisionShape(EmptyBlockGetter.INSTANCE,pos);
            require(!shape.isEmpty(),"邻近试件含没有固定碰撞体的材料");
            shape.forAllBoxes((a,b,c,d,e,f)->{
                require(a>=-1 && b>=-1 && c>=-1 && d<=2 && e<=2 && f<=2,"邻近碰撞体超过单格外沿");
                add(offset.getX()+x,offset.getY()+y,offset.getZ()+z,a,b,c,d,e,f);
            });
        }
        // Coalesce adjacent full cells only. Never bridge air between two
        // supports or fill the concave side of a stair with its outer AABB.
        for (int i=solid.nextSetBit(0);i>=0;i=solid.nextSetBit(i+1)) {
            int x=i%W,y=i/LAYER,z=i/W%W;
            // Limit lateral extent: one long box beside a tilted jaw can
            // include thousands of unrelated root cells in its arc bounds.
            int w=Math.min(TILE,Math.min(W-x,solid.nextClearBit(i)-i));
            int depth=1;
            while (depth<TILE && z+depth<W && solid.nextClearBit(i+depth*W)>=i+depth*W+w) depth++;
            int h=0;
            layers: while (i+h*LAYER<cells.length) {
                for (int j=0;j<depth;j++) {
                    int p=i+h*LAYER+j*W;
                    if (solid.nextClearBit(p)<p+w) break layers;
                }
                for (int j=0;j<depth;j++) {
                    int p=i+h*LAYER+j*W;
                    solid.clear(p,p+w);
                }
                h++;
            }
            add(offset.getX()+x,offset.getY()+y,offset.getZ()+z,0,0,0,w,h,depth);
        }
    }
}
