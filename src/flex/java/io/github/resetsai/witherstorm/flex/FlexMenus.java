package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.mixin.FurnaceData;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.inventory.HopperMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;

/** Binds an ordinary vanilla server menu to its live block entities. No copy of their slots. */
final class FlexMenus {
    private record Part(BlockPos local, BlockState state, BaseContainerBlockEntity box) {
        boolean present(VolumeAccess ctx) {
            var at = ctx.address(local);
            if (box.isRemoved() || box.getLevel() != ctx.grid() || ctx.grid().getBlockEntity(at) != box
                    || !box.canOpen(ctx.player())) return false;
            var live = ctx.grid().getBlockState(at);
            if (box instanceof HopperBlockEntity) return live.is(Blocks.HOPPER);
            // The same furnace switches LIT while its viewers are still using it.
            if (box instanceof FurnaceBlockEntity) return live.is(Blocks.FURNACE)
                    && live.getValue(AbstractFurnaceBlock.FACING) == state.getValue(AbstractFurnaceBlock.FACING);
            var book = ctx.rig().growth.tissue;
            if (book.assimilated(local) && (!book.owns(ctx.rig(),local,state)
                    || state.getValue(ChestBlock.TYPE)!=ChestType.SINGLE)) return false;
            return live.is(Blocks.CHEST) && live.getValue(ChestBlock.TYPE) == state.getValue(ChestBlock.TYPE)
                    && live.getValue(ChestBlock.FACING) == state.getValue(ChestBlock.FACING)
                    && !ChestBlock.isChestBlockedAt(ctx.grid(), at);
        }
    }

    private record Binding(VolumeAccess access, Object activation, Vec3 point, Part selected, Part other) {
        boolean valid(Player user, boolean opening) {
            if (user != access.player() || activation != access.rig().activation() || !access.live()
                    || !access.permits(selected.local, VolumeActionEvent.Operation.KEEP_OPEN)
                    || other != null && !access.permits(other.local, VolumeActionEvent.Operation.KEEP_OPEN)) return false;
            // Recheck identity after both permission hooks, including replacement under the same state.
            if (activation != access.rig().activation() || !access.live() || !selected.present(access)
                    || other != null && (!other.present(access) || !PairedAccess.visible(access, selected.local,
                            other.local, Vec3.atCenterOf(other.local), opening))) return false;
            var view = access.rig().projected();
            var target = view.map.project(point);
            var eye = user.getEyePosition();
            double limit = Math.min(8, user.blockInteractionRange() + (opening ? 0 : 1));
            if (eye.distanceToSqr(target) > limit*limit || !Aim.clear(user, eye, target, false)) return false;
            var first = view.pick(eye, target.lerp(access.center(selected.local), .04));
            return first != null && first.pos().equals(selected.local);
        }
    }

    static boolean open(VolumeAccess ctx, ProjectedGrid.Hit hit, BlockState state) {
        var local = hit.pos();
        var player = ctx.player();
        if (!ctx.permits(local, VolumeActionEvent.Operation.OPEN) || !ctx.live()
                || !(ctx.grid().getBlockEntity(ctx.address(local)) instanceof BaseContainerBlockEntity box)) return false;
        boolean chest = box instanceof ChestBlockEntity && state.is(Blocks.CHEST);
        boolean furnace = box instanceof FurnaceBlockEntity && state.is(Blocks.FURNACE);
        if (!chest && !furnace && !(box instanceof HopperBlockEntity && state.is(Blocks.HOPPER))) return false;

        Part other = null;
        final Container contents;
        if (chest && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            var mate = local.relative(ChestBlock.getConnectedDirection(state));
            if (ctx.rig().growth.tissue.assimilated(local) || ctx.rig().growth.tissue.assimilated(mate)
                    || !ctx.permits(mate, VolumeActionEvent.Operation.USE) || !ctx.permits(mate, VolumeActionEvent.Operation.OPEN)
                    || !ctx.live())
                return false;
            var partner = ctx.grid().getBlockState(ctx.address(mate));
            if (!partner.is(Blocks.CHEST) || partner.getValue(ChestBlock.TYPE) == ChestType.SINGLE
                    || partner.getValue(ChestBlock.FACING) != state.getValue(ChestBlock.FACING)
                    || !mate.relative(ChestBlock.getConnectedDirection(partner)).equals(local)
                    || ctx.rig().projected().cells.getBlockState(mate) != partner
                    || !(ctx.grid().getBlockEntity(ctx.address(mate)) instanceof ChestBlockEntity second)
                    || second == box) return false;
            // Vanilla determines the slot order independently of which half was clicked.
            var combined = ChestBlock.getContainer((ChestBlock) Blocks.CHEST, state, ctx.grid(), ctx.address(local), false);
            if (!(combined instanceof CompoundContainer pair) || !pair.contains(box) || !pair.contains(second)) return false;
            contents = pair;
            other = new Part(mate, partner, second);
        } else contents = box;

        var binding = new Binding(ctx, ctx.rig().activation(), hit.local(), new Part(local, state, box), other);
        if (!binding.valid(player, true)) return false;
        int rows = other == null ? 3 : 6;
        var title = other == null || box.hasCustomName() ? box.getDisplayName()
                : other.box.hasCustomName() ? other.box.getDisplayName() : Component.translatable("container.chestDouble");
        var result = player.openMenu(new SimpleMenuProvider((id, inventory, user) -> {
            if (!binding.valid(user, true)) return null;
            // Keep FurnaceResultSlot bound to the real BE. Vanilla awards recipes and XP in the
            // extracting player's level and clears the pending recipe counts exactly there.
            if (furnace) return new FurnaceMenu(id, inventory, contents, ((FurnaceData) box).witherstorm$furnaceData()) {
                @Override public boolean stillValid(Player p) { return binding.valid(p, false); }
            };
            if (chest) return new ChestMenu(rows == 3 ? MenuType.GENERIC_9x3 : MenuType.GENERIC_9x6,
                    id, inventory, contents, rows) {
                @Override public boolean stillValid(Player p) { return binding.valid(p, false); }
            };
            return new HopperMenu(id, inventory, contents) {
                @Override public boolean stillValid(Player p) { return binding.valid(p, false); }
            };
        }, title));
        LogUtils.getLogger().debug("FLEX_OPEN v={} local={} menu={} slots={}", ctx.rig().version(),
                local.toShortString(), result, contents.getContainerSize());
        return result.isPresent();
    }

    private FlexMenus() {}
}
