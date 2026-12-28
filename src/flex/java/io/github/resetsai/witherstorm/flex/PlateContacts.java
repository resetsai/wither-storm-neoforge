package io.github.resetsai.witherstorm.flex;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PressurePlateBlock;
import net.minecraft.world.phys.Vec3;

/** Only stone plates found under a real player on a live projection can be queried by the hook. */
public final class PlateContacts {
    private record Address(ServerLevel grid, BlockPos pos) {}
    private static final ThreadLocal<Map<Address,FlexRig>> OWNERS = ThreadLocal.withInitial(HashMap::new);

    private final Set<Address> pending = new HashSet<>();
    private CellGrid checked;
    private boolean installed;

    // Read the latest published server pose before snapshotting this tick's resulting redstone.
    void tick(FlexRig rig,ServerLevel world,ServerLevel grid) {
        if (grid==world || world!=world.getServer().overworld()) return;
        var view = rig.projected();
        if (view==null) {
            // Recover an interrupted save even if the vanilla scheduled tick was lost.
            for (var at : BlockPos.betweenClosed(rig.origin().offset(Workshop.MIN),
                    rig.origin().offset(Workshop.max(rig.arm())))) recheck(grid,at);
            return;
        }
        pending.removeIf(key -> {
            var state = grid.getBlockState(key.pos);
            if (state.is(Blocks.STONE_PRESSURE_PLATE) && state.getValue(PressurePlateBlock.POWERED)) return false;
            OWNERS.get().remove(key,rig);
            return true;
        });
        if (checked!=view.cells) {
            checked = view.cells;
            installed = checked.occupied().stream().anyMatch(cell -> cell.state().is(Blocks.STONE_PRESSURE_PLATE));
        }
        if (!installed || !rig.active()) return;
        for (var player : world.players()) {
            var at = contact(rig,grid,player);
            if (at==null) continue;
            var key = new Address(grid,at);
            var prior = OWNERS.get().putIfAbsent(key,rig);
            if (prior!=null && prior!=rig) continue;
            pending.add(key);
            var state = grid.getBlockState(at);
            if (!state.getValue(PressurePlateBlock.POWERED)) state.entityInside(grid,at,player);
        }
    }

    private static BlockPos contact(FlexRig rig,ServerLevel grid,ServerPlayer player) {
        var world = grid.getServer().overworld();
        var view = rig.projected();
        var box = player.getBoundingBox();
        if (player.serverLevel()!=world || player.isRemoved() || !player.isAlive() || player.hasDisconnected()
                || player.noPhysics || player.isSpectator() || player.isIgnoringBlockTriggers()
                || player.isPassenger() || player.getAbilities().flying || !player.onGround()
                || !view.bounds.intersects(box.inflate(.01)) || !world.isPositionEntityTicking(player.blockPosition()))
            return null;
        var surface = new SurfaceMotion(view);
        // The highest point of a wide footprint can be one cell over. Test the same
        // narrow column under the feet that anchors horizontal carry, then the real trigger.
        var foot = surface.supportAtCentre(box,.01,.01);
        if (foot==null) return null;
        var floor = foot.cell();
        var plate = floor.above();
        var base = view.cells.getBlockState(floor);
        if (!view.cells.getBlockState(plate).is(Blocks.STONE_PRESSURE_PLATE)
                || !base.isCollisionShapeFullBlock(view.cells,floor)) return null;
        // A broad box or a neighbouring cell's corner is insufficient. Require the foot
        // centre inside the actual material-space trigger, above that exact support.
        Vec3 point = view.map.inverseInCell(player.position().add(0,.01,0),plate);
        if (point==null || point.y-plate.getY()>=.25
                || Math.abs(point.x-plate.getX()-.5)>=7./16 || Math.abs(point.z-plate.getZ()-.5)>=7./16
                || surface.intersects(box.deflate(.011)) || !world.noCollision(player,box.deflate(.011))) return null;
        var at = rig.origin().offset(plate);
        return grid.isPositionEntityTicking(at) && grid.getBlockState(at).is(Blocks.STONE_PRESSURE_PLATE)
                && grid.getBlockState(at.below())==base ? at : null;
    }

    /** Vanilla rechecks the strength on entry and every 20 ticks. Never trust a cached player. */
    public static boolean pressed(ServerLevel grid,BlockPos at) {
        if (grid==grid.getServer().overworld() || !grid.getServer().isSameThread()) return false;
        var rig = OWNERS.get().get(new Address(grid,at));
        if (rig==null || !rig.active()) return false;
        for (var p : grid.getServer().overworld().players()) if (at.equals(contact(rig,grid,p))) return true;
        return false;
    }

    void release(FlexRig rig) {
        checked = null;
        for (var key : pending) OWNERS.get().remove(key,rig);
        for (var key : pending) if (key.grid.isLoaded(key.pos)) recheck(key.grid,key.pos);
        pending.clear();
    }

    private static void recheck(ServerLevel grid,BlockPos at) {
        var state = grid.getBlockState(at);
        if (state.is(Blocks.STONE_PRESSURE_PLATE) && state.getValue(PressurePlateBlock.POWERED))
            state.tick(grid,at.immutable(),grid.getRandom());
    }
}
