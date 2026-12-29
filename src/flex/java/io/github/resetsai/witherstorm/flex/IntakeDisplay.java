package io.github.resetsai.witherstorm.flex;

import com.mojang.math.Transformation;
import java.util.UUID;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** A disposable preview of the journal entry. No item, inventory, collision, loot or saved entity. */
final class IntakeDisplay extends Display.BlockDisplay {
    static final float HALF = .24f;
    // Scale chosen so a 18° bank/tilt still fits strictly inside SweepGuard's HALF=0.24 box.
    private static final float BODY = .38f;
    private static final float HALF_BODY = BODY * .5f;
    private static final float MAX_TILT = (float) Math.toRadians(18.0);
    private final BlockState originState;
    private final float spinPhase;
    private final float tiltSign;
    private boolean assimilated;
    private long expires;

    IntakeDisplay(ServerLevel world, Vec3 point) {
        this(world, point, ShellBlocks.STORM.get().defaultBlockState(), null);
    }

    IntakeDisplay(ServerLevel world, Vec3 point, BlockState sourceState, UUID operationId) {
        super(EntityType.BLOCK_DISPLAY, world);
        // Containers never leak raw wood/latch visuals during transit; natural blocks assimilate near arrival.
        boolean showRaw = sourceState != null && !sourceState.isAir() && !sourceState.hasBlockEntity();
        this.originState = showRaw ? sourceState : ShellBlocks.STORM.get().defaultBlockState();
        this.assimilated = !showRaw;
        long seed = operationId == null ? 0L : operationId.getMostSignificantBits() ^ operationId.getLeastSignificantBits();
        this.spinPhase = (float) (Math.floorMod(seed, 360) * Math.PI / 180.0);
        this.tiltSign = (seed & 1L) == 0L ? 1f : -1f;
        writeVisual(this.originState, 0, .86f);
        moveToPoint(point);
        if (showRaw) {
            world.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, this.originState),
                    point.x, point.y, point.z, 8, .16, .16, .16, .04);
        }
        world.sendParticles(ParticleTypes.REVERSE_PORTAL,
                point.x, point.y, point.z, 6, .14, .14, .14, .02);
    }

    private void writeVisual(BlockState state, int age, float pulse) {
        float scale = BODY * pulse;
        float half = scale * .5f;
        float angle = spinPhase + age * .16f * tiltSign;
        float bank = MAX_TILT * (float) Math.sin(age * .22f);
        var rot = new Quaternionf().rotateY(angle).rotateZ(bank).rotateX(bank * .5f * tiltSign);
        var offset = rot.transform(new Vector3f(-half, -half, -half));
        var pose = new Transformation(offset, rot, new Vector3f(scale), null);
        var tag = new CompoundTag();
        tag.put("block_state", NbtUtils.writeBlockState(state));
        tag.put("transformation", Transformation.EXTENDED_CODEC.encodeStart(NbtOps.INSTANCE, pose).getOrThrow());
        tag.putInt("teleport_duration", 1);
        tag.putInt("interpolation_duration", 1);
        tag.putInt("start_interpolation", 0);
        readAdditionalSaveData(tag);
    }

    void moveToPoint(Vec3 point) {
        moveToPoint(point, 0, false);
    }

    void moveToPoint(Vec3 point, int age, boolean nearArrival) {
        setPos(point);
        expires = level().getGameTime() + 3;
        if (!(level() instanceof ServerLevel world)) return;
        if (age > 0) {
            if (!assimilated && nearArrival) {
                assimilated = true;
                world.sendParticles(ParticleTypes.REVERSE_PORTAL,
                        point.x, point.y, point.z, 10, .18, .18, .18, .035);
            }
            float ramp = Math.min(1f, age / 8f);
            float pulse = (.86f + .14f * ramp) * (nearArrival ? .94f : 1f);
            BlockState shown = assimilated ? ShellBlocks.STORM.get().defaultBlockState() : originState;
            writeVisual(shown, age, pulse);
            if ((age & 1) == 0) {
                world.sendParticles(assimilated ? ParticleTypes.REVERSE_PORTAL : ParticleTypes.PORTAL,
                        point.x, point.y, point.z, 2, .10, .10, .10, .02);
            }
        }
    }

    static void burstArrival(ServerLevel world, Vec3 point) {
        world.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, ShellBlocks.STORM.get().defaultBlockState()),
                point.x, point.y, point.z, 12, .20, .20, .20, .05);
        world.sendParticles(ParticleTypes.REVERSE_PORTAL,
                point.x, point.y, point.z, 8, .16, .16, .16, .03);
    }

    @Override public void tick() {
        super.tick();
        if (level().getGameTime() > expires || isPassenger() || isVehicle()) discard();
    }

    @Override public boolean shouldBeSaved() { return false; }
    @Override public boolean saveAsPassenger(CompoundTag tag) { return false; }
    @Override protected boolean canAddPassenger(Entity passenger) { return false; }
    @Override protected boolean canRide(Entity vehicle) { return false; }
}
