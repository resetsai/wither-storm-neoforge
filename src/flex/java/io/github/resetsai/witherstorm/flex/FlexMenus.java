package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.HopperMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;

/** Binds an ordinary vanilla server menu to the actual block entity. No copy of its slots. */
final class FlexMenus {
    private record Binding(VolumeAccess access, BlockPos local, Vec3 point, BaseContainerBlockEntity box,
                           Object activation) {
        boolean valid(Player user) {
            if (user != access.player() || activation != access.rig().activation() || !access.live()
                    || box.isRemoved() || box.getLevel() != access.grid()
                    || !access.permits(local,VolumeActionEvent.Operation.KEEP_OPEN)) return false;
            var at = access.address(local);
            if (access.grid().getBlockEntity(at) != box || !box.canOpen(user)) return false;
            if (box instanceof ChestBlockEntity && (box.getBlockState().getValue(ChestBlock.TYPE) != ChestType.SINGLE
                    || ChestBlock.isChestBlockedAt(access.grid(),at))) return false;
            var view = access.rig().projected();
            var target = view.map.project(point);
            var eye = user.getEyePosition();
            double limit = Math.min(8,user.blockInteractionRange()+1);
            if (eye.distanceToSqr(target) > limit*limit || !Aim.clear(user,eye,target,false)) return false;
            var first = view.pick(eye,target.lerp(access.center(local),.04));
            return first != null && first.pos().equals(local);
        }
    }

    static boolean open(VolumeAccess ctx, ProjectedGrid.Hit hit, BlockState state) {
        var local = hit.pos();
        var player = ctx.player();
        if (!ctx.permits(local,VolumeActionEvent.Operation.OPEN)
                || !(ctx.grid().getBlockEntity(ctx.address(local)) instanceof BaseContainerBlockEntity box)) return false;
        boolean chest = box instanceof ChestBlockEntity && state.is(Blocks.CHEST);
        if (!chest && !(box instanceof HopperBlockEntity && state.is(Blocks.HOPPER))) return false;
        var binding = new Binding(ctx,local,hit.local(),box,ctx.rig().activation());
        if (!binding.valid(player)) return false;
        var result = player.openMenu(new SimpleMenuProvider((id,inventory,user) -> {
            if (!binding.valid(user)) return null;
            if (chest) return new ChestMenu(MenuType.GENERIC_9x3,id,inventory,box,3) {
                @Override public boolean stillValid(Player p) { return binding.valid(p); }
            };
            return new HopperMenu(id,inventory,box) {
                @Override public boolean stillValid(Player p) { return binding.valid(p); }
            };
        },box.getDisplayName()));
        LogUtils.getLogger().debug("FLEX_OPEN v={} local={} menu={}",ctx.rig().version(),local.toShortString(),result);
        return result.isPresent();
    }

    private FlexMenus() {}
}
