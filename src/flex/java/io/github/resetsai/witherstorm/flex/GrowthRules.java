package io.github.resetsai.witherstorm.flex;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Conservative admission policy for a single operator-requested transfer. */
final class GrowthRules {
    static final Set<Block> MATERIALS = Set.of(Blocks.STONE, Blocks.COBBLESTONE, Blocks.ANDESITE,
            Blocks.GRANITE, Blocks.DIRT);

    static int first(FlexRig rig) { return rig.arm() ? 44 : 12; }
    static int last(FlexRig rig) { return rig.arm() ? 47 : 14; }

    static boolean slot(FlexRig rig, BlockPos p) {
        return tail(rig,p) || CoatSite.at(rig,p) != null;
    }

    private static boolean tail(FlexRig rig, BlockPos p) {
        return p.getY() == 0 && p.getZ() >= 2 && p.getZ() <= 3
                && p.getX() >= first(rig) && p.getX() <= last(rig);
    }

    static void require(boolean valid, String reason) {
        if (!valid) throw new IllegalStateException(reason);
    }

    static void active(VolumeAccess ctx) {
        require(ctx.live() && ctx.player().hasPermissions(2) && ctx.world().getServer().isSameThread(),
                "需要已激活的结构和有建造权限的管理员");
        require(!ctx.world().noSave && !ctx.grid().noSave, "世界停止保存期间暂停吸附");
    }

    static void sourceAccess(VolumeAccess ctx, BlockPos source) {
        active(ctx);
        var world = ctx.world();
        var player = ctx.player();
        require(world.isInWorldBounds(source) && world.isPositionEntityTicking(source)
                && world.mayInteract(player,source) && !SubLevelContainer.getContainer(world).inBounds(source)
                && !player.blockActionRestricted(world,source,player.gameMode.getGameModeForPlayer())
                && player.canInteractWithBlock(source,0), "来源未加载、超出范围或无权操作");
    }

    static void source(VolumeAccess ctx, BlockPos pos, Block material) {
        source(ctx,pos,material,false);
    }

    static void source(VolumeAccess ctx, BlockPos pos, Block material, boolean enrolled) {
        sourceAccess(ctx,pos);
        var world = ctx.world();
        var state = world.getBlockState(pos);
        require(MATERIALS.contains(material) && state == material.defaultBlockState()
                && state.getFluidState().isEmpty() && world.getBlockEntity(pos) == null, "只接受石头、圆石、安山岩、花岗岩或泥土");
        sourceNeighbors(ctx,pos);
        var player = ctx.player();
        Vec3 eye = player.getEyePosition();
        // Only a previously aimed and explicitly enrolled column may track a point off the crosshair.
        Vec3 end = enrolled ? Vec3.atCenterOf(pos)
                : eye.add(player.getViewVector(1).scale(Math.min(32, player.blockInteractionRange())));
        var path = new AABB(eye,end);
        require((!enrolled || eye.distanceToSqr(end) <= 32*32)
                && world.hasChunksAt(BlockPos.containing(path.minX,path.minY,path.minZ),
                        BlockPos.containing(path.maxX,path.maxY,path.maxZ)), "材料视线未加载或越界");
        var hit = world.clip(new ClipContext(eye,end,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,player));
        require(hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(pos)
                && ctx.rig().projected().pick(eye,hit.getLocation()) == null
                && Aim.clear(player,eye,hit.getLocation().lerp(eye,1e-4),true), "请直接瞄准来源方块");
    }

    static void sourceNeighbors(VolumeAccess ctx, BlockPos pos) {
        var world = ctx.world();
        for (var side : Direction.values()) {
            var adjacent = pos.relative(side);
            require(world.hasChunkAt(adjacent) && world.getBlockEntity(adjacent) == null
                    && (world.isEmptyBlock(adjacent) || MATERIALS.contains(world.getBlockState(adjacent).getBlock())),
                    "来源附近有设备、附着物、流体或未加载区域");
        }
    }

    static boolean candidate(VolumeAccess ctx, BlockPos local, Set<BlockPos> reserved, Set<BlockPos> grown) {
        if (!ctx.rig().contains(local) || reserved.contains(local) || grown.contains(local)) return false;
        var site = CoatSite.at(ctx.rig(),local);
        if (site != null) return site.conflict(ctx,reserved,grown) == null;

        // Only append to a designated end row, never to a player bridge or an interior gap.
        if (!tail(ctx.rig(),local) || reserved.contains(local.west())) return false;
        var grid = ctx.grid();
        for (int x = first(ctx.rig()); x <= last(ctx.rig()); x++) {
            var p = new BlockPos(x,0,local.getZ());
            var at = ctx.address(p);
            if (!grid.isPositionEntityTicking(at) || grid.getBlockEntity(at) != null) return false;
            if (x < local.getX()) {
                if (!grown.contains(p) || reserved.contains(p)
                        || !MATERIALS.contains(grid.getBlockState(at).getBlock())) return false;
            } else if (!grid.isEmptyBlock(at)) return false;
        }
        for (var direction : new Direction[]{Direction.UP,Direction.DOWN,Direction.SOUTH,Direction.NORTH}) {
            var p = local.relative(direction);
            if (!grid.isEmptyBlock(ctx.address(p)) && (!grown.contains(p) || reserved.contains(p))) return false;
        }
        return attached(ctx,current(ctx),local.west()) && clear(ctx,local);
    }

    static boolean clear(VolumeAccess ctx, BlockPos local) {
        if (!ctx.grid().getEntities((Entity)null,new AABB(ctx.address(local))).isEmpty()) return false;
        var world = ctx.world();
        AABB volume = ctx.rig().projected().bounds(local).deflate(1e-6);
        if (volume.getCenter().distanceToSqr(ctx.player().getEyePosition()) > 32*32) return false;
        for (var p : BlockPos.betweenClosed(BlockPos.containing(volume.minX,volume.minY,volume.minZ),
                BlockPos.containing(volume.maxX,volume.maxY,volume.maxZ))) {
            if (!world.isInWorldBounds(p) || !world.isPositionEntityTicking(p)
                    || !world.mayInteract(ctx.player(),p) || !world.isEmptyBlock(p)) return false;
        }
        return world.noCollision(volume) && unoccupied(ctx,volume);
    }

    static boolean unoccupied(VolumeAccess ctx, AABB volume) {
        return unoccupied(ctx,volume,null);
    }

    static boolean unoccupied(VolumeAccess ctx, AABB volume, Entity preview) {
        var world = ctx.world();
        if (!world.getEntities(preview,volume,e -> !e.isSpectator()).isEmpty()
                || ctx.player().getBoundingBox().intersects(volume)) return false;
        for (var other : SubLevelContainer.getContainer(world).getAllSubLevels()) {
            var box = other.boundingBox();
            if (volume.intersects(box.minX(),box.minY(),box.minZ(),box.maxX(),box.maxY(),box.maxZ())) return false;
        }
        return true;
    }

    static CellGrid current(VolumeAccess ctx) {
        // Re-read live material so a same-tick edit cannot leave a stale load path.
        var rig = ctx.rig();
        var low = ctx.address(Workshop.MIN);
        var high = ctx.address(Workshop.max(rig.arm()));
        for (int x = low.getX() >> 4; x <= high.getX() >> 4; x++)
            for (int z = low.getZ() >> 4; z <= high.getZ() >> 4; z++)
                if (!ctx.grid().hasChunk(x,z)) return null;
        return CellGrid.capture(ctx.grid(),rig.origin(),rig.projected().cells,rig.arm());
    }

    static boolean attached(VolumeAccess ctx, CellGrid snapshot, BlockPos start) {
        if (snapshot == null) return false;
        var rig = ctx.rig();
        var links = snapshot == rig.projected().cells ? rig.connectivity() : Connectivity.analyze(snapshot,rig.arm());
        return links.controlled(start);
    }

    private GrowthRules() {}
}
