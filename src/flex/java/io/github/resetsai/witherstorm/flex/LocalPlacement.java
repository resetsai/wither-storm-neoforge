package io.github.resetsai.witherstorm.flex;

import java.util.Arrays;
import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Transform the view into the local block frame. The face and click were already inverse-mapped. */
final class LocalPlacement extends BlockPlaceContext {
    private final Vec3 look;
    private final Direction horizontal;

    LocalPlacement(ServerPlayer player, ServerLevel grid, InteractionHand hand, BlockHitResult hit,
                   Lattice map, BlockPos local) {
        this(player, grid, hand, hit,
                map.project(Vec3.atCenterOf(local).add(.5,0,0)).subtract(map.project(Vec3.atCenterOf(local).add(-.5,0,0))),
                map.project(Vec3.atCenterOf(local).add(0,.5,0)).subtract(map.project(Vec3.atCenterOf(local).add(0,-.5,0))),
                map.project(Vec3.atCenterOf(local).add(0,0,.5)).subtract(map.project(Vec3.atCenterOf(local).add(0,0,-.5))));
    }

    LocalPlacement(ServerPlayer player, ServerLevel grid, InteractionHand hand, BlockHitResult hit,
                   Vec3 x, Vec3 y, Vec3 z) {
        super(grid,player,hand,player.getItemInHand(hand),hit);
        var dir = player.getViewVector(1);
        look = new Vec3(dir.dot(y.cross(z)),dir.dot(z.cross(x)),dir.dot(x.cross(y))).normalize();
        horizontal = look.horizontalDistanceSqr() < 1e-10 ? player.getDirection() : Direction.getNearest(look.x,0,look.z);
    }

    @Override public Direction getHorizontalDirection() { return horizontal; }
    @Override public float getRotation() { return (float)Math.toDegrees(Math.atan2(-look.x,look.z)); }
    @Override public Direction getNearestLookingDirection() { return Direction.getNearest(look); }
    @Override public Direction getNearestLookingVerticalDirection() { return look.y < 0 ? Direction.DOWN : Direction.UP; }
    @Override public Direction[] getNearestLookingDirections() {
        var order = Direction.values();
        Arrays.sort(order, Comparator.comparingDouble(d -> !replacingClickedOnBlock() && d == getClickedFace().getOpposite()
                ? -2 : -look.dot(Vec3.atLowerCornerOf(d.getNormal()))));
        return order;
    }
}
