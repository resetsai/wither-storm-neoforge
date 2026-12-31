package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** One server-side owner for the stage. No entities in steady orbit, strict conservation (delta == 0). */
final class StageSupply {
    static final int CIRCULATE=400;
    static final int DEFAULT_N_MAX=FlowPacket.LIMIT;
    static final int OVERCAP_SHRED_TICKS=20;
    static final int KNOCKDOWN_PROTECT_MIN_TICKS=60;
    static final int KNOCKDOWN_PROTECT_MAX_TICKS=100;
    static final int DEFAULT_KNOCKDOWN_PROTECT_TICKS=80;
    static final String KNOCKDOWN_PROTECT_TAG="witherstorm_knockdown_protect_until";
    private static final int CHECKPOINT=100, MAX_HANDS=1024, MAX_DISTANCE=8192;

    record KnockdownResult(UUID id,Vec3 position,Vec3 tangentialVelocity,BlockState state,
                           boolean isStormBlock,long protectUntilTick,boolean entitySpawned) {}

    private record Flight(FlowPath.Unit unit,BlockPos source,BlockCargo cargo,long shredStart,boolean debris) {
        Flight(FlowPath.Unit unit,BlockPos source,BlockCargo cargo) { this(unit,source,cargo,-1L,false); }

        CompoundTag save() {
            var row=new CompoundTag();
            row.putUUID("Id",unit.id());
            row.putLong("Born",unit.born());
            row.putLong("Source",source.asLong());
            row.putDouble("X",unit.origin().x);
            row.putDouble("Y",unit.origin().y);
            row.putDouble("Z",unit.origin().z);
            row.put("Cargo",cargo.save());
            if (unit.peel()!=null) row.putByte("Peel",unit.peel().packed());
            if (unit.visual()!=0) row.putShort("Visual",unit.visual());
            if (shredStart>=0) row.putLong("ShredStart",shredStart);
            if (debris) row.putBoolean("Debris",true);
            return row;
        }
    }

    private final UUID stage;
    private final StageSupplyIds ids;
    private final LinkedHashMap<UUID,Flight> flights=new LinkedHashMap<>();
    private final Map<BlockPos,Long> knockdownProtection=new HashMap<>();
    private List<FlowPath.Unit> motion;
    private CarryRack hands=new CarryRack();
    private StormReserve reserve=new StormReserve();
    private ServerLevel world;
    private StageSupplyFile file;
    private boolean busy,failed;
    private int ringCapacity;
    private long clock,placed,lastTick=Long.MIN_VALUE;
    private Vec3 center;
    private double radius;

    StageSupply(UUID stage) {
        this.stage=Objects.requireNonNull(stage);
        ids=new StageSupplyIds(stage);
    }

    /** Map a real BlockState to its lightweight 4-bit visual terrain palette index. */
    static int paletteFor(BlockState state) {
        if (state.is(Blocks.GRASS_BLOCK)) return FlowPath.PALETTE_GRASS;
        if (state.is(Blocks.DIRT) || state.is(Blocks.COARSE_DIRT) || state.is(Blocks.PODZOL)) return FlowPath.PALETTE_DIRT;
        if (state.is(Blocks.STONE)) return FlowPath.PALETTE_STONE;
        if (state.is(Blocks.COBBLESTONE)) return FlowPath.PALETTE_COBBLESTONE;
        if (state.is(Blocks.ANDESITE) || state.is(Blocks.GRANITE) || state.is(Blocks.DIORITE)) return FlowPath.PALETTE_ANDESITE;
        if (state.is(Blocks.DEEPSLATE) || state.is(Blocks.COBBLED_DEEPSLATE)) return FlowPath.PALETTE_DEEPSLATE;
        if (state.is(Blocks.OAK_LOG) || state.is(Blocks.SPRUCE_LOG) || state.is(Blocks.BIRCH_LOG)) return FlowPath.PALETTE_OAK_LOG;
        if (state.is(Blocks.SAND) || state.is(Blocks.RED_SAND)) return FlowPath.PALETTE_SAND;
        if (state.is(Blocks.GRAVEL)) return FlowPath.PALETTE_GRAVEL;
        if (state.is(Blocks.OBSIDIAN) || state.is(Blocks.CRYING_OBSIDIAN)) return FlowPath.PALETTE_OBSIDIAN;
        return FlowPath.PALETTE_STORM;
    }

    /** Also usable when playback is stopped, to restore private hands without advancing the flow. */
    void load(ServerLevel level) {
        require(!failed && !busy && (world==null || world==level) && level.getServer().isSameThread()
                && level==level.getServer().overworld() && !level.noSave,"整模物料账本不可用或正在交付");
        if (world!=null) return;
        world=level;
        file=new StageSupplyFile(level,stage);
        failed=true;
        var tag=file.open();
        if (tag!=null) read(tag);
        failed=false;
    }

    void setRingCapacity(int capacity) {
        require(capacity==0 || (capacity>=1 && capacity<=FlowPacket.LIMIT),"无效的环流容量上限");
        ringCapacity=capacity;
        if (world!=null && !failed && !busy) persist();
    }

    int ringCapacity() { return ringCapacity; }
    long time() { return clock; }
    long stored() { return reserve.size(); }
    long storedNatural() { return reserve.naturalCount(); }
    long storedDebris() { return reserve.debrisCount(); }
    long storedDebris(BlockState state) { return reserve.debrisCount(state); }
    long placed() { return placed; }
    int credited() { return ids.size(); }
    CarryRack.Parcel carrying(UUID player) { return failed ? null : hands.get(player); }
    boolean isProtectedFromSuction(BlockPos pos) {
        return world!=null && knockdownProtection.getOrDefault(pos,Long.MIN_VALUE)>world.getGameTime();
    }
    static boolean isEntityProtectedFromSuction(Entity entity,long gameTime) {
        return entity!=null && entity.getPersistentData().getLong(KNOCKDOWN_PROTECT_TAG)>gameTime;
    }
    String status() {
        return failed ? "整模物料暂停核账" : "实收 "+credited()+" 格 · 环流 "+flights.size()
                +" 格 · 手持 "+hands.size()+" 格 · 放回 "+placed+" 格 · "+reserve.status();
    }

    List<FlowPath.Unit> units() {
        if (failed) return List.of();
        if (motion==null) motion=flights.values().stream().map(Flight::unit).toList();
        return motion;
    }

    private void balance() {
        require(clock>=0 && placed>=0 && placed<=ids.size() && reserve.packed()==0
                && reserve.size()==(long)ids.size()-flights.size()-hands.size()-placed,
                "整模物料归属或数量不符");
    }

    private CompoundTag save() {
        balance();
        var tag=new CompoundTag();
        tag.putInt("Format",1);
        tag.putUUID("Stage",stage);
        tag.putLong("Clock",clock);
        tag.putLong("Placed",placed);
        if (ringCapacity>0) tag.putInt("RingCap",ringCapacity);
        tag.put("Spent",ids.save());
        tag.put("Reserve",reserve.save());
        tag.put("Carried",hands.save());
        var rows=new ListTag();
        for (var f : flights.values()) rows.add(f.save());
        tag.put("Flying",rows);
        return tag;
    }

    private void read(CompoundTag tag) {
        require(tag.getInt("Format")==1 && stage.equals(tag.getUUID("Stage")),"整模物料版本或归属不符");
        ids.load(file,tag.getCompound("Spent"));
        clock=tag.getLong("Clock");
        placed=tag.getLong("Placed");
        ringCapacity=tag.contains("RingCap",Tag.TAG_INT) ? tag.getInt("RingCap") : 0;
        require(ringCapacity>=0 && ringCapacity<=FlowPacket.LIMIT,"环流容量上限无效");
        reserve=StormReserve.read(tag.getCompound("Reserve"),stage);
        hands=CarryRack.read(tag);
        var held=tag.getList("Carried",Tag.TAG_COMPOUND);
        var rows=tag.getList("Flying",Tag.TAG_COMPOUND);
        require(held.size()<=MAX_HANDS && rows.size()<=FlowPacket.LIMIT,"整模在途物料超限");
        for (int i=0;i<held.size();i++) {
            var p=hands.get(held.getCompound(i).getUUID("Player"));
            require(ids.contains(p.id()) && StormLift.material(p.cargo().state()),"手持材料无来源");
        }
        for (int i=0;i<rows.size();i++) {
            var row=rows.getCompound(i);
            var id=row.getUUID("Id");
            var p=BlockPos.of(row.getLong("Source"));
            var start=new Vec3(row.getDouble("X"),row.getDouble("Y"),row.getDouble("Z"));
            short visual=row.contains("Visual",Tag.TAG_SHORT) ? row.getShort("Visual") : 0;
            long shredStart=row.contains("ShredStart",Tag.TAG_LONG) ? row.getLong("ShredStart") : -1L;
            boolean debris=row.getBoolean("Debris");
            require(FlowPath.validVisual(visual),"环流视觉元数据无效");
            boolean isShred=FlowPath.visualPhase(visual)==FlowPath.PHASE_OVERCAP_SHRED;
            require(isShred==(shredStart>=0),"环流超限销毁标记不匹配");
            var unit=new FlowPath.Unit(id,row.getLong("Born"),Vec3.atCenterOf(p),start,
                    row.contains("Peel")?FlowPath.Peel.unpack(row.getByte("Peel")):null,visual);
            var cargo=BlockCargo.read(row.getCompound("Cargo"));
            require(ids.contains(id) && !hands.contains(id) && unit.born()<=clock
                    && (!isShred || (unit.born()<=shredStart && shredStart<=clock))
                    && near(unit.source(),start) && StormLift.material(cargo.state())
                    && flights.putIfAbsent(id,new Flight(unit,p,cargo,shredStart,debris))==null,"环流材料无来源、重复或越界");
        }
        require(save().equals(tag),"整模物料记录损坏或不完整");
    }

    private void persist() {
        // A failed readback may mean either version reached disk. Drop no receipt, retry no placement.
        failed=true;
        file.commit(save());
        failed=false;
    }

    private static boolean near(Vec3 source,Vec3 start) {
        return source.distanceToSqr(start)<=MAX_DISTANCE*MAX_DISTANCE;
    }

    private void anchor(Vec3 point,double lane) {
        require(FlowPath.valid(point) && FlowPath.valid(lane),"整模环流中心或半径无效");
        center=point;
        radius=lane;
    }

    private static boolean same(TendrilCut.Receipt a,TendrilCut.Receipt b) {
        return a.id().equals(b.id()) && a.source().equals(b.source()) && a.group()==b.group()
                && Objects.equals(a.peel(),b.peel()) && a.operator().equals(b.operator()) && a.cargo().save().equals(b.cargo().save());
    }

    /** False leaves an unmatched or back-pressured receipt with its original owner. */
    boolean receive(ServerLevel level,TendrilCut.Receipt receipt,Vec3 point,double lane) {
        load(level);
        if (receipt==null) return false;
        return accept(receipt,point,lane);
    }

    /** Returns true only if a real outstanding debit has just been acknowledged. */
    boolean recover(ServerLevel level,Vec3 point,double lane) {
        load(level);
        return accept(null,point,lane);
    }

    private boolean accept(TendrilCut.Receipt expected,Vec3 point,double lane) {
        busy=true;
        try {
            var held=new TendrilJournal(world,stage).pending();
            if (held==null || expected!=null && !same(held,expected)) return false;
            anchor(point,lane);
            var cut=new TendrilCut(stage);
            if (ids.contains(held.id())) {
                // Commit succeeded but ack was interrupted. The original source may since have
                // unloaded or been rebuilt. Do not require or spend a second block there.
                file.current();
                return cut.ack(world,held.id());
            }
            var source=Vec3.atCenterOf(held.source());
            if (!near(source,point) || ids.full() || !TendrilTrace.loaded(world,held.source())) return false;
            if (flights.size()>=FlowPacket.LIMIT) {
                if (ringCapacity>0 && !hasShredding() && evictOldestOrbit()) persist();
                return false;
            }
            var checked=cut.pending(world);
            require(checked!=null && same(held,checked),"触手交付收据已变化");
            short visual=FlowPath.packVisual(FlowPath.PHASE_ORBIT,paletteFor(held.cargo().state()),0);
            var unit=new FlowPath.Unit(held.id(),clock,source,point,held.peel(),visual);
            failed=true;
            ids.add(file,held.id());
            flights.put(held.id(),new Flight(unit,held.source(),held.cargo()));
            motion=null;
            persist();
            require(cut.ack(world,held.id()),"整模已入账，触手收据待确认");
            return true;
        } finally { busy=false; }
    }

    /** Transition an active flight's visual phase (preserving material palette and conservation). */
    boolean transitionPhase(UUID id,int newPhase) {
        var f=flights.get(id);
        if (f==null || failed || newPhase<0 || newPhase>FlowPath.PHASE_MAX) return false;
        int palette=FlowPath.visualPalette(f.unit.visual());
        int bias=FlowPath.visualCorruptionBias(f.unit.visual());
        short nextVis=FlowPath.packVisual(newPhase,palette,bias);
        long shred=newPhase==FlowPath.PHASE_OVERCAP_SHRED ? clock : -1L;
        boolean debris=f.debris || newPhase==FlowPath.PHASE_DEBRIS_EJECT;
        var updated=new FlowPath.Unit(f.unit.id(),f.unit.born(),f.unit.source(),f.unit.origin(),f.unit.peel(),nextVis);
        flights.put(id,new Flight(updated,f.source,f.cargo,shred,debris));
        motion=null;
        if (world!=null) persist();
        return true;
    }

    private static boolean isDebrisBucket(Flight f) {
        return f.debris || f.cargo.state().is(ShellBlocks.STORM.get())
                || FlowPath.visualPhase(f.unit.visual())==FlowPath.PHASE_DEBRIS_EJECT;
    }

    private boolean hasShredding() {
        for (var f : flights.values()) if (f.shredStart>=0) return true;
        return false;
    }

    private boolean evictOldestOrbit() {
        for (var entry : flights.entrySet()) {
            var f=entry.getValue();
            if (f.shredStart>=0 || FlowPath.visualPhase(f.unit.visual())!=FlowPath.PHASE_ORBIT) continue;
            int palette=FlowPath.visualPalette(f.unit.visual());
            int bias=FlowPath.visualCorruptionBias(f.unit.visual());
            short shredVis=FlowPath.packVisual(FlowPath.PHASE_OVERCAP_SHRED,palette,bias);
            var updated=new FlowPath.Unit(f.unit.id(),f.unit.born(),f.unit.source(),f.unit.origin(),f.unit.peel(),shredVis);
            flights.put(entry.getKey(),new Flight(updated,f.source,f.cargo,clock,f.debris));
            motion=null;
            return true;
        }
        return false;
    }

    /** Call once per accepted server frame. Neither wall time nor unloaded time earns a delivery. */
    void tick(ServerLevel level,Vec3 point,double lane) {
        load(level);
        anchor(point,lane);
        long now=level.getGameTime();
        if (lastTick==now) return;
        lastTick=now;
        if (!knockdownProtection.isEmpty()) knockdownProtection.values().removeIf(until -> until<=now);
        if (flights.isEmpty()) return;
        clock=Math.incrementExact(clock);
        boolean changed=false;
        if (ringCapacity==0) {
            var iterator=flights.values().iterator();
            while (iterator.hasNext()) {
                var f=iterator.next();
                if (clock-f.unit.born()<FlowPath.ingress(f.unit,center,radius)+CIRCULATE) continue;
                failed=true;
                reserve.add(f.cargo.state(),1);
                iterator.remove();
                motion=null;
                changed=true;
            }
        } else {
            // 1. Finalize OVERCAP_SHRED flights into dual-bucket StormReserve (NATURAL_SURPLUS vs COOLED_DEBRIS).
            var iterator=flights.values().iterator();
            while (iterator.hasNext()) {
                var f=iterator.next();
                if (f.shredStart<0 || clock-f.shredStart<OVERCAP_SHRED_TICKS) continue;
                failed=true;
                if (isDebrisBucket(f)) reserve.addDebris(f.cargo.state(),1);
                else reserve.add(f.cargo.state(),1);
                iterator.remove();
                motion=null;
                changed=true;
            }
            // 2. Evict oldest non-shredding ORBIT units when active count exceeds ringCapacity (N_max).
            int activeNonShred=0;
            for (var f : flights.values()) if (f.shredStart<0) activeNonShred++;
            while (activeNonShred>ringCapacity && evictOldestOrbit()) {
                changed=true;
                activeNonShred--;
            }
        }
        if (changed || clock%CHECKPOINT==0) persist();
    }

    /**
     * ADR 012 KNOCKDOWN_FALL: knock down one orbiting/in-flight unit on hit, inheriting 100%
     * tangential velocity, materializing on demand with 3-5s (60-100t) anti-re-suction protection.
     */
    private KnockdownResult knockdownNoPersist(ServerLevel level,UUID id,int protectTicks,List<Entity> spawnedOut) {
        var f=flights.get(id);
        if (f==null || f.unit.born()>clock
                || FlowPath.visualPhase(f.unit.visual())==FlowPath.PHASE_OVERCAP_SHRED) return null;
        var pos=FlowPath.position(f.unit,center,radius,clock);
        var prev=FlowPath.position(f.unit,center,radius,Math.max(0,clock-1));
        var vel=pos.subtract(prev);
        var state=f.cargo.state();
        boolean stormBlock=state.is(ShellBlocks.STORM.get());
        var dropPos=BlockPos.containing(pos);
        if (!level.isPositionEntityTicking(dropPos) || !level.getWorldBorder().isWithinBounds(dropPos)) return null;
        long protectUntil=level.getGameTime()+protectTicks;

        Entity spawnedEntity;
        boolean spawned;
        if (level.getBlockState(dropPos).isAir()) {
            var falling=FallingBlockEntity.fall(level,dropPos,state);
            falling.setPos(pos.x,pos.y,pos.z);
            falling.setDeltaMovement(vel);
            falling.dropItem=true;
            falling.getPersistentData().putLong(KNOCKDOWN_PROTECT_TAG,protectUntil);
            spawnedEntity=falling;
            spawned=!falling.isRemoved() && level.getEntity(falling.getId())==falling;
        } else {
            var item=new ItemEntity(level,pos.x,pos.y,pos.z,new ItemStack(state.getBlock()));
            item.setDeltaMovement(vel);
            item.getPersistentData().putLong(KNOCKDOWN_PROTECT_TAG,protectUntil);
            spawnedEntity=item;
            spawned=level.addFreshEntity(item) && !item.isRemoved();
        }
        if (!spawned) return null;

        flights.remove(id);
        placed++;
        motion=null;
        knockdownProtection.put(dropPos,protectUntil);
        spawnedOut.add(spawnedEntity);
        return new KnockdownResult(id,pos,vel,state,stormBlock,protectUntil,true);
    }

    KnockdownResult knockdown(ServerLevel level,UUID id,int protectTicks) {
        load(level);
        require(center!=null && protectTicks>=KNOCKDOWN_PROTECT_MIN_TICKS
                && protectTicks<=KNOCKDOWN_PROTECT_MAX_TICKS,"击落保护时长或锚点无效");
        if (failed || busy || level.noSave) return null;
        busy=true;
        var spawned=new ArrayList<Entity>(1);
        try {
            var res=knockdownNoPersist(level,id,protectTicks,spawned);
            if (res==null) return null;
            try {
                persist();
            } catch (RuntimeException ex) {
                for (var e : spawned) e.discard();
                throw ex;
            }
            return res;
        } finally { busy=false; }
    }

    /** ADR 012 TNT/explosion shockwave knockdown for all ring flights within blastRadius (single persist). */
    List<KnockdownResult> knockdownExplosion(ServerLevel level,Vec3 blastCenter,double blastRadius,int protectTicks) {
        load(level);
        if (failed || busy || level.noSave || center==null || blastRadius<=0 || flights.isEmpty()) return List.of();
        require(protectTicks>=KNOCKDOWN_PROTECT_MIN_TICKS
                && protectTicks<=KNOCKDOWN_PROTECT_MAX_TICKS,"击落保护时长无效");
        double rSq=blastRadius*blastRadius;
        var targets=new ArrayList<UUID>();
        for (var entry : flights.entrySet()) {
            var u=entry.getValue().unit;
            if (u.born()>clock || FlowPath.visualPhase(u.visual())==FlowPath.PHASE_OVERCAP_SHRED) continue;
            var pos=FlowPath.position(u,center,radius,clock);
            if (pos.distanceToSqr(blastCenter)<=rSq) targets.add(entry.getKey());
        }
        if (targets.isEmpty()) return List.of();
        busy=true;
        var results=new ArrayList<KnockdownResult>(targets.size());
        var spawned=new ArrayList<Entity>(targets.size());
        try {
            for (var id : targets) {
                var res=knockdownNoPersist(level,id,protectTicks,spawned);
                if (res!=null) results.add(res);
            }
            if (results.isEmpty()) return List.of();
            try {
                persist();
            } catch (RuntimeException ex) {
                for (var e : spawned) e.discard();
                throw ex;
            }
            return results;
        } finally { busy=false; }
    }

    /** Server-authoritative melee knockdown (ADR 012): allows survival/creative/tools, validates reach & sight. */
    KnockdownResult tryMeleeKnockdown(ServerPlayer player,UUID unitId,int protectTicks,BiPredicate<Vec3,Vec3> visible) {
        var level=player.serverLevel();
        load(level);
        if (failed || busy || level.noSave || center==null || flights.isEmpty() || unitId==null) return null;
        if (!level.getServer().isSameThread() || player.isSpectator() || !player.isAlive()
                || player.isRemoved() || player.hasDisconnected() || !player.mayBuild()) return null;
        var eye=player.getEyePosition();
        double reach=Math.min(32.0,Math.max(player.blockInteractionRange(),player.entityInteractionRange()));
        var end=eye.add(player.getViewVector(1.0F).scale(reach));
        var activeUnits=units();
        FlowPath.Hit hit=null;
        for (int lag=0; lag<=2; lag++) {
            long sampleTick=clock-lag;
            if (sampleTick<0) break;
            var candidate=FlowPath.pick(activeUnits,center,radius,sampleTick,eye,end);
            if (candidate!=null && unitId.equals(candidate.id())) {
                hit=candidate;
                break;
            }
        }
        if (hit==null) return null;
        var p=BlockPos.containing(hit.center());
        var line=new AABB(eye,hit.point()).minmax(new AABB(p)).inflate(.001);
        for (int x=(int)Math.floor(line.minX)>>4; x<=(int)Math.floor(line.maxX)>>4; x++)
            for (int z=(int)Math.floor(line.minZ)>>4; z<=(int)Math.floor(line.maxZ)>>4; z++)
                if (level.getChunkSource().getChunkNow(x,z)==null) return null;
        if (!level.isPositionEntityTicking(p) || !level.getWorldBorder().isWithinBounds(p)
                || !level.mayInteract(player,p)
                || player.blockActionRestricted(level,p,player.gameMode.getGameModeForPlayer())
                || TendrilTrace.occupied(level,new AABB(eye,hit.point()).inflate(1e-5))
                || !Aim.clear(player,eye,hit.point(),true)
                || (visible!=null && !visible.test(eye,hit.point()))) return null;
        return knockdown(level,hit.id(),protectTicks);
    }

    /** O(1) zero-allocation fast-path when ring is empty; sweeps live projectiles against orbiting ring flights (ADR 012). */
    int sweepProjectiles(ServerLevel level,int protectTicks) {
        if (flights.isEmpty() || center==null || failed || busy || level.noSave) return 0;
        double extent=Math.max(64.0,1.4*radius+8.0);
        double height=Math.max(64.0,30.0*FlowPath.thickness(radius));
        var bounds=new AABB(center.x-extent,center.y-height,center.z-extent,
                center.x+extent,center.y+height,center.z+extent);
        var projectiles=level.getEntitiesOfClass(Projectile.class,bounds,
                p -> p.isAlive() && !p.isRemoved() && !p.onGround() && p.tickCount>0);
        if (projectiles.isEmpty()) return 0;
        int knocked=0;
        var spawned=new ArrayList<Entity>();
        var bounced=new ArrayList<Projectile>();
        var discarded=new ArrayList<Projectile>();
        for (var proj : projectiles) {
            if (flights.isEmpty()) break;
            var vel=proj.getDeltaMovement();
            if (vel.lengthSqr()<1e-6) continue;
            var to=proj.position();
            var from=new Vec3(proj.xo,proj.yo,proj.zo);
            if (from.distanceToSqr(to)>256.0) from=to.subtract(vel);
            if (from.distanceToSqr(to)<1e-6) continue;
            var hit=FlowPath.pick(units(),center,radius,clock,from,to);
            if (hit==null) continue;
            var blockHit=level.clip(new ClipContext(from,hit.point(),
                    ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,proj));
            if (blockHit.getType()!=HitResult.Type.MISS) continue;
            if (knockdownNoPersist(level,hit.id(),protectTicks,spawned)!=null) {
                knocked++;
                if (proj instanceof ThrownTrident) bounced.add(proj); else discarded.add(proj);
            }
        }
        if (knocked>0) {
            try { persist(level); }
            catch (RuntimeException e) { for (var en:spawned) en.discard(); throw e; }
            for (var p:bounced) p.setDeltaMovement(p.getDeltaMovement().scale(-0.2));
            for (var p:discarded) p.discard();
        }
        return knocked;
    }

    /** Immutable ray result only. Pickability includes live world, entity and Sable obstruction. */
    FlowPath.Hit pick(ServerPlayer player) {
        if (failed || center==null || player.serverLevel()!=world || !world.getServer().isSameThread()
                || !CarryRack.available(player) || hands.get(player.getUUID())!=null) return null;
        var eye=player.getEyePosition();
        var end=eye.add(player.getViewVector(1).scale(Math.min(32,player.blockInteractionRange())));
        var hit=FlowPath.pick(units(),center,radius,clock,eye,end);
        if (hit==null) return null;
        var p=BlockPos.containing(hit.center());
        var line=new AABB(eye,hit.point()).minmax(new AABB(p)).inflate(.001);
        for (int x=(int)Math.floor(line.minX)>>4;x<=(int)Math.floor(line.maxX)>>4;x++)
            for (int z=(int)Math.floor(line.minZ)>>4;z<=(int)Math.floor(line.maxZ)>>4;z++)
                if (world.getChunkSource().getChunkNow(x,z)==null) return null;
        if (!world.isPositionEntityTicking(p) || !world.getWorldBorder().isWithinBounds(p)
                || !world.mayInteract(player,p) || player.blockActionRestricted(world,p,player.gameMode.getGameModeForPlayer())
                || TendrilTrace.occupied(world,new AABB(eye,hit.point()).inflate(1e-5))
                || !Aim.clear(player,eye,hit.point(),true)) return null;
        return hit;
    }

    boolean intercept(ServerPlayer player,UUID id,Predicate<FlowPath.Hit> visible) {
        load(player.serverLevel());
        if (hands.size()>=MAX_HANDS || !flights.containsKey(id)) return false;
        busy=true;
        try {
            var hit=pick(player);
            if (hit==null || !hit.id().equals(id) || !visible.test(hit) || !hit.equals(pick(player))) return false;
            var f=flights.get(id);
            hands.take(player,id,f.cargo,f.source);
            flights.remove(id);
            motion=null;
            persist();
            return true;
        } finally { busy=false; }
    }

    boolean place(ServerPlayer player,UUID id,BlockHitResult exact,Predicate<BlockPos> clear) {
        load(player.serverLevel());
        busy=true;
        try {
            return hands.place(player,id,exact,clear,() -> {
                if (hands.get(player.getUUID())==null) placed++;
                persist();
            });
        } finally { busy=false; }
    }
}
