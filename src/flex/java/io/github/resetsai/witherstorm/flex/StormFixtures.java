package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.volume.StormEditsWindow;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.BarrierBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.EndGatewayBlock;
import net.minecraft.world.level.block.EndPortalBlock;
import net.minecraft.world.level.block.EndPortalFrameBlock;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.GameMasterBlock;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.SpawnerBlock;
import net.minecraft.world.level.block.TrappedChestBlock;
import net.minecraft.world.level.block.TrialSpawnerBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.piston.MovingPistonBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.material.FluidState;

/** Native additions in verified authored air. Their actual shape is never replaced with a cube. */
final class StormFixtures implements BlockGetter {
    static final int LIMIT=512;
    private static final int LOCAL=15, MASK=(1<<LOCAL)-1;
    private static final Direction[] DIRECTIONS=Direction.values();

    record Part(BlockState state,int owner) {}
    final StormEditsWindow base;
    final Bounds grid;
    final BlockPos site;
    final Map<BlockPos,Part> parts;
    private final BlockState[] palette;

    private StormFixtures(StormEditsWindow base,Map<BlockPos,Part> parts) {
        this.base=base;
        grid=inside(base);
        site=grid.equals(StormSupport.GRID)?null:
                new BlockPos(grid.x0()+StormSupport.R,grid.y0()+StormSupport.R,grid.z0()+StormSupport.R);
        this.parts=Map.copyOf(parts);
        palette=Palette.STATES;
    }

    private static final class Palette {
        // This is reached only for an accepted frame after the asset has loaded.
        static final BlockState[] STATES=StormGenerator.states(StormAssets.load().join().design().volume());
    }

    /** Explicit blacklist for blocks that break cross-dimension, lattice, or operator-safety invariants. */
    static boolean blacklisted(Block block) {
        return block instanceof GameMasterBlock
                || block instanceof BarrierBlock || block instanceof LightBlock
                || block instanceof EndPortalBlock || block instanceof EndPortalFrameBlock
                || block instanceof NetherPortalBlock || block instanceof EndGatewayBlock
                || block instanceof SpawnerBlock || block instanceof TrialSpawnerBlock
                || block instanceof BedBlock || block instanceof RespawnAnchorBlock
                || block instanceof FallingBlock
                || block instanceof TrappedChestBlock
                || block instanceof MovingPistonBlock || block instanceof PistonHeadBlock;
    }

    static boolean allowedBlock(Block block) {
        var state=block.defaultBlockState();
        if (state.hasProperty(BlockStateProperties.WATERLOGGED))
            state=state.setValue(BlockStateProperties.WATERLOGGED,false);
        return !blacklisted(block) && supported(state);
    }

    static boolean supported(BlockState state) {
        return !state.isAir() && !blacklisted(state.getBlock())
                && state.getFluidState().isEmpty()
                && (state.getRenderShape()==RenderShape.MODEL || state.getBlock() instanceof EntityBlock)
                && Block.stateById(Block.getId(state))==state;
    }

    static long encode(BlockPos p,BlockState state) {
        return encode(p,state,StormSupport.GRID);
    }

    private static Bounds inside(StormEditsWindow base) {
        var b=base.bounds();
        return new Bounds(b.x0()+1,b.y0()+1,b.z0()+1,b.x1()-1,b.y1()-1,b.z1()-1);
    }

    static long encode(BlockPos p,BlockState state,Bounds b) {
        if (!b.contains(p.getX(),p.getY(),p.getZ())) throw new IllegalArgumentException("Invalid attachment");
        return ((long)Block.getId(state)<<LOCAL) | (p.getX()-b.x0()) | (p.getY()-b.y0())<<5 | (p.getZ()-b.z0())<<10;
    }

    /** A face-connected component needs one unambiguous original owner on both endpoints. */
    static StormFixtures read(StormEditsWindow base,long[] encoded) {
        return read(base,encoded,null);
    }

    /** Only explicitly addressed local frames can carry the shape of an already
     * verified storage block. The fixed legacy window still rejects all BEs. */
    static StormFixtures read(StormEditsWindow base,long[] encoded,BlockPos site) {
        if (site!=null && !inside(base).equals(StormSupport.area(site))) return null;
        if (encoded.length==0) return new StormFixtures(base,Map.of());
        if (encoded.length>LIMIT) return null;
        var b=inside(base);
        var additions=new HashMap<BlockPos,BlockState>();
        for (long entry:encoded) {
            int value=(int)entry&MASK;
            if (entry>>>LOCAL>Integer.MAX_VALUE) return null;
            var state=Block.stateById((int)(entry>>>LOCAL));
            int x=b.x0()+(value&31),y=b.y0()+(value>>5&31),z=b.z0()+(value>>10);
            if (!b.contains(x,y,z) || base.volume().stateAt(x,y,z)!=0 || !supported(state)
                    || site==null && state.hasBlockEntity()
                    || Block.getId(state)!=(int)(entry>>>LOCAL)
                    || additions.put(new BlockPos(x,y,z),state)!=null) return null;
        }
        var result=new HashMap<BlockPos,Part>();
        var seen=new HashSet<BlockPos>();
        var component=new ArrayList<BlockPos>();
        var h=base.bounds();
        for (var start:additions.keySet()) {
            if (!seen.add(start)) continue;
            component.clear();
            component.add(start);
            int owner=-1, seenMask=0;
            for (int i=0;i<component.size();i++) for (var d:DIRECTIONS) {
                var p=component.get(i).relative(d);
                if (additions.containsKey(p)) {
                    if (seen.add(p)) component.add(p);
                    continue;
                }
                int x=p.getX(), y=p.getY(), z=p.getZ();
                if (!h.contains(x,y,z)) return null;
                int next=base.groupAt(x,y,z);
                if (next>=0) {
                    if (!StormRig.joinedMask(seenMask,next)) return null;
                    seenMask|=1<<next;
                    owner=owner<0?next:StormRig.common(owner,next);
                }
            }
            if (owner<0) return null;
            for (var p:component) result.put(p,new Part(additions.get(p),owner));
        }
        for (var entry:result.entrySet()) {
            var st=entry.getValue().state;
            if (!st.is(Blocks.CHEST)) continue;
            var type=st.getValue(ChestBlock.TYPE);
            if (type==ChestType.SINGLE) continue;
            var matePos=entry.getKey().relative(ChestBlock.getConnectedDirection(st));
            var mate=result.get(matePos);
            if (mate==null || !mate.state.is(Blocks.CHEST)
                    || mate.state.getValue(ChestBlock.TYPE)!=type.getOpposite()
                    || mate.state.getValue(ChestBlock.FACING)!=st.getValue(ChestBlock.FACING)
                    || mate.owner!=entry.getValue().owner) return null;
        }
        return new StormFixtures(base,result);
    }

    int state(BlockPos p) {
        var extra=parts.get(p);
        // Keep the 0..255 SVOL palette disjoint from native registry IDs.
        return extra!=null?256+Block.getId(extra.state):base.stateAt(p.getX(),p.getY(),p.getZ());
    }

    int group(BlockPos p) {
        var extra=parts.get(p);
        return extra!=null?extra.owner:base.groupAt(p.getX(),p.getY(),p.getZ());
    }

    StormRig.Skin corner(StormRig rig,int owner,int x,int y,int z) {
        int common=owner;
        var p=new BlockPos.MutableBlockPos();
        for (int i=0;i<8 && common!=0;i++)
            common=StormRig.common(common,group(p.set(x-(i&1),y-(i>>1&1),z-(i>>2))));
        return rig.surface(owner,common,x,y,z);
    }

    @Override public BlockState getBlockState(BlockPos p) {
        var extra=parts.get(p);
        if (extra!=null) return extra.state;
        int x=p.getX(),y=p.getY(),z=p.getZ();
        // This read-only getter is for model neighbors. Authoritative requests use StormSupport.realState.
        return base.bounds().contains(x,y,z)?palette[base.stateAt(x,y,z)]:Blocks.AIR.defaultBlockState();
    }
    @Override public FluidState getFluidState(BlockPos p) { return getBlockState(p).getFluidState(); }
    @Override public BlockEntity getBlockEntity(BlockPos p) { return null; }
    @Override public int getHeight() { return base.bounds().y1()-base.bounds().y0(); }
    @Override public int getMinBuildHeight() { return base.bounds().y0(); }
}
