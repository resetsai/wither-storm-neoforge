package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import java.util.HashMap;
import java.util.ArrayList;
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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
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
    private static final int CHECKPOINT=100, MAX_HANDS=1024, MAX_DISTANCE=8192, CENTER_HISTORY=16;

    record KnockdownResult(UUID id,Vec3 position,Vec3 tangentialVelocity,BlockState state,
                           boolean isStormBlock,long protectUntilTick,boolean entitySpawned) {}

    record Flight(FlowPath.Unit unit,BlockPos source,BlockCargo cargo,long shredStart,boolean debris) {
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
    // Intentionally transient (non-persistent): short 3-5s gameTime anti-re-suction window cleared on StageSupply/world reload (falling-block NBT tag expires independently via gameTime).
    private final Map<BlockPos,Long> knockdownProtection=new HashMap<>();
    private final Vec3[] centerHistory=new Vec3[CENTER_HISTORY];
    private int historyHead,historyCount;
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
        require(world==null || !world.noSave,"世界停止保存期间暂停修改环容");
        require(world==null || (!failed && !busy),"整模物料账本不可用或正在交付");
        if (ringCapacity==capacity) return;
        int previous=ringCapacity;
        ringCapacity=capacity;
        if (world!=null) {
            try {
                persist();
            } catch (StageSupplyFile.PreCommitException ex) {
                ringCapacity=previous;
                clearFailedAfterRollback();
                throw ex;
            }
        }
    }

    int ringCapacity() { return ringCapacity; }
    long time() { return clock; }
    long stored() { return reserve.size(); }
    long storedNatural() { return reserve.naturalCount(); }
    long storedDebris() { return reserve.debrisCount(); }
    long storedDebris(BlockState state) { return reserve.debrisCount(state); }
    long placed() { return failed ? 0L : placed; }
    int credited() { return ids.size(); }
    CarryRack.Parcel carrying(UUID player) { return failed ? null : hands.get(player); }
    boolean isProtectedFromSuction(BlockPos pos) {
        return !failed && world!=null && knockdownProtection.getOrDefault(pos,Long.MIN_VALUE)>world.getGameTime();
    }
    void protectBlock(ServerLevel level,BlockPos pos,long protectUntil) {
        if (failed || level==null || pos==null) return;
        long now=level.getGameTime();
        if (protectUntil<=now) return;
        if (knockdownProtection.size()>64) knockdownProtection.values().removeIf(until -> until<=now);
        knockdownProtection.merge(pos.immutable(),protectUntil,Math::max);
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

    // Package-private accessors for RingKnockdown helper
    boolean isFailed() { return failed; }
    boolean isBusy() { return busy; }
    boolean isNoSave() { return world!=null && world.noSave; }
    void setBusy(boolean value) { busy=value; }
    void clearFailedAfterRollback() { failed=false; }
    Vec3 center() { return center; }
    double radius() { return radius; }
    LinkedHashMap<UUID,Flight> flightsMap() { return flights; }
    Map<BlockPos,Long> protectionMap() { return knockdownProtection; }
    void incrementPlaced() { placed++; }
    void decrementPlaced() { placed--; }
    void invalidateMotion() { motion=null; }

    Vec3 laggedCenter(int stepsBack) {
        if (historyCount==0) return center;
        int clamped=Math.clamp(stepsBack,0,historyCount-1);
        int idx=Math.floorMod(historyHead-1-clamped,CENTER_HISTORY);
        return centerHistory[idx]!=null ? centerHistory[idx] : center;
    }

    private void recordCenter(Vec3 point) {
        centerHistory[historyHead]=point;
        historyHead=(historyHead+1)%CENTER_HISTORY;
        if (historyCount<CENTER_HISTORY) historyCount++;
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

    void persist() {
        // A failed readback may mean either version reached disk. Drop no receipt, retry no placement.
        failed=true;
        final CompoundTag tag;
        try {
            tag=save();
        } catch (RuntimeException ex) {
            throw new StageSupplyFile.PreCommitException(ex.getMessage(),ex);
        }
        file.commit(tag);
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
                if (ringCapacity>0 && !hasShredding()) {
                    var prior=evictOldestOrbitWithPrior();
                    if (prior!=null) {
                        try {
                            persist();
                        } catch (StageSupplyFile.PreCommitException ex) {
                            flights.put(prior.unit.id(),prior);
                            motion=null;
                            clearFailedAfterRollback();
                            throw ex;
                        }
                    }
                }
                return false;
            }
            var checked=cut.pending(world);
            require(checked!=null && same(held,checked),"触手交付收据已变化");
            short visual=FlowPath.packVisual(FlowPath.PHASE_ORBIT,paletteFor(held.cargo().state()),0);
            var unit=new FlowPath.Unit(held.id(),clock,source,point,held.peel(),visual);
            failed=true;
            var priorEvicted=ringCapacity>0 && activeNonShredCount()>=ringCapacity
                    ? evictOldestOrbitWithPrior() : null;
            var idMark=ids.checkpoint();
            boolean idAdded=false;
            try {
                ids.add(file,held.id());
                idAdded=true;
                flights.put(held.id(),new Flight(unit,held.source(),held.cargo()));
                motion=null;
                persist();
            } catch (StageSupplyFile.PreCommitException ex) {
                flights.remove(held.id());
                if (idAdded) ids.rollback(file,idMark,held.id());
                if (priorEvicted!=null) flights.put(priorEvicted.unit.id(),priorEvicted);
                motion=null;
                clearFailedAfterRollback();
                throw ex;
            }
            require(cut.ack(world,held.id()),"整模已入账，触手收据待确认");
            return true;
        } finally { busy=false; }
    }

    /** Transition an active flight's visual phase (preserving material palette and conservation). */
    boolean transitionPhase(UUID id,int newPhase) {
        if (failed || busy || (world!=null && world.noSave) || newPhase<0 || newPhase>FlowPath.PHASE_MAX) return false;
        var f=flights.get(id);
        if (f==null) return false;
        busy=true;
        try {
            int palette=FlowPath.visualPalette(f.unit.visual());
            int bias=FlowPath.visualCorruptionBias(f.unit.visual());
            short nextVis=FlowPath.packVisual(newPhase,palette,bias);
            long shred=newPhase==FlowPath.PHASE_OVERCAP_SHRED ? clock : -1L;
            boolean debris=f.debris || newPhase==FlowPath.PHASE_DEBRIS_EJECT;
            var updated=new FlowPath.Unit(f.unit.id(),f.unit.born(),f.unit.source(),f.unit.origin(),f.unit.peel(),nextVis);
            flights.put(id,new Flight(updated,f.source,f.cargo,shred,debris));
            motion=null;
            if (world!=null) {
                try {
                    persist();
                } catch (StageSupplyFile.PreCommitException ex) {
                    flights.put(id,f);
                    motion=null;
                    clearFailedAfterRollback();
                    throw ex;
                }
            }
            return true;
        } finally { busy=false; }
    }

    /** Shorten remaining Peel hold on aborted lifts so already-debited blocks detach smoothly without hanging. */
    boolean releasePeel(List<UUID> abortedIds) {
        if (failed || busy || abortedIds.isEmpty() || (world!=null && world.noSave)) return false;
        busy=true;
        try {
            var prior=new java.util.HashMap<UUID,Flight>();
            for (var id : abortedIds) {
                var f=flights.get(id);
                if (f==null || f.unit.peel()==null) continue;
                int oldDelay=f.unit.peel().delay();
                int nextDelay=(int)Math.clamp(clock-f.unit.born(),0,oldDelay);
                if (nextDelay==oldDelay) continue;
                prior.putIfAbsent(id,f);
                var peel=new FlowPath.Peel(f.unit.peel().face(),nextDelay);
                var unit=new FlowPath.Unit(f.unit.id(),f.unit.born(),f.unit.source(),f.unit.origin(),peel,f.unit.visual());
                flights.put(id,new Flight(unit,f.source,f.cargo,f.shredStart,f.debris));
            }
            if (!prior.isEmpty()) {
                motion=null;
                if (world!=null) {
                    try {
                        persist();
                    } catch (StageSupplyFile.PreCommitException ex) {
                        flights.putAll(prior);
                        motion=null;
                        clearFailedAfterRollback();
                        throw ex;
                    }
                }
            }
            return true;
        } finally { busy=false; }
    }

    private static boolean isDebrisBucket(Flight f) {
        return f.debris || f.cargo.state().is(ShellBlocks.STORM.get())
                || FlowPath.visualPhase(f.unit.visual())==FlowPath.PHASE_DEBRIS_EJECT;
    }

    int activeNonShredCount() {
        int active=0;
        for (var f : flights.values()) if (f.shredStart<0) active++;
        return active;
    }

    private boolean hasShredding() {
        for (var f : flights.values()) if (f.shredStart>=0) return true;
        return false;
    }

    private Flight evictOldestOrbitWithPrior() {
        for (var entry : flights.entrySet()) {
            var f=entry.getValue();
            if (f.shredStart>=0 || FlowPath.visualPhase(f.unit.visual())!=FlowPath.PHASE_ORBIT) continue;
            int palette=FlowPath.visualPalette(f.unit.visual());
            int bias=FlowPath.visualCorruptionBias(f.unit.visual());
            short shredVis=FlowPath.packVisual(FlowPath.PHASE_OVERCAP_SHRED,palette,bias);
            var updated=new FlowPath.Unit(f.unit.id(),f.unit.born(),f.unit.source(),f.unit.origin(),f.unit.peel(),shredVis);
            flights.put(entry.getKey(),new Flight(updated,f.source,f.cargo,clock,f.debris));
            motion=null;
            return f;
        }
        return null;
    }


    /** Call once per accepted server frame. Neither wall time nor unloaded time earns a delivery. */
    void tick(ServerLevel level,Vec3 point,double lane) {
        load(level);
        anchor(point,lane);
        long now=level.getGameTime();
        if (lastTick==now) return;
        lastTick=now;
        recordCenter(point);
        if (!knockdownProtection.isEmpty()) knockdownProtection.values().removeIf(until -> until<=now);
        if (flights.isEmpty()) return;
        long prevClock=clock;
        clock=Math.incrementExact(clock);
        boolean changed=false;
        LinkedHashMap<UUID,Flight> prevFlights=null;
        ArrayList<Flight> retired=null;
        if (ringCapacity==0) {
            var iterator=flights.values().iterator();
            while (iterator.hasNext()) {
                var f=iterator.next();
                if (f.shredStart>=0) {
                    if (clock-f.shredStart<OVERCAP_SHRED_TICKS) continue;
                } else {
                    if (clock-f.unit.born()<FlowPath.ingress(f.unit,center,radius)+CIRCULATE) continue;
                }
                if (prevFlights==null) prevFlights=new LinkedHashMap<>(flights);
                if (retired==null) retired=new ArrayList<>();
                failed=true;
                if (isDebrisBucket(f)) reserve.addDebris(f.cargo.state(),1);
                else reserve.add(f.cargo.state(),1);
                retired.add(f);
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
                if (prevFlights==null) prevFlights=new LinkedHashMap<>(flights);
                if (retired==null) retired=new ArrayList<>();
                failed=true;
                if (isDebrisBucket(f)) reserve.addDebris(f.cargo.state(),1);
                else reserve.add(f.cargo.state(),1);
                retired.add(f);
                iterator.remove();
                motion=null;
                changed=true;
            }
            // 2. Evict oldest non-shredding ORBIT units when active count exceeds ringCapacity (N_max).
            int activeNonShred=activeNonShredCount();
            if (activeNonShred>ringCapacity) {
                for (var entry : flights.entrySet()) {
                    if (activeNonShred<=ringCapacity) break;
                    var f=entry.getValue();
                    if (f.shredStart>=0 || FlowPath.visualPhase(f.unit.visual())!=FlowPath.PHASE_ORBIT) continue;
                    if (prevFlights==null) prevFlights=new LinkedHashMap<>(flights);
                    int palette=FlowPath.visualPalette(f.unit.visual());
                    int bias=FlowPath.visualCorruptionBias(f.unit.visual());
                    short shredVis=FlowPath.packVisual(FlowPath.PHASE_OVERCAP_SHRED,palette,bias);
                    var updated=new FlowPath.Unit(f.unit.id(),f.unit.born(),f.unit.source(),f.unit.origin(),f.unit.peel(),shredVis);
                    entry.setValue(new Flight(updated,f.source,f.cargo,clock,f.debris));
                    motion=null;
                    changed=true;
                    activeNonShred--;
                }
            }
        }
        if (changed || clock%CHECKPOINT==0) {
            try {
                persist();
            } catch (StageSupplyFile.PreCommitException ex) {
                clock=prevClock;
                if (retired!=null) {
                    for (var f : retired) reserve.rollbackUnit(f.cargo.state(),isDebrisBucket(f));
                }
                if (prevFlights!=null) {
                    flights.clear();
                    flights.putAll(prevFlights);
                }
                motion=null;
                clearFailedAfterRollback();
                throw ex;
            }
        }
    }

    KnockdownResult knockdown(ServerLevel level,UUID id,int protectTicks) {
        return RingKnockdown.knockdown(this,level,id,protectTicks);
    }

    List<KnockdownResult> knockdownExplosion(ServerLevel level,Vec3 blastCenter,double blastRadius,int protectTicks) {
        return RingKnockdown.knockdownExplosion(this,level,blastCenter,blastRadius,protectTicks);
    }

    KnockdownResult tryMeleeKnockdown(ServerPlayer player,UUID unitId,int protectTicks,BiPredicate<Vec3,Vec3> visible) {
        return RingKnockdown.tryMeleeKnockdown(this,player,unitId,protectTicks,visible);
    }

    int sweepProjectiles(ServerLevel level,int protectTicks) {
        return RingKnockdown.sweepProjectiles(this,level,protectTicks);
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
