package io.github.resetsai.witherstorm;

import static dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis.*;

import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** A single test assembly per dimension. Sable owns the blocks in both plots. */
public final class BlockRig extends SavedData {
    private static final String KEY = "witherstorm_blockrig";
    private static final Factory<BlockRig> FACTORY = new Factory<>(BlockRig::new, BlockRig::read);
    private UUID baseId, armId;
    private BlockPos anchor;
    private int bend, pitch, shift;
    private double yawNow, pitchNow, shiftNow;
    private GenericConstraintHandle rail, joint;
    private ServerSubLevel base, arm;

    public static BlockRig get(ServerLevel level, boolean create) {
        var storage = level.getDataStorage();
        return create ? storage.computeIfAbsent(FACTORY, KEY) : storage.get(FACTORY, KEY);
    }

    private static BlockRig read(CompoundTag tag, HolderLookup.Provider registries) {
        var rig = new BlockRig();
        if (!tag.hasUUID("Base") || !tag.hasUUID("Arm")) return rig;
        rig.baseId = tag.getUUID("Base");
        rig.armId = tag.getUUID("Arm");
        rig.anchor = BlockPos.of(tag.getLong("Anchor"));
        rig.yawNow = rig.bend = Mth.clamp(tag.getInt("Bend"), -18, 18);
        rig.pitchNow = rig.pitch = Mth.clamp(tag.getInt("Pitch"), -12, 12);
        rig.shiftNow = rig.shift = Mth.clamp(tag.getInt("Shift"), 0, 4);
        return rig;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (armId == null) return tag;
        tag.putUUID("Base", baseId);
        tag.putUUID("Arm", armId);
        tag.putLong("Anchor", anchor.asLong());
        tag.putInt("Bend", bend);
        tag.putInt("Pitch", pitch);
        tag.putInt("Shift", shift);
        return tag;
    }

    private static ServerSubLevel assemble(ServerLevel level, BlockPos root, boolean tower) {
        var list = new ArrayList<BlockPos>();
        for (int x = 0; x < (tower ? 7 : 8); x++) {
            for (int z = -2; z <= 2; z++) {
                list.add(root.offset(x, 0, z));
                if (tower) list.add(root.offset(x, -1, z));
            }
        }
        if (tower) for (int y = 1; y <= 7; y++) for (int z = -2; z <= 2; z++)
            list.add(root.offset(0, y, z));
        for (var p : list) {
            var block = p.getY() < root.getY() ? Blocks.POLISHED_DEEPSLATE
                : tower ? Blocks.DEEPSLATE_TILES : Blocks.POLISHED_BLACKSTONE_BRICKS;
            level.setBlockAndUpdate(p, block.defaultBlockState());
        }
        return SubLevelAssemblyHelper.assembleBlocks(level, root, list, BoundingBox3i.from(list));
    }

    public void build(ServerLevel level, BlockPos root) {
        if (baseId != null) throw new IllegalStateException("每个测试维度仅允许一座试验台");
        var lo = root.offset(-1, -4, -6);
        var hi = root.offset(16, 9, 10);
        var container = SubLevelContainer.getContainer(level);
        for (var p : BlockPos.betweenClosed(lo, hi)) {
            if (!level.isInWorldBounds(p) || !level.isLoaded(p) || !level.getWorldBorder().isWithinBounds(p)
                || container.inBounds(p) || !level.isEmptyBlock(p)) {
                throw new IllegalStateException("需要已加载的空旷区域，受阻于 " + p.toShortString());
            }
        }
        var volume = AABB.encapsulatingFullBlocks(lo, hi);
        if (!level.getEntities(null, volume).isEmpty()) throw new IllegalStateException("请先移开活动区域内的实体");
        for (var other : container.getAllSubLevels()) {
            var bounds = other.boundingBox();
            if (volume.intersects(bounds.minX(), bounds.minY(), bounds.minZ(), bounds.maxX(), bounds.maxY(), bounds.maxZ()))
                throw new IllegalStateException("附近已有移动结构");
        }
        anchor = root.immutable();
        base = assemble(level, root, true);
        arm = assemble(level, root.east(7), false);
        baseId = base.getUniqueId();
        armId = arm.getUniqueId();
        setDirty();
        var p = base.getPlot().getCenterBlock();
        for (int z = -1; z <= 1; z++) for (int y = 1; y <= 7; y++)
            level.setBlockAndUpdate(p.offset(1, y, z),
            Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.EAST));
        level.setBlockAndUpdate(p.offset(4, 1, 2), Blocks.CHEST.defaultBlockState());
        level.setBlockAndUpdate(p.offset(5, 1, -2), Blocks.REDSTONE_LAMP.defaultBlockState());
        level.setBlockAndUpdate(p.offset(4, 1, -2), Blocks.REPEATER.defaultBlockState()
            .setValue(RepeaterBlock.FACING, Direction.WEST).setValue(RepeaterBlock.DELAY, 4));
        level.setBlockAndUpdate(p.offset(3, 1, -2), Blocks.REDSTONE_BLOCK.defaultBlockState());
        step(level);
    }

    private static Vector3d pivot(BlockPos p) {
        return new Vector3d(p.getX(), p.getY() + 1, p.getZ() + 0.5);
    }

    public void step(ServerLevel level) {
        if (armId == null) return;
        var container = SubLevelContainer.getContainer(level);
        if (container == null) return;
        var loadedBase = container.getSubLevel(baseId);
        var loadedArm = container.getSubLevel(armId);
        if (loadedBase != base || loadedArm != arm) {
            if (joint != null && joint.isValid()) joint.remove();
            joint = null;
            if (loadedBase != base) {
                if (rail != null && rail.isValid()) rail.remove();
                rail = null;
            }
            base = (ServerSubLevel) loadedBase;
            arm = (ServerSubLevel) loadedArm;
        }
        if (base == null || base.isRemoved()) return;
        var pipeline = container.physicsSystem().getPipeline();
        var p = base.getPlot().getCenterBlock();
        if (rail == null || !rail.isValid()) {
            rail = pipeline.addConstraint(null, base, new GenericConstraintConfiguration(
                pivot(anchor), pivot(p), new Quaterniond(), new Quaterniond(),
                EnumSet.of(LINEAR_X, LINEAR_Y, ANGULAR_X, ANGULAR_Y, ANGULAR_Z)));
            rail.setLimit(LINEAR_Z, 0, 4);
        }
        if (shiftNow != shift) pipeline.wakeUp(base);
        shiftNow += Mth.clamp(shift - shiftNow, -0.035, 0.035);
        rail.setMotor(LINEAR_Z, shiftNow, 4000, 250, false, 0);
        if (arm == null || arm.isRemoved()) return;
        // Only send identities. All plate positions come from the normal Sable render poses.
        if (level.getGameTime() % 40 == 0) {
            var view = new RigView(baseId, armId);
            for (var player : level.players()) {
                if (player.distanceToSqr(Vec3.atCenterOf(anchor)) < 128 * 128)
                    net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, view);
            }
        }
        if (joint == null || !joint.isValid()) {
            joint = pipeline.addConstraint(base, arm, new GenericConstraintConfiguration(
                pivot(p.east(7)), pivot(arm.getPlot().getCenterBlock()), new Quaterniond(), new Quaterniond(),
                EnumSet.of(LINEAR_X, LINEAR_Y, LINEAR_Z, ANGULAR_X)));
            joint.setContactsEnabled(false);
            joint.setLimit(ANGULAR_Y, -0.34, 0.34);
            joint.setLimit(ANGULAR_Z, -0.24, 0.24);
        }
        if (bend != yawNow || pitch != pitchNow) pipeline.wakeUp(arm);
        yawNow += Mth.clamp(bend - yawNow, -0.35, 0.35);
        pitchNow += Mth.clamp(pitch - pitchNow, -0.25, 0.25);
        joint.setMotor(ANGULAR_Y, Math.toRadians(yawNow), 15000, 3000, false, 0);
        joint.setMotor(ANGULAR_Z, Math.toRadians(pitchNow), 15000, 3000, false, 0);
    }

    public void target(String action, int n) {
        if (armId == null) throw new IllegalStateException("请先创建试验台");
        switch (action) {
            case "bend" -> bend = Mth.clamp(n, -18, 18);
            case "pitch" -> pitch = Mth.clamp(n, -12, 12);
            case "shift" -> shift = Mth.clamp(n, 0, 4);
            default -> throw new IllegalArgumentException(action);
        }
        setDirty();
    }

    public ServerSubLevel platform() { return base; }
    public ServerSubLevel wing() { return arm; }

    public String status(ServerLevel level) {
        if (base == null || arm == null) return "等待两个 Sable 区域加载";
        var first = base.logicalPose().transformPosition(Vec3.atCenterOf(base.getPlot().getCenterBlock()));
        var start = arm.getPlot().getCenterBlock();
        var axis = arm.logicalPose().transformPosition(Vec3.atCenterOf(start.east(7)))
            .subtract(arm.logicalPose().transformPosition(Vec3.atCenterOf(start))).normalize();
        return String.format(Locale.ROOT, "根部 %.2f %.2f %.2f，实测偏航 %.2f°，俯仰 %.2f°",
            first.x, first.y, first.z, Math.toDegrees(Math.atan2(-axis.z, axis.x)), Math.toDegrees(Math.asin(axis.y)));
    }

    /** Consume a single plain cobblestone from the designated input chest.
     * Only the underside of an intact, two-layer deck is eligible. No axial insertion. */
    public BlockPos feed(ServerLevel level) {
        if (base == null || base.isRemoved()) throw new IllegalStateException("平台未加载");
        var origin = base.getPlot().getCenterBlock();
        if (!(level.getBlockEntity(origin.offset(4, 1, 2)) instanceof ChestBlockEntity box))
            throw new IllegalStateException("供料箱已移除");
        int slot = -1;
        for (int i = 0; i < box.getContainerSize(); i++) {
            if (ItemStack.isSameItemSameComponents(box.getItem(i), new ItemStack(Items.COBBLESTONE))) {
                slot = i;
                break;
            }
        }
        if (slot < 0) throw new IllegalStateException("请先向平台的箱子放入普通圆石");
        for (int x = 2; x <= 4; x++) for (int z = -1; z <= 1; z++) {
            var target = origin.offset(x, -2, z);
            if (!safe(level, target)) continue;
            var old = box.getItem(slot).copy();
            box.removeItem(slot, 1);
            if (!level.setBlockAndUpdate(target, Blocks.COBBLESTONE.defaultBlockState())) {
                box.setItem(slot, old);
                throw new IllegalStateException("附着失败，材料已退回");
            }
            box.setChanged();
            return target.subtract(origin);
        }
        throw new IllegalStateException("没有安全的附着空位，未消耗材料");
    }

    private boolean safe(ServerLevel level, BlockPos target) {
        if (!level.isEmptyBlock(target) || !level.getBlockState(target.above()).is(Blocks.POLISHED_DEEPSLATE)
            || !level.getBlockState(target.above(2)).is(Blocks.DEEPSLATE_TILES)) return false;
        // Reject unrelated equipment in the local guard band, including empty piston travel.
        for (var p : BlockPos.betweenClosed(target.offset(-2, -2, -2), target.offset(2, 1, 2))) {
            var s = level.getBlockState(p);
            if (!s.isAir() && !s.is(Blocks.POLISHED_DEEPSLATE) && !s.is(Blocks.COBBLESTONE)) return false;
        }
        Vec3 world = base.logicalPose().transformPosition(Vec3.atCenterOf(target));
        var box = AABB.ofSize(world, 1.03, 1.03, 1.03);
        if (!level.getEntities(null, box).isEmpty()) return false;
        for (var pos : BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY, box.minZ), BlockPos.containing(box.maxX, box.maxY, box.maxZ))) {
            if (!level.isLoaded(pos) || !level.getBlockState(pos).isAir()) return false;
        }
        for (var other : SubLevelContainer.getContainer(level).getAllSubLevels()) {
            if (other == base) continue;
            var b = other.boundingBox();
            if (box.intersects(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ())) return false;
        }
        return true;
    }
}
