package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.BiPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.entity.projectile.ThrownEgg;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * ADR 012 KNOCKDOWN_FALL subsystem extracted from StageSupply to keep conservation,
 * rollback semantics, projectile sweeps, melee validation, and mixin protection hooks isolated.
 */
public final class RingKnockdown {
    static final String TRIDENT_HIT_TAG="witherstorm_trident_kd_until";
    private static final long TRIDENT_HIT_COOLDOWN_TICKS=4L;
    static final int MAX_REWIND_TICKS=8;
    static final double MAX_EYE_DRIFT=2.5;
    private static final double DIR_NORM_EPS=0.02;
    private static final double MAX_BLAST_RADIUS=32.0;
    private static final double MAX_TANGENTIAL_SPEED=1.5;

    private record Undo(UUID id,StageSupply.Flight flight,BlockPos dropPos,Long prevProtect,Entity entity) {}

    private RingKnockdown() {}

    private static FlowPath.TargetProjector interpolateProjector(
            FlowPath.TargetProjector prevProj,FlowPath.TargetProjector lagProj,double alpha) {
        if (prevProj==null || prevProj==lagProj || alpha>=1.0) return lagProj;
        if (lagProj==null) return prevProj;
        return (pos,face) -> {
            var cur=lagProj.project(pos,face);
            if (cur==null) return null;
            var prev=prevProj.project(pos,face);
            if (prev==null) return cur;
            var center=prev.worldCenter().lerp(cur.worldCenter(),alpha);
            var nLerp=prev.worldNormal().lerp(cur.worldNormal(),alpha);
            double lenSq=nLerp.lengthSqr();
            var normal=lenSq>=1e-12 && Double.isFinite(lenSq)
                    ? nLerp.scale(1.0/Math.sqrt(lenSq))
                    : cur.worldNormal();
            return new FlowPath.ProjectedTarget(center,normal);
        };
    }

    private static boolean immuneToKnockdown(FlowPath.Unit u,long sampleTick) {
        int phase=FlowPath.visualPhase(u.visual());
        return u.born()>sampleTick || phase==FlowPath.PHASE_OVERCAP_SHRED || phase==FlowPath.PHASE_LINED_DEFLECT;
    }

    /** Mixin hook (EntityDropProtection): propagate anti-re-suction tag when a knocked FallingBlockEntity shatters. */
    public static void propagateDropProtection(Entity source,ItemEntity dropped) {
        if (!(source instanceof FallingBlockEntity) || dropped==null || source.level().isClientSide()) return;
        long until=source.getPersistentData().getLong(StageSupply.KNOCKDOWN_PROTECT_TAG);
        if (until>source.level().getGameTime())
            dropped.getPersistentData().putLong(StageSupply.KNOCKDOWN_PROTECT_TAG,until);
    }

    /** Mixin hook (FallingBlockLanding): protect solidified landing block from immediate re-suction. */
    public static void recordLandingProtection(FallingBlockEntity falling) {
        if (falling==null || !falling.isRemoved() || !(falling.level() instanceof ServerLevel server)) return;
        long until=falling.getPersistentData().getLong(StageSupply.KNOCKDOWN_PROTECT_TAG);
        if (until<=server.getGameTime()) return;
        var pos=falling.blockPosition();
        var placed=server.getBlockState(pos);
        var orig=falling.getBlockState().getBlock();
        if (!placed.isAir() && matchesLandedBlock(orig,placed))
            StormStage.protectBlock(server,pos,until);
    }

    static boolean matchesLandedBlock(net.minecraft.world.level.block.Block orig,
                                      net.minecraft.world.level.block.state.BlockState placed) {
        if (placed.is(orig)) return true;
        if (orig instanceof net.minecraft.world.level.block.AnvilBlock)
            return placed.is(net.minecraft.tags.BlockTags.ANVIL);
        if (orig instanceof net.minecraft.world.level.block.ConcretePowderBlock) {
            var origKey=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(orig);
            var placedKey=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(placed.getBlock());
            String path=origKey.getPath();
            return path.endsWith("_concrete_powder")
                    && origKey.getNamespace().equals(placedKey.getNamespace())
                    && placedKey.getPath().equals(path.substring(0,path.length()-"_powder".length()));
        }
        return false;
    }

    static StageSupply.KnockdownResult knockdown(StageSupply supply,ServerLevel level,UUID id,int protectTicks) {
        return knockdown(supply,level,id,protectTicks,null);
    }

    static StageSupply.KnockdownResult knockdown(StageSupply supply,ServerLevel level,UUID id,int protectTicks,TentacleWake wake) {
        if (supply.isFailed() || supply.isBusy() || level.noSave) return null;
        supply.load(level);
        require(supply.center()!=null && protectTicks>=StageSupply.KNOCKDOWN_PROTECT_MIN_TICKS
                && protectTicks<=StageSupply.KNOCKDOWN_PROTECT_MAX_TICKS,"击落保护时长或锚点无效");
        supply.setBusy(true);
        var undos=new ArrayList<Undo>(1);
        try {
            var res=knockdownNoPersist(supply,level,id,protectTicks,undos,wake);
            if (res==null) return null;
            commitOrRollback(supply,level,undos);
            return res;
        } finally { supply.setBusy(false); }
    }

    static List<StageSupply.KnockdownResult> knockdownExplosion(StageSupply supply,ServerLevel level,
            Vec3 blastCenter,double blastRadius,int protectTicks) {
        return knockdownExplosion(supply,level,blastCenter,blastRadius,protectTicks,null);
    }

    static List<StageSupply.KnockdownResult> knockdownExplosion(StageSupply supply,ServerLevel level,
            Vec3 blastCenter,double blastRadius,int protectTicks,TentacleWake wake) {
        if (supply.isFailed() || supply.isBusy() || level.noSave) return List.of();
        if (blastCenter==null || !FlowPath.valid(blastCenter) || !Double.isFinite(blastRadius) || blastRadius<=0.0)
            return List.of();
        supply.load(level);
        if (supply.center()==null || supply.flightsMap().isEmpty()) return List.of();
        require(protectTicks>=StageSupply.KNOCKDOWN_PROTECT_MIN_TICKS
                && protectTicks<=StageSupply.KNOCKDOWN_PROTECT_MAX_TICKS,"击落保护时长无效");
        double clamped=Math.min(blastRadius,MAX_BLAST_RADIUS);
        double rSq=clamped*clamped;
        long clock=supply.time();
        double radius=supply.radius();
        var proj=supply.targetProjector();
        var targets=new ArrayList<UUID>();
        for (var entry : supply.flightsMap().entrySet()) {
            var u=entry.getValue().unit();
            if (immuneToKnockdown(u,clock) || (u.target()!=null && proj==null)) continue;
            var pos=FlowPath.position(u,supply.laggedCenter(FlowPath.lagTicks(u.id())),radius,clock,proj,wake);
            if (pos.distanceToSqr(blastCenter)<=rSq) targets.add(entry.getKey());
        }
        if (targets.isEmpty()) return List.of();
        supply.setBusy(true);
        var results=new ArrayList<StageSupply.KnockdownResult>(targets.size());
        var undos=new ArrayList<Undo>(targets.size());
        try {
            for (var id : targets) {
                var res=knockdownNoPersist(supply,level,id,protectTicks,undos,wake);
                if (res!=null) results.add(res);
            }
            if (results.isEmpty()) return List.of();
            commitOrRollback(supply,level,undos);
            return results;
        } finally { supply.setBusy(false); }
    }

    static StageSupply.KnockdownResult tryMeleeKnockdown(StageSupply supply,ServerPlayer player,UUID unitId,
            int protectTicks,BiPredicate<Vec3,Vec3> visible) {
        return tryMeleeKnockdown(supply,player,unitId,protectTicks,visible,null);
    }

    static StageSupply.KnockdownResult tryMeleeKnockdown(StageSupply supply,ServerPlayer player,UUID unitId,
            int protectTicks,BiPredicate<Vec3,Vec3> visible,TentacleWake wake) {
        return tryMeleeKnockdown(supply,player,unitId,null,protectTicks,visible,wake);
    }

    static StageSupply.KnockdownResult tryMeleeKnockdown(StageSupply supply,ServerPlayer player,
            RingKnockdownPacket packet,int protectTicks,BiPredicate<Vec3,Vec3> visible,TentacleWake wake) {
        if (packet==null) return null;
        return tryMeleeKnockdown(supply,player,packet.unitId(),packet,protectTicks,visible,wake);
    }

    private static StageSupply.KnockdownResult tryMeleeKnockdown(StageSupply supply,ServerPlayer player,UUID unitId,
            RingKnockdownPacket packet,int protectTicks,BiPredicate<Vec3,Vec3> visible,TentacleWake wake) {
        var level=player.serverLevel();
        if (supply.isFailed() || supply.isBusy() || level.noSave || unitId==null) return null;
        if (!level.getServer().isSameThread() || player.isSpectator() || !player.isAlive()
                || player.isRemoved() || player.hasDisconnected() || !player.mayBuild()
                || player.isUsingItem() || player.isSleeping()
                || player.containerMenu!=player.inventoryMenu) return null;
        supply.load(level);
        if (supply.center()==null || supply.flightsMap().isEmpty()) return null;
        long clock=supply.time();
        var targetFlight=supply.flightsMap().get(unitId);
        // R4-D3: always enforce knockdown immunity at the current authoritative server clock.
        if (targetFlight==null || immuneToKnockdown(targetFlight.unit(),clock)) return null;
        var curProj=supply.targetProjector();
        if (targetFlight.unit().target()!=null && curProj==null) return null;
        double blockRange=player.blockInteractionRange();
        double entityRange=player.entityInteractionRange();
        double rawReach=Math.max(Double.isFinite(blockRange) ? blockRange : 0.0,
                Double.isFinite(entityRange) ? entityRange : 0.0);
        if (!(rawReach>0.0)) return null;
        double reach=Math.min(32.0,rawReach);
        var serverEye=player.getEyePosition();
        if (!FlowPath.valid(serverEye)) return null;
        Vec3 eye;
        Vec3 dir;
        int minLag;
        int maxLag;
        double samplePartial=1.0;
        if (packet!=null) {
            long reqTick=packet.sampleTick();
            float reqPartial=packet.samplePartial();
            if (reqTick<0L || reqTick>clock || !Float.isFinite(reqPartial)
                    || reqPartial<0.0F || reqPartial>1.0F) return null;
            double effectiveTick=(reqPartial<1.0F && reqTick>0L) ? (reqTick-1.0+reqPartial) : reqTick;
            double effectiveLag=clock-effectiveTick;
            if (effectiveLag<0.0 || effectiveLag>MAX_REWIND_TICKS+1e-6) return null;
            var clientEye=packet.eye();
            var clientDir=packet.dir();
            if (!FlowPath.valid(clientEye) || !FlowPath.valid(clientDir)) return null;
            if (clientEye.distanceToSqr(serverEye)>MAX_EYE_DRIFT*MAX_EYE_DRIFT) return null;
            double lenSq=clientDir.lengthSqr();
            if (!Double.isFinite(lenSq) || Math.abs(lenSq-1.0)>DIR_NORM_EPS) return null;
            eye=clientEye;
            dir=clientDir.scale(1.0/Math.sqrt(lenSq));
            minLag=maxLag=(int)(clock-reqTick);
            samplePartial=reqPartial;
        } else {
            var serverDir=player.getViewVector(1.0F);
            double lenSq=serverDir.lengthSqr();
            if (!FlowPath.valid(serverDir) || !(lenSq>1e-9)) return null;
            eye=serverEye;
            dir=serverDir.scale(1.0/Math.sqrt(lenSq));
            minLag=0;
            maxLag=MAX_REWIND_TICKS;
        }
        var end=eye.add(dir.scale(reach));
        var activeUnits=supply.units();
        double radius=supply.radius();
        FlowPath.Hit hit=null;
        for (int lag=minLag; lag<=maxLag; lag++) {
            long sampleTick=clock-lag;
            if (sampleTick<0L) break;
            var lagProj=supply.laggedProjector(lag);
            double lagRadius=supply.laggedRadius(lag);
            boolean interp=samplePartial<1.0 && sampleTick>0L;
            double prevRadius=interp ? supply.laggedRadius(lag+1) : lagRadius;
            var prevProj=interp ? supply.laggedProjector(lag+1) : lagProj;
            FlowPath.Hit best=null;
            for (var u : activeUnits) {
                if (immuneToKnockdown(u,sampleTick) || (u.target()!=null && lagProj==null)) continue;
                var lagged=supply.laggedCenter(FlowPath.lagTicks(u.id())+lag);
                Vec3 pos;
                if (!interp || u.born()>sampleTick-1L) {
                    pos=FlowPath.position(u,lagged,lagRadius,sampleTick,lagProj,wake);
                } else if (u.target()!=null) {
                    var prevCenter=supply.laggedCenter(FlowPath.lagTicks(u.id())+lag+1);
                    var interpCenter=prevCenter.lerp(lagged,samplePartial);
                    double interpRadius=prevRadius+(lagRadius-prevRadius)*samplePartial;
                    var interpProj=interpolateProjector(prevProj,lagProj,samplePartial);
                    pos=FlowPath.position(u,interpCenter,interpRadius,(sampleTick-1.0)+samplePartial,interpProj,wake);
                } else {
                    var prevCenter=supply.laggedCenter(FlowPath.lagTicks(u.id())+lag+1);
                    var fromPos=FlowPath.position(u,prevCenter,prevRadius,sampleTick-1L,prevProj,wake);
                    var toPos=FlowPath.position(u,lagged,lagRadius,sampleTick,lagProj,wake);
                    pos=fromPos.lerp(toPos,samplePartial);
                }
                best=FlowPath.nearer(best,u.id(),pos,eye,end);
            }
            if (best!=null && unitId.equals(best.id())) {
                hit=best;
                break;
            }
        }
        if (hit==null) return null;
        var p=BlockPos.containing(hit.center());
        var dropPos=BlockPos.containing(FlowPath.position(targetFlight.unit(),
                supply.laggedCenter(FlowPath.lagTicks(targetFlight.unit().id())),radius,clock,curProj,wake));
        var line=new AABB(eye,hit.point()).minmax(new AABB(serverEye,hit.point()))
                .minmax(new AABB(p)).minmax(new AABB(dropPos)).inflate(.001);
        for (int x=(int)Math.floor(line.minX)>>4; x<=(int)Math.floor(line.maxX)>>4; x++)
            for (int z=(int)Math.floor(line.minZ)>>4; z<=(int)Math.floor(line.maxZ)>>4; z++)
                if (level.getChunkSource().getChunkNow(x,z)==null) return null;
        if (!canKnockAt(level,player,p) || !canKnockAt(level,player,dropPos)) return null;
        var rig=FlexRig.find(level);
        if (rig!=null && rig.projected()!=null
                && (rig.projected().pick(eye,hit.point())!=null
                        || rig.projected().pick(serverEye,hit.point())!=null)) return null;
        if (TendrilTrace.occupiedSubLevel(level,new AABB(eye,hit.point()).inflate(1e-5))
                || TendrilTrace.occupiedSubLevel(level,new AABB(serverEye,hit.point()).inflate(1e-5))
                || !Aim.clear(player,eye,hit.point(),true,ClipContext.Block.COLLIDER)
                || !Aim.clear(player,serverEye,hit.point(),true,ClipContext.Block.COLLIDER)
                || (visible!=null && (!visible.test(eye,hit.point()) || !visible.test(serverEye,hit.point())))) return null;
        return knockdown(supply,level,hit.id(),protectTicks,wake);
    }

    private static boolean canKnockAt(ServerLevel level,ServerPlayer player,BlockPos pos) {
        return level.isInWorldBounds(pos) && level.isPositionEntityTicking(pos)
                && level.getWorldBorder().isWithinBounds(pos) && level.mayInteract(player,pos)
                && !player.blockActionRestricted(level,pos,player.gameMode.getGameModeForPlayer());
    }

    static int sweepProjectiles(StageSupply supply,ServerLevel level,int protectTicks) {
        return sweepProjectiles(supply,level,protectTicks,null);
    }

    static int sweepProjectiles(StageSupply supply,ServerLevel level,int protectTicks,TentacleWake wake) {
        if (supply.isFailed() || supply.isBusy() || level.noSave) return 0;
        supply.load(level);
        if (supply.flightsMap().isEmpty() || supply.center()==null) return 0;
        require(protectTicks>=StageSupply.KNOCKDOWN_PROTECT_MIN_TICKS
                && protectTicks<=StageSupply.KNOCKDOWN_PROTECT_MAX_TICKS,"击落保护时长无效");
        var center=supply.center();
        double radius=supply.radius();
        long now=level.getGameTime();
        double extent=Math.max(64.0,1.4*radius+8.0);
        double height=Math.max(64.0,30.0*FlowPath.thickness(radius));
        var bounds=new AABB(center.x-extent,center.y-height,center.z-extent,
                center.x+extent,center.y+height,center.z+extent);
        var projectiles=level.getEntitiesOfClass(Projectile.class,bounds,
                p -> isKineticProjectile(p,now));
        if (projectiles.isEmpty()) return 0;
        supply.setBusy(true);
        var snapshot=new ArrayList<>(supply.units());
        var knockedIds=new HashSet<UUID>();
        var undos=new ArrayList<Undo>();
        var bounced=new ArrayList<ThrownTrident>();
        var discarded=new ArrayList<Projectile>();
        long clock=supply.time();
        try {
            for (var proj : projectiles) {
                if (supply.flightsMap().isEmpty()) break;
                var vel=proj.getDeltaMovement();
                if (vel.lengthSqr()<1e-6) continue;
                var to=proj.position();
                var from=new Vec3(proj.xo,proj.yo,proj.zo);
                if (from.distanceToSqr(to)>256.0) from=to.subtract(vel);
                if (from.distanceToSqr(to)<1e-6) continue;
                var sweepProj=supply.targetProjector();
                FlowPath.Hit hit=null;
                for (var u : snapshot) {
                    if (knockedIds.contains(u.id()) || immuneToKnockdown(u,clock) || (u.target()!=null && sweepProj==null)) continue;
                    var lagged=supply.laggedCenter(FlowPath.lagTicks(u.id()));
                    hit=FlowPath.nearer(hit,u.id(),FlowPath.position(u,lagged,radius,clock,sweepProj,wake),from,to);
                }
                if (hit==null) continue;
                var blockHit=level.clip(new ClipContext(from,hit.point(),
                        ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,proj));
                if (blockHit.getType()!=HitResult.Type.MISS) continue;
                if (knockdownNoPersist(supply,level,hit.id(),protectTicks,undos,wake)!=null) {
                    knockedIds.add(hit.id());
                    if (proj instanceof ThrownTrident trident) bounced.add(trident);
                    else discarded.add(proj);
                }
            }
            if (!undos.isEmpty()) {
                boolean committed=false;
                try {
                    commitOrRollback(supply,level,undos);
                    committed=true;
                } catch (StageSupplyFile.PreCommitException pre) {
                    throw pre;
                } catch (RuntimeException post) {
                    committed=true;
                    throw post;
                } finally {
                    if (committed) {
                        for (var t : bounced) {
                            t.setDeltaMovement(t.getDeltaMovement().scale(-0.2));
                            t.getPersistentData().putLong(TRIDENT_HIT_TAG,now+TRIDENT_HIT_COOLDOWN_TICKS);
                        }
                        for (var p : discarded) p.discard();
                    }
                }
            }
            return undos.size();
        } finally { supply.setBusy(false); }
    }

    private static boolean isKineticProjectile(Projectile p,long now) {
        if (!p.isAlive() || p.isRemoved() || p.onGround() || p.tickCount<=0) return false;
        if (p instanceof ThrownTrident trident) {
            if (trident.noPhysics || now<trident.getPersistentData().getLong(TRIDENT_HIT_TAG)) return false;
            return true;
        }
        return p instanceof AbstractArrow || p instanceof Snowball || p instanceof ThrownEgg;
    }

    private static StageSupply.KnockdownResult knockdownNoPersist(StageSupply supply,ServerLevel level,
            UUID id,int protectTicks,List<Undo> undos,TentacleWake wake) {
        var f=supply.flightsMap().get(id);
        long clock=supply.time();
        if (f==null || immuneToKnockdown(f.unit(),clock)) return null;
        var proj=supply.targetProjector();
        if (f.unit().target()!=null && proj==null) return null;
        var unitCenter=supply.laggedCenter(FlowPath.lagTicks(f.unit().id()));
        double radius=supply.radius();
        var pos=FlowPath.position(f.unit(),unitCenter,radius,clock,proj,wake);
        var prevProj=supply.laggedProjector(1);
        if (prevProj==null) prevProj=proj;
        var prevCenter=supply.laggedCenter(FlowPath.lagTicks(f.unit().id())+1);
        var vel=(clock>0 && (wake==null || wake.snapshotAt(clock-1)!=null))
                ? pos.subtract(FlowPath.position(f.unit(),prevCenter,supply.laggedRadius(1),clock-1,prevProj,wake))
                : clock>0
                        ? FlowPath.position(f.unit(),unitCenter,radius,clock,proj,null)
                                .subtract(FlowPath.position(f.unit(),prevCenter,supply.laggedRadius(1),clock-1,prevProj,null))
                        : FlowPath.position(f.unit(),unitCenter,radius,1,proj,null)
                                .subtract(FlowPath.position(f.unit(),unitCenter,radius,0,proj,null));
        if (vel.lengthSqr()>MAX_TANGENTIAL_SPEED*MAX_TANGENTIAL_SPEED)
            vel=vel.normalize().scale(MAX_TANGENTIAL_SPEED);
        var state=f.cargo().state();
        boolean stormBlock=state.is(ShellBlocks.STORM.get());
        var dropPos=BlockPos.containing(pos);
        if (!level.isInWorldBounds(dropPos) || !level.isPositionEntityTicking(dropPos)
                || !level.getWorldBorder().isWithinBounds(dropPos)) return null;
        long now=level.getGameTime();
        long protectUntil=now+protectTicks;

        Entity spawnedEntity;
        boolean spawned;
        if (level.getBlockState(dropPos).isAir() && state.getFluidState().isEmpty()) {
            // MC 1.21.1 FallingBlockEntity constructor is private; fall() is the only public factory.
            var falling=FallingBlockEntity.fall(level,dropPos,state);
            falling.setPos(pos.x,pos.y,pos.z);
            falling.setDeltaMovement(vel);
            falling.dropItem=true;
            falling.getPersistentData().putLong(StageSupply.KNOCKDOWN_PROTECT_TAG,protectUntil);
            spawnedEntity=falling;
            spawned=!falling.isRemoved() && level.getEntity(falling.getId())==falling;
        } else {
            var item=new ItemEntity(level,pos.x,pos.y,pos.z,new ItemStack(state.getBlock()));
            item.setDefaultPickUpDelay();
            item.setDeltaMovement(vel);
            item.getPersistentData().putLong(StageSupply.KNOCKDOWN_PROTECT_TAG,protectUntil);
            spawnedEntity=item;
            spawned=level.addFreshEntity(item) && !item.isRemoved();
        }
        if (!spawned) return null;

        supply.flightsMap().remove(id);
        supply.incrementPlaced();
        supply.invalidateMotion();
        var protMap=supply.protectionMap();
        if (protMap.size()>64) protMap.values().removeIf(until -> until<=now);
        Long prevProtect=protMap.get(dropPos);
        protMap.merge(dropPos.immutable(),protectUntil,Math::max);
        undos.add(new Undo(id,f,dropPos.immutable(),prevProtect,spawnedEntity));
        return new StageSupply.KnockdownResult(id,pos,vel,state,stormBlock,protectUntil,true);
    }

    private static void commitOrRollback(StageSupply supply,ServerLevel level,List<Undo> undos) {
        try {
            supply.persist();
        } catch (StageSupplyFile.PreCommitException pre) {
            // ATOMIC_MOVE did NOT occur: roll back all in-memory state and discard spawned entities cleanly.
            for (int i=undos.size()-1; i>=0; i--) {
                var u=undos.get(i);
                supply.flightsMap().put(u.id(),u.flight());
                supply.decrementPlaced();
                if (u.prevProtect()==null) supply.protectionMap().remove(u.dropPos());
                else supply.protectionMap().put(u.dropPos(),u.prevProtect());
                u.entity().discard();
            }
            supply.invalidateMotion();
            supply.clearFailedAfterRollback();
            throw pre;
        }
        long now=level.getGameTime();
        for (var u : undos) {
            var tgt=u.flight().unit().target();
            if (tgt!=null) supply.notifyRepairKnockdown(u.id(),tgt.pos(),now);
        }
        // Post-ATOMIC_MOVE RuntimeException: new ledger IS on disk. Keep failed=true and NEVER discard entities.
    }
}
