package io.github.resetsai.witherstorm.flex;

import com.mojang.math.Transformation;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/** A disposable preview of the journal entry. No item, inventory, collision, loot or saved entity. */
final class IntakeDisplay extends Display.BlockDisplay {
    static final float HALF = .24f;
    private long expires;

    IntakeDisplay(ServerLevel world, Block block, Vec3 point) {
        super(EntityType.BLOCK_DISPLAY,world);
        var pose = new Transformation(new Vector3f(-HALF),null,new Vector3f(2*HALF),null);
        var tag = new CompoundTag();
        tag.put("block_state",NbtUtils.writeBlockState(block.defaultBlockState()));
        tag.put("transformation",Transformation.EXTENDED_CODEC.encodeStart(NbtOps.INSTANCE,pose).getOrThrow());
        tag.putInt("teleport_duration",1);
        readAdditionalSaveData(tag);
        moveToPoint(point);
    }

    void moveToPoint(Vec3 point) {
        setPos(point);
        expires = level().getGameTime()+3;
    }

    @Override public void tick() {
        super.tick();
        if (level().getGameTime()>expires || isPassenger() || isVehicle()) discard();
    }

    @Override public boolean shouldBeSaved() { return false; }
    @Override public boolean saveAsPassenger(CompoundTag tag) { return false; }
    @Override protected boolean canAddPassenger(Entity passenger) { return false; }
    @Override protected boolean canRide(Entity vehicle) { return false; }
}
