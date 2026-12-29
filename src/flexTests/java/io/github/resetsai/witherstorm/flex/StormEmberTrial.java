package io.github.resetsai.witherstorm.flex;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;

/**
 * Single-cell, non-spreading ignition experiment. Intentionally in flexTests.
 * Only an already committed, uniquely identified terrain transaction can offer
 * its original target. An explosion event alone proves no such thing.
 */
public final class StormEmberTrial {
    private final ServerLevel world;
    private final ServerPlayer owner;
    private final UUID stage;
    private final long epoch;
    private final BlockPos target;
    private final BlockState expected;
    private final StormShotWard ward;
    private final StormShot shot;
    private final boolean requested;
    private boolean ended,ambiguous;
    private ExplosionEvent.Start opening;
    private ExplosionEvent.Detonate detonation;
    private BlockEvent.BreakEvent checked;
    private WitherSkull source;

    private StormEmberTrial(ServerPlayer player,UUID stage,long epoch,BlockPos target,StormShot shot,boolean requested) {
        this.world=player.serverLevel();
        this.owner=player;
        this.stage=stage;
        this.epoch=epoch;
        this.target=target.immutable();
        this.expected=world.getBlockState(target);
        this.ward=new StormShotWard(world,stage,epoch,this.target);
        this.shot=shot;
        this.requested=requested;
    }

    static StormEmberTrial launch(ServerPlayer player,UUID stage,long epoch,BlockPos target,
                                  Vec3 origin,Vec3 direction,boolean armed,boolean ignite) {
        if (!(player.getServer() instanceof GameTestServer)) return null;
        // Every permission and all projectile handling remain in the regular flight.
        var shot=StormShot.launch(player,stage,epoch,origin,direction,target,armed,false);
        return shot==null?null:new StormEmberTrial(player,stage,epoch,target,shot,ignite);
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public void opening(ExplosionEvent.Start event) {
        var explosion=event.getExplosion();
        if (explosion.getIndirectSourceEntity()!=owner) return;
        if (opening!=null || !(explosion.getDirectSourceEntity() instanceof WitherSkull skull)) {
            ambiguous=true;
            return;
        }
        opening=event;
        source=skull;
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public void detonation(ExplosionEvent.Detonate event) {
        if (event.getExplosion().getIndirectSourceEntity()!=owner) return;
        if (detonation!=null || !single(event)) ambiguous=true;
        detonation=event;
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public void check(BlockEvent.BreakEvent event) {
        if (event.getPlayer()!=owner) return;
        if (checked!=null || !target.equals(event.getPos()) || event.getState()!=expected) ambiguous=true;
        checked=event;
    }

    private boolean single(ExplosionEvent.Detonate event) {
        var entries=event.getAffectedBlocks();
        return opening!=null && event.getExplosion()==opening.getExplosion()
                && entries.size()==1 && target.equals(entries.getFirst());
    }

    private boolean clear(long now) {
        if (ambiguous || !shot.exploded() || shot.state()!=StormShot.State.HIT
                || opening==null || opening.isCanceled() || !opening.getExplosion().center().equals(shot.impact())
                || detonation==null || !single(detonation) || checked==null || checked.isCanceled()
                || !StormImpact.ordinary(expected) || !ward.clear()
                || !world.mayInteract(owner,target) || !EventHooks.canEntityGrief(world,source)
                || !world.isInWorldBounds(target) || !world.getWorldBorder().isWithinBounds(target)
                || owner.serverLevel()!=world || world.getPlayerByUUID(owner.getUUID())!=owner
                || !owner.isCreative() || !owner.mayBuild() || !owner.isAlive() || !owner.hasPermissions(2)
                || owner.distanceToSqr(Vec3.atCenterOf(target))>96*96
                || source.isAddedToLevel() || source.isRemoved() || source.getOwner()!=owner
                || world.getGameTime()!=now || !ward.clear()
                || !world.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)
                || world.getGameRules().getBoolean(GameRules.RULE_DOFIRETICK)
                || world.captureBlockSnapshots || world.restoringBlockSnapshots || !world.capturedBlockSnapshots.isEmpty()
                || !StormShotSweep.loaded(world,new AABB(target).inflate(StormImpact.REACH))) return false;

        // Sterile fixture only. No portals, inventory, fuel, dropped cargo or nearby actors.
        if (!world.getEntities((Entity)null,new AABB(target).inflate(4),e->true).isEmpty()) return false;
        for (var p:BlockPos.betweenClosed(target.offset(-2,-1,-2),target.offset(2,2,2))) {
            if (p.equals(target.below())) {
                if (!world.getBlockState(p).is(Blocks.BEDROCK)) return false;
            } else if (!world.getBlockState(p).is(Blocks.AIR)) return false;
        }
        return BaseFireBlock.getState(world,target)==Blocks.FIRE.defaultBlockState()
                && Blocks.FIRE.defaultBlockState().canSurvive(world,target);
    }

    /**
     * A BEFORE event: air is still air in the snapshot and in the world. Writing
     * fire and then rolling it back could already schedule ticks or light a portal.
     */
    public static final class ProposedFire extends BlockEvent.EntityPlaceEvent {
        private ProposedFire(ServerLevel level,BlockPos pos,ServerPlayer owner) {
            super(BlockSnapshot.create(level.dimension(),level,pos),level.getBlockState(pos.below()),owner);
        }
        @Override public BlockState getState() { return Blocks.FIRE.defaultBlockState(); }
        @Override public BlockState getPlacedBlock() { return getState(); }
    }

    enum Result { FLYING, NO_BLAST, TERRAIN_ONLY, LIT, CLOSED }

    Result tick() {
        if (ended) return Result.CLOSED;
        ended=true;
        long now=world.getGameTime();
        NeoForge.EVENT_BUS.register(this);
        try {
            if (shot.tick(world,stage,epoch)) {
                ended=false;
                return Result.FLYING;
            }
        } finally {
            NeoForge.EVENT_BUS.unregister(this);
        }
        if (!shot.exploded()) return Result.NO_BLAST;
        if (!requested || !clear(now)) return Result.TERRAIN_ONLY;
        var request=new ProposedFire(world,target,owner);
        if (NeoForge.EVENT_BUS.post(request).isCanceled() || !clear(now)) return Result.TERRAIN_ONLY;
        boolean written=world.setBlock(target,request.getPlacedBlock(),3);
        return written && world.getBlockState(target).is(Blocks.FIRE)?Result.LIT:Result.TERRAIN_ONLY;
    }
}
