package io.github.resetsai.witherstorm;

import java.util.BitSet;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class TendrilEntity extends Entity {
    static final int MAX_LENGTH = TendrilMesh.MAX_CELLS / 25;
    private static final EntityDataAccessor<Integer> LENGTH = integerKey();
    private static final EntityDataAccessor<Long> LAST_GROWTH =
        SynchedEntityData.defineId(TendrilEntity.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<CompoundTag> BEND = tagKey();
    private static final EntityDataAccessor<CompoundTag> STRETCH = tagKey();
    private static final EntityDataAccessor<CompoundTag> DAMAGE =
        SynchedEntityData.defineId(TendrilEntity.class, EntityDataSerializers.COMPOUND_TAG);
    private int targetLength = 18;
    private long nextGrowth;
    private TendrilMesh cached;
    private double cachedTime;

    private static EntityDataAccessor<Integer> integerKey() {
        return SynchedEntityData.defineId(TendrilEntity.class, EntityDataSerializers.INT);
    }

    private static EntityDataAccessor<CompoundTag> tagKey() {
        return SynchedEntityData.defineId(TendrilEntity.class, EntityDataSerializers.COMPOUND_TAG);
    }

    private static CompoundTag transition(double from, int to, long start) {
        var tag = new CompoundTag();
        tag.putDouble("From", from);
        tag.putInt("To", to);
        tag.putLong("Start", start);
        return tag;
    }

    private double sample(EntityDataAccessor<CompoundTag> key, double time) {
        var tag = entityData.get(key);
        double t = Mth.clamp((time - tag.getLong("Start")) / 30.0, 0.0, 1.0);
        return Mth.lerp(t * t * (3 - 2 * t), tag.getDouble("From"), tag.getInt("To"));
    }

    private void animate(EntityDataAccessor<CompoundTag> key, int to) {
        long now = level().getGameTime();
        entityData.set(key, transition(sample(key, now), to, now));
    }

    public TendrilEntity(EntityType<TendrilEntity> type, Level level) {
        super(type, level);
        noPhysics = true;
        setNoGravity(true);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(LENGTH, 18).define(LAST_GROWTH, -4L).define(BEND, transition(110, 110, 0))
            .define(STRETCH, transition(100, 100, 0)).define(DAMAGE, new CompoundTag());
    }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        cached = null;
    }

    public int length() {
        return entityData.get(LENGTH);
    }

    private BitSet removed() {
        return BitSet.valueOf(entityData.get(DAMAGE).getLongArray("Removed"));
    }

    private void damage(BitSet cells) {
        var tag = new CompoundTag();
        tag.putLongArray("Removed", cells.toLongArray());
        entityData.set(DAMAGE, tag);
    }

    public TendrilMesh mesh(float partialTick) {
        double time = (double) level().getGameTime() + partialTick;
        if (cached == null || time != cachedTime) {
            double fraction = Mth.clamp((time - entityData.get(LAST_GROWTH)) / 4.0, 0.05, 1.0);
            cached = new TendrilMesh(length(), sample(BEND, time), sample(STRETCH, time), time, removed(), fraction);
            cachedTime = time;
        }
        return cached;
    }

    /** Project the same material cells and wounds onto a physical rig's measured positions. */
    public TendrilMesh meshOn(Vec3[] spine) {
        if (spine.length != length() + 1) throw new IllegalArgumentException("Expected one ring per boundary");
        return new TendrilMesh(spine, level().getGameTime(), removed());
    }

    public void grow(int amount) {
        if (amount <= 0) return;
        if (targetLength == length()) nextGrowth = level().getGameTime() + 4;
        targetLength += Math.min(MAX_LENGTH - targetLength, amount);
    }

    public int targetLength() {
        return targetLength;
    }

    @Override
    public void tick() {
        super.tick();
        if (!level().isClientSide && length() < targetLength && level().getGameTime() >= nextGrowth) {
            entityData.set(LENGTH, length() + 1);
            entityData.set(LAST_GROWTH, level().getGameTime());
            nextGrowth = level().getGameTime() + 4;
        }
    }

    public void bend(int degrees) {
        animate(BEND, Mth.clamp(degrees, 0, 150));
    }

    public void stretch(int percent) {
        animate(STRETCH, Mth.clamp(percent, 80, 140));
    }

    public void heal() {
        damage(new BitSet());
    }

    public boolean cut(int cell) {
        if (!(level() instanceof ServerLevel server) || cell < 0 || cell >= length() * 25 || !mesh(0).occupied(cell)) {
            return false;
        }
        Vec3 point = position().add(mesh(0).center(cell));
        BitSet cells = removed();
        cells.set(cell);
        damage(cells);
        server.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, Blocks.BLACKSTONE.defaultBlockState()),
            point.x, point.y, point.z, 24, 0.3, 0.3, 0.3, 0.08);
        server.playSound(null, point.x, point.y, point.z, SoundEvents.STONE_BREAK, SoundSource.BLOCKS, 1, 0.8f);
        return true;
    }

    @Override
    public AABB getBoundingBoxForCulling() {
        return getBoundingBox().inflate(length() * 1.4 + 5);
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distance) {
        return distance < 256 * 256;
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putInt("Length", length());
        tag.putInt("TargetLength", targetLength);
        tag.putLong("NextGrowth", nextGrowth);
        tag.putLong("LastGrowth", entityData.get(LAST_GROWTH));
        tag.put("Bend", entityData.get(BEND).copy());
        tag.put("Stretch", entityData.get(STRETCH).copy());
        tag.putLongArray("Removed", removed().toLongArray());
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        if (tag.contains("Length")) entityData.set(LENGTH, Mth.clamp(tag.getInt("Length"), 6, MAX_LENGTH));
        targetLength = Mth.clamp(tag.getInt("TargetLength"), length(), MAX_LENGTH);
        nextGrowth = tag.getLong("NextGrowth");
        if (tag.contains("LastGrowth")) entityData.set(LAST_GROWTH, tag.getLong("LastGrowth"));
        restoreTransition(tag, "Bend", BEND, 0, 150);
        restoreTransition(tag, "Stretch", STRETCH, 80, 140);
        damage(BitSet.valueOf(tag.getLongArray("Removed")).get(0, length() * 25));
    }

    private void restoreTransition(CompoundTag save, String name, EntityDataAccessor<CompoundTag> key, int min, int max) {
        if (!save.contains(name)) return;
        var tag = save.getCompound(name);
        double from = tag.getDouble("From");
        if (!Double.isFinite(from)) return;
        entityData.set(key, transition(Mth.clamp(from, min, max),
            Mth.clamp(tag.getInt("To"), min, max), tag.getLong("Start")));
    }
}
