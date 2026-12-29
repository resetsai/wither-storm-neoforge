package io.github.resetsai.witherstorm.flex;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;

/** Transient identity of the actual firing stage. A command holder is not a bond.
 * Rebinding, unbinding or replacing the stage consumes all outstanding authority. */
final class StormShotWard {
    private final ServerLevel level;
    private final UUID stage,bond;
    private final long epoch,version;
    private final StormWork work;
    private final BlockPos target;
    private final AABB danger;

    StormShotWard(ServerLevel level,UUID id,long epoch,BlockPos target) {
        this.level=level;
        this.stage=id;
        this.epoch=epoch;
        this.target=target;
        this.work=StormStage.currentWork(level,id,epoch);
        this.bond=StormStage.bondId(level,id);
        this.version=StormStage.bondVersion(level,id);
        // Explosion queries twice its power, plus a block of rounding on either side.
        danger=new AABB(target).inflate(StormImpact.REACH);
    }

    boolean live() {
        return work!=null && version>=0 && StormStage.active(level,stage,epoch)
                && StormStage.currentWork(level,stage,epoch)==work
                && StormStage.bondVersion(level,stage)==version
                && Objects.equals(StormStage.bondId(level,stage),bond);
    }

    boolean protectedContact(Entity e) {
        return StormStage.protectedByBond(level,stage,e);
    }

    /** Source, blast and support are separate checks. A host or rider with one foot in
     * the volume prevents the entire burst. Also protect footing above a vertical drop. */
    boolean outside() {
        if (!live()) return false;
        var player=StormStage.bonded(level,stage);
        if (player!=null) {
            var root=player.getRootVehicle();
            if (!safe(root)) return false;
            if (root.isVehicle()) for (var e:root.getIndirectPassengers()) if (!safe(e)) return false;
        }
        return true;
    }

    private boolean safe(Entity actor) {
        if (actor.level()!=level || actor.isRemoved()) return false;
        var body=actor.getBoundingBox();
        if (danger.intersects(body)) return false;
        int pad=StormImpact.LIMIT+1;
        return body.maxY<target.getY() || body.maxX<target.getX()-pad || body.minX>target.getX()+1+pad
                || body.maxZ<target.getZ()-pad || body.minZ>target.getZ()+1+pad;
    }

    /** At most once per transaction boundary. Unknown body queries fail closed. */
    boolean clear() {
        return outside() && work.clearBody(level,target,StormImpact.REACH)
                && clearAssembly(danger) && outside();
    }

    boolean clearSingle(net.minecraft.world.phys.EntityHitResult contact) {
        var at=BlockPos.containing(contact.getLocation());
        var e=contact.getEntity();
        return live() && !protectedContact(e) && work.clearBody(level,at,1)
                && clearAssembly(new AABB(at).inflate(1)) && live() && !protectedContact(e);
    }

    boolean clearContact(HitResult contact) {
        var at=BlockPos.containing(contact.getLocation());
        return clear() && work.clearBody(level,at,1) && clearAssembly(new AABB(at).inflate(1));
    }

    private boolean clearAssembly(AABB area) {
        if (StormSupport.attachmentsIn(level,area)) return false;
        var rig=FlexRig.find(level);
        if (rig==null) return true;
        var grid=rig.projected();
        if (grid!=null) return !grid.bounds.inflate(1).intersects(area);
        // No trusted pose for the legacy workshop: reserve its complete anchor reach.
        return !new AABB(rig.anchor()).inflate(80).intersects(area)
                && !AABB.ofSize(rig.base(),160,160,160).intersects(area);
    }
}
