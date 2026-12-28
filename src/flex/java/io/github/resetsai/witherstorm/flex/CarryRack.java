package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Private, persistent hands. Stock, in-flight material and hand cargo are mutually exclusive. */
final class CarryRack {
    record Parcel(UUID id,BlockCargo cargo,BlockPos source,BlockPos intent) {
        Parcel placing(BlockPos target) { return new Parcel(id,cargo,source,target.immutable()); }
    }
    private final Map<UUID,Parcel> held = new HashMap<>();

    Parcel get(UUID player) { return held.get(player); }
    boolean isEmpty() { return held.isEmpty(); }
    int size() { return held.size(); }
    boolean contains(UUID id) { return held.values().stream().anyMatch(p -> p.id.equals(id)); }

    static boolean available(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.hasDisconnected() && player.isCreative()
                && player.mayBuild() && !player.isUsingItem() && player.getMainHandItem().isEmpty()
                && player.containerMenu==player.inventoryMenu && player.serverLevel()==player.getServer().overworld();
    }

    void take(VolumeAccess ctx, UUID id, BlockCargo cargo,BlockPos source) {
        // A VolumeActionEvent listener can change ownership or sight during the
        // legacy claim. Repeat the cross-source check after that listener returns.
        var stage=StormStage.hand(ctx.world());
        if (stage!=null) {
            var player=ctx.player();
            stage.supply().load(ctx.world());
            var target=ctx.rig().intake.target();
            double d=target==null?Double.POSITIVE_INFINITY:target.distance(player,ctx.rig().projected());
            var eye=player.getEyePosition();
            require(stage.supply().carrying(player.getUUID())==null && Double.isFinite(d)
                    && target.id().equals(id)
                    && (!stage.live() || !CarryNet.nearer(stage.supply().pick(player),d))
                    && stage.visible().test(eye,eye.add(player.getViewVector(1).normalize().scale(Math.sqrt(d)))),
                    "飞行材料的归属或遮挡已改变");
        }
        take(ctx.player(),id,cargo,source);
    }

    void take(ServerPlayer player,UUID id,BlockCargo cargo,BlockPos source) {
        require(available(player) && !held.containsKey(player.getUUID())
                && !contains(id),"手中已有材料或材料已被取走");
        held.put(player.getUUID(),new Parcel(id,cargo,source.immutable(),null));
    }

    /** Never guess the face behind a newly placed block or the body. */
    static BlockHitResult aimed(VolumeAccess ctx) {
        return aimed(ctx.player(),ctx.rig().projected());
    }

    static BlockHitResult aimed(ServerPlayer player,ProjectedGrid grid) {
        var world=player.serverLevel();
        Vec3 eye=player.getEyePosition();
        Vec3 end=eye.add(player.getViewVector(1).scale(Math.min(32,player.blockInteractionRange())));
        if (!world.hasChunksAt(BlockPos.containing(new AABB(eye,end).getMinPosition()),
                BlockPos.containing(new AABB(eye,end).getMaxPosition()))) return null;
        var hit=world.clip(new ClipContext(eye,end,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,player));
        if (hit.getType()!=HitResult.Type.BLOCK) return null;
        if (grid!=null && grid.pick(eye,hit.getLocation())!=null) return null;
        return hit;
    }

    // Only the server computes the placement surface. Reject a stale proposal even if a different
    // surface has just become reachable in the same direction.
    boolean place(VolumeAccess ctx,UUID id,BlockPos faceBlock,net.minecraft.core.Direction side,Runnable persist) {
        return deliver(ctx.player(),id,() -> {
            var hit=aimed(ctx);
            return hit!=null && hit.getBlockPos().equals(faceBlock) && hit.getDirection()==side ? hit : null;
        },target -> {
            var scene=ctx.rig().projected();
            if (scene==null) return true;
            var volume=new AABB(target).deflate(1e-5);
            return scene.parts.stream().noneMatch(cell -> cell.bounds().intersects(volume));
        },persist);
    }

    boolean place(ServerPlayer player,UUID id,BlockHitResult hit,Predicate<BlockPos> clear,Runnable persist) {
        return deliver(player,id,() -> hit,clear,persist);
    }

    private boolean deliver(ServerPlayer player,UUID id,Supplier<BlockHitResult> surface,
                            Predicate<BlockPos> clear,Runnable persist) {
        var key=player.getUUID();
        var p=get(key);
        if (!available(player) || p==null || !p.id.equals(id)) return false;
        require(p.intent==null,"上次交付结果待核对，禁止重复放置");
        var hit=surface.get();
        if (hit==null) return false;
        var target=CargoPlacement.preflight(player,hit,p.cargo);
        if (!clear.test(target) || get(key)!=p || !available(player)) return false;
        // Persist intent before invoking arbitrary block or mod callbacks. An ambiguous cancellation
        // leaves this intent locked. Only a verified no-write outcome may restore the old parcel.
        held.put(key,p.placing(target));
        persist.run();
        boolean written=CargoPlacement.place(player,hit,p.cargo,target);
        if (written) held.remove(key); else held.put(key,p);
        persist.run();
        return written;
    }

    ListTag save() {
        var entries=new ListTag();
        for (var player:held.keySet().stream().sorted().toList()) {
            var p=get(player);
            var entry=new CompoundTag();
            entry.putUUID("Player",player);
            entry.putUUID("Transfer",p.id);
            entry.putLong("Source",p.source.asLong());
            if (p.intent!=null) entry.putLong("Intent",p.intent.asLong());
            entry.put("Cargo",p.cargo.save());
            entries.add(entry);
        }
        return entries;
    }

    static CarryRack read(CompoundTag tag) {
        var rack=new CarryRack();
        if (!tag.contains("Carried")) return rack;
        var entries=tag.getList("Carried",Tag.TAG_COMPOUND);
        var ids=new HashSet<UUID>();
        for (int i=0;i<entries.size();i++) {
            var row=entries.getCompound(i);
            var player=row.getUUID("Player");
            var id=row.getUUID("Transfer");
            var target=row.contains("Intent") ? BlockPos.of(row.getLong("Intent")) : null;
            var p=new Parcel(id,BlockCargo.read(row.getCompound("Cargo")),BlockPos.of(row.getLong("Source")),target);
            require(ids.add(id) && rack.held.putIfAbsent(player,p)==null,"重复的手持材料凭据");
        }
        require(rack.save().equals(tag.get("Carried")),"手持材料记录不完整");
        return rack;
    }
}
