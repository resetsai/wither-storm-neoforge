package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** One server-side owner for the stage. No entities, world tickets or material in a motion packet. */
final class StageSupply {
    static final int N_MAX=256, SHRINK=8;
    static int shrink() { return RingTune.shrinkTicks(); }
    private static final int CHECKPOINT=100, MAX_HANDS=1024, MAX_DISTANCE=8192;
    enum Origin { ATTRACTED, DEBRIS }
    enum Phase { ORBIT, EVICTING, REPAIRING }

    record Flight(FlowPath.Unit unit,BlockPos source,BlockCargo cargo,Origin origin,Phase phase,long evictAt) {
        Flight(FlowPath.Unit unit,BlockPos source,BlockCargo cargo,Origin origin) {
            this(unit,source,cargo,origin,Phase.ORBIT,0);
        }

        Flight evicting(long at) { return new Flight(unit,source,cargo,origin,Phase.EVICTING,at); }
        Flight repairing(long at) { return new Flight(unit,source,cargo,origin,Phase.REPAIRING,at); }
        Flight orbit() { return new Flight(unit,source,cargo,origin,Phase.ORBIT,0); }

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
            row.putByte("Origin",(byte)origin.ordinal());
            row.putByte("Phase",(byte)phase.ordinal());
            if (phase==Phase.EVICTING || phase==Phase.REPAIRING) row.putLong("EvictAt",evictAt);
            return row;
        }
    }

    private static final List<StageSupply> LOADED=new ArrayList<>();
    private final UUID stage;
    private final StageSupplyIds ids;
    private final LinkedHashMap<UUID,Flight> flights=new LinkedHashMap<>();
    private final LinkedHashMap<UUID,Drop> drops=new LinkedHashMap<>();
    private List<FlowPath.Unit> motion;
    private CarryRack hands=new CarryRack();
    private StormReserve reserve=new StormReserve();
    private ServerLevel world;
    private StageSupplyFile file;
    private boolean busy,failed;
    private long clock,placed,repaired,falling,lastTick=Long.MIN_VALUE;
    private int nMax=RingTune.nMax();
    private int flightCap=FlowPacket.LIMIT;
    private Vec3 center;
    private double radius;
    private final LinkedHashMap<UUID,Long> swung=new LinkedHashMap<>();

    StageSupply(UUID stage) {
        this.stage=Objects.requireNonNull(stage);
        ids=new StageSupplyIds(stage);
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
        if (!LOADED.contains(this)) LOADED.add(this);
        for (var drop : List.copyOf(drops.values())) recoverFall(drop);
    }

    /** Persist the mixin-observed place or drop before the next supply tick. */
    static void recordFall(ServerLevel world,UUID stage,UUID fall,BlockPos pos) {
        if (world==null || stage==null || fall==null || pos==null) return;
        boolean found=false;
        for (var supply : List.copyOf(LOADED)) {
            if (supply.world==world && stage.equals(supply.stage) && supply.noteOutcome(fall,pos)) found=true;
        }
        if (found) return;
        var supply=new StageSupply(stage);
        supply.load(world);
        supply.noteOutcome(fall,pos);
    }

    private boolean noteOutcome(UUID fall,BlockPos pos) {
        var drop=drops.get(fall);
        if (drop==null || failed) return false;
        if (drop.outcome==null) {
            drops.put(fall,drop.withOutcome(pos));
            persist();
        }
        return true;
    }

    long time() { return clock; }
    long stored() { return reserve.size(); }
    long placed() { return placed; }
    long repaired() { return repaired; }
    long falling() { return falling; }
    int credited() { return ids.size(); }
    int nMax() { return nMax; }
    CarryRack.Parcel carrying(UUID player) { return failed ? null : hands.get(player); }
    Origin origin(UUID id) {
        var flight=flights.get(id);
        return flight==null?null:flight.origin;
    }
    Phase phase(UUID id) {
        var flight=flights.get(id);
        return flight==null?null:flight.phase;
    }
    String status() {
        return failed ? "整模物料暂停核账" : "实收 "+credited()+" 格 · 环流 "+flights.size()
                +" 格 · 手持 "+hands.size()+" 格 · 修补 "+repaired+" 格 · 放回 "+placed+" 格 · "+reserve.status();
    }

    List<FlowPath.Unit> units() {
        if (failed) return List.of();
        if (motion==null) motion=flights.values().stream().map(this::shown).toList();
        return motion;
    }

    private FlowPath.Unit shown(Flight flight) {
        return flight.unit().withLook(RingDisk.look(flight.origin().ordinal(),flight.phase().ordinal()));
    }

    /** Fixture-only capacity. Production keeps the default until a later measured lock. */
    void limit(int next) {
        require(next>=1 && next<FlowPacket.LIMIT,"环流上限无效");
        nMax=next;
        if (world!=null) persist();
    }

    /** Fixture-only hard ring cap. Production stays at {@link FlowPacket#LIMIT}. */
    void flightCap(int next) {
        require(next>=1 && next<=FlowPacket.LIMIT,"环流硬上限无效");
        flightCap=next;
    }

    private void balance() {
        require(clock>=0 && placed>=0 && repaired>=0 && falling>=0 && nMax>=1 && nMax<FlowPacket.LIMIT
                && placed+repaired+falling<=ids.size() && reserve.packed()==0
                && falling==drops.size()
                && reserve.size()==(long)ids.size()-flights.size()-hands.size()-placed-repaired-falling,
                "整模物料归属或数量不符");
        for (var id : drops.keySet())
            require(ids.contains(id) && !flights.containsKey(id) && !hands.contains(id),"下坠材料仍被环流或手持占用");
    }

    private CompoundTag save() {
        balance();
        var tag=new CompoundTag();
        tag.putInt("Format",3);
        tag.putUUID("Stage",stage);
        tag.putLong("Clock",clock);
        tag.putLong("Placed",placed);
        tag.putLong("Repaired",repaired);
        tag.putLong("Falling",falling);
        tag.putInt("NMax",nMax);
        tag.put("Spent",ids.save());
        tag.put("Reserve",reserve.save());
        tag.put("Carried",hands.save());
        var rows=new ListTag();
        for (var f : flights.values()) rows.add(f.save());
        tag.put("Flying",rows);
        var fallingRows=new ListTag();
        for (var drop : drops.values()) fallingRows.add(drop.save());
        tag.put("FallingRows",fallingRows);
        return tag;
    }

    private void read(CompoundTag tag) {
        int format=tag.getInt("Format");
        require((format==1 || format==2 || format==3) && stage.equals(tag.getUUID("Stage")),"整模物料版本或归属不符");
        ids.load(file,tag.getCompound("Spent"));
        clock=tag.getLong("Clock");
        placed=tag.getLong("Placed");
        repaired=format>=2?tag.getLong("Repaired"):0;
        falling=format>=2?tag.getLong("Falling"):0;
        nMax=format>=2?tag.getInt("NMax"):N_MAX;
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
            var unit=new FlowPath.Unit(id,row.getLong("Born"),Vec3.atCenterOf(p),start,
                    row.contains("Peel")?FlowPath.Peel.unpack(row.getByte("Peel")):null);
            var origin=format>=2 && row.contains("Origin")?originOf(row.getByte("Origin")):Origin.ATTRACTED;
            var cargo=origin==Origin.DEBRIS?BlockCargo.readDebris(row.getCompound("Cargo"))
                    :BlockCargo.read(row.getCompound("Cargo"));
            var phase=format>=2 && row.contains("Phase")?phaseOf(row.getByte("Phase")):Phase.ORBIT;
            long evictAt=phase==Phase.EVICTING || phase==Phase.REPAIRING?row.getLong("EvictAt"):0;
            require(ids.contains(id) && !hands.contains(id) && unit.born()<=clock && near(unit.source(),start)
                    && admitted(origin,cargo) && flights.putIfAbsent(id,new Flight(unit,p,cargo,origin,phase,evictAt))==null,
                    "环流材料无来源、重复或越界");
        }
        if (format==3) {
            var fallingRows=tag.getList("FallingRows",Tag.TAG_COMPOUND);
            require(fallingRows.size()==falling,"下坠记录与计数不符");
            for (int i=0;i<fallingRows.size();i++) {
                var drop=Drop.read(fallingRows.getCompound(i));
                require(ids.contains(drop.id) && !flights.containsKey(drop.id) && !hands.contains(drop.id)
                        && drops.putIfAbsent(drop.id,drop)==null,"下坠材料无来源或重复");
            }
        } else require(falling==0,"旧档下坠计数必须为 0");
        if (format<3) persist();
        else require(save().equals(tag),"整模物料记录损坏或不完整");
    }

    private static Origin originOf(byte value) {
        require(value==0 || value==1,"环流来源无效");
        return Origin.values()[value];
    }

    private static Phase phaseOf(byte value) {
        require(value==0 || value==1 || value==2,"环流阶段无效");
        return Phase.values()[value];
    }

    private static boolean admitted(Origin origin,BlockCargo cargo) {
        var state=cargo.state();
        if (origin==Origin.DEBRIS) return !state.isAir() && !state.hasBlockEntity();
        return StormLift.material(state);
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

    /** Body debris already verified as removed from the authored volume. */
    boolean receiveDebris(ServerLevel level,UUID id,BlockPos source,BlockCargo cargo,Vec3 point,double lane) {
        load(level);
        if (id==null || source==null || cargo==null || !admitted(Origin.DEBRIS,cargo)) return false;
        busy=true;
        try {
            anchor(point,lane);
            if (ids.contains(id) || ids.full()) return false;
            failed=true;
            ids.add(file,id);
            if (flights.size()>=flightCap) {
                require(StormReserve.bulkState(cargo.state()),"残骸无法入仓");
                reserve.add(cargo.state(),1);
                persist();
                return true;
            }
            var start=near(Vec3.atCenterOf(source),point)?Vec3.atCenterOf(source):point;
            var unit=new FlowPath.Unit(id,clock,start,point);
            flights.put(id,new Flight(unit,BlockPos.containing(start),cargo,Origin.DEBRIS));
            motion=null;
            markOverflow();
            persist();
            return true;
        } finally { busy=false; }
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
            if (!near(source,point) || flights.size()>=flightCap || ids.full()
                    || !TendrilTrace.loaded(world,held.source())) return false;
            var checked=cut.pending(world);
            require(checked!=null && same(held,checked),"触手交付收据已变化");
            var unit=new FlowPath.Unit(held.id(),clock,source,point,held.peel());
            failed=true;
            ids.add(file,held.id());
            flights.put(held.id(),new Flight(unit,held.source(),held.cargo(),Origin.ATTRACTED));
            motion=null;
            markOverflow();
            persist();
            require(cut.ack(world,held.id()),"整模已入账，触手收据待确认");
            return true;
        } finally { busy=false; }
    }

    /** Call once per accepted server frame. Neither wall time nor unloaded time earns a delivery. */
    void tick(ServerLevel level,Vec3 point,double lane) {
        tick(level,point,lane,RingControl.IDLE);
    }

    void tick(ServerLevel level,Vec3 point,double lane,RingControl control) {
        load(level);
        anchor(point,lane);
        long now=level.getGameTime();
        if (lastTick==now) return;
        lastTick=now;
        clock=Math.incrementExact(clock);
        boolean changed=settleFalls();
        if (!flights.isEmpty()) {
            changed|=finishRepair(control);
            changed|=dispatch(control);
            changed|=markOverflow();
            changed|=finishEviction();
        }
        if (changed || clock%CHECKPOINT==0) persist();
    }

    private boolean dispatch(RingControl control) {
        int budget=RingDispatch.budget(control);
        if (budget<=0) return false;
        boolean changed=false;
        for (int i=0;i<budget;i++) {
            var chosen=RingDispatch.pick(RingDispatch.orbiting(flights.values()),control,center,radius,clock);
            if (chosen==null) break;
            flights.put(chosen.unit().id(),chosen.repairing(clock));
            motion=null;
            changed=true;
        }
        return changed;
    }

    private boolean finishRepair(RingControl control) {
        if (control==null || control.sink()==null) return revertRepair();
        boolean changed=false;
        for (var flight : List.copyOf(flights.values())) {
            if (flight.phase()!=Phase.REPAIRING) continue;
            var from=FlowPath.position(shown(flight),center,radius,clock);
            boolean ok;
            try {
                ok=control.sink().repair(flight.cargo(),from);
            } catch (RuntimeException failure) {
                flights.put(flight.unit().id(),flight.orbit());
                motion=null;
                persist();
                throw failure;
            }
            if (!ok) {
                flights.put(flight.unit().id(),flight.orbit());
                motion=null;
                changed=true;
                continue;
            }
            flights.remove(flight.unit().id());
            motion=null;
            repaired++;
            changed=true;
        }
        return changed;
    }

    private boolean revertRepair() {
        boolean changed=false;
        for (var flight : List.copyOf(flights.values())) {
            if (flight.phase()!=Phase.REPAIRING) continue;
            flights.put(flight.unit().id(),flight.orbit());
            motion=null;
            changed=true;
        }
        return changed;
    }

    private int orbiting() {
        int count=0;
        for (var flight : flights.values()) if (flight.phase()!=Phase.EVICTING) count++;
        return count;
    }

    private boolean markOverflow() {
        boolean changed=false;
        int excess=orbiting()-nMax;
        while (excess-->0) {
            var victim=oldestVictim();
            if (victim==null) break;
            flights.put(victim.unit().id(),victim.evicting(clock));
            motion=null;
            changed=true;
        }
        return changed;
    }

    private Flight oldestVictim() {
        Flight attracted=null,debris=null;
        for (var flight : flights.values()) {
            if (flight.phase()!=Phase.ORBIT) continue;
            if (flight.origin()==Origin.ATTRACTED) {
                if (attracted==null || flight.unit().born()<attracted.unit().born()) attracted=flight;
            } else if (debris==null || flight.unit().born()<debris.unit().born()) debris=flight;
        }
        return attracted!=null?attracted:debris;
    }

    private boolean finishEviction() {
        boolean changed=false;
        var iterator=flights.values().iterator();
        while (iterator.hasNext()) {
            var flight=iterator.next();
            if (flight.phase()!=Phase.EVICTING || clock-flight.evictAt()<shrink()) continue;
            failed=true;
            reserve.add(flight.cargo().state(),1);
            iterator.remove();
            motion=null;
            changed=true;
        }
        return changed;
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
        // ADR 0013: bare-hand grab is retired. Historical hands may still be placed.
        return false;
    }

    /** Knock one orbiting block into a real overworld falling entity. */
    boolean strike(ServerLevel level,UUID id,Vec3 impulse) {
        load(level);
        if (id==null || center==null || impulse==null || !FlowPath.valid(impulse)) return false;
        var flight=flights.get(id);
        if (flight==null || drops.containsKey(id)) return false;
        busy=true;
        try {
            var unit=shown(flight);
            var at=FlowPath.position(unit,center,radius,clock);
            var velocity=RingDisk.tangent(unit,center,radius,clock).add(impulse);
            if (!FlowPath.valid(at) || !FlowPath.valid(velocity)) return false;
            flights.remove(id);
            motion=null;
            RingWave.seismic(center,at,clock);
            falling++;
            var drop=new Drop(id,flight.cargo(),flight.origin(),at,velocity,null,clock);
            drops.put(id,drop);
            persist();
            spawn(drop);
            persist();
            return true;
        } finally { busy=false; }
    }

    boolean strike(ServerPlayer player) {
        if (player==null || player.isSpectator() || !CarryRack.available(player)) return false;
        var hit=pick(player);
        return hit!=null && strike(player.serverLevel(),hit.id(),Vec3.ZERO);
    }

    int blast(ServerLevel level,Vec3 at,double reach,Vec3 impulse) {
        load(level);
        if (center==null || at==null || !FlowPath.valid(at) || reach<=0 || reach>32) return 0;
        RingWave.seismic(center,at,clock);
        int knocked=0;
        for (var flight : List.copyOf(flights.values())) {
            var point=FlowPath.position(shown(flight),center,radius,clock);
            if (point.distanceTo(at)>reach) continue;
            var push=impulse==null?point.subtract(at).normalize().scale(.35):impulse;
            if (strike(level,flight.unit().id(),push)) knocked++;
        }
        return knocked;
    }

    boolean guarded(BlockPos pos) {
        return world!=null && RingGuard.blocked(world,stage,pos);
    }

    void watch(ServerLevel level) {
        load(level);
        if (center==null || flights.isEmpty()) return;
        long now=level.getGameTime();
        for (var player : level.players()) {
            if (!player.swinging || player.isSpectator()) continue;
            long last=swung.getOrDefault(player.getUUID(),Long.MIN_VALUE);
            if (now-last<6) continue;
            if (strike(player)) swung.put(player.getUUID(),now);
        }
        var area=new AABB(center,center).inflate(RingDisk.extentXZ(radius),RingDisk.extentY(radius),RingDisk.extentXZ(radius));
        for (var shot : level.getEntitiesOfClass(net.minecraft.world.entity.projectile.Projectile.class,area)) {
            if (!shot.isAlive() || shot.getOwner() instanceof ServerPlayer owner && owner.isSpectator()) continue;
            var from=shot.position();
            var to=from.add(shot.getDeltaMovement());
            var hit=FlowPath.pick(units(),center,radius,clock,from,to);
            if (hit==null) continue;
            var push=shot.getDeltaMovement().scale(.25);
            if (strike(level,hit.id(),push)) shot.discard();
        }
    }

    Vec3 fallingVelocity(UUID id) {
        var drop=drops.get(id);
        return drop==null?null:drop.velocity;
    }

    Vec3 fallingAt(UUID id) {
        var drop=drops.get(id);
        return drop==null?null:drop.pos;
    }

    private void recoverFall(Drop drop) {
        var existing=findFall(drop);
        if (existing!=null) {
            drops.put(drop.id,drop.withEntity(existing.getUUID()).at(existing.position(),existing.getDeltaMovement()));
            return;
        }
        if (drop.outcome!=null) return;
        var cell=BlockPos.containing(drop.pos);
        if (!world.hasChunkAt(cell) || !world.isPositionEntityTicking(cell)) return;
        // A saved entity UUID means this fall already spawned. Do not create a second body.
        if (drop.entity!=null) return;
        spawn(drop);
    }

    private void spawn(Drop drop) {
        if (world==null) return;
        var existing=findFall(drop);
        if (existing!=null) {
            drops.put(drop.id,drop.withEntity(existing.getUUID()));
            return;
        }
        var cell=BlockPos.containing(drop.pos);
        if (!world.hasChunkAt(cell) || !world.isPositionEntityTicking(cell)) return;
        var state=landing(drop);
        var spawnAt=spawnCell(drop.pos);
        if (spawnAt==null) return;
        var entity=FallingBlockEntity.fall(world,spawnAt,state);
        entity.setPos(drop.pos.x,drop.pos.y,drop.pos.z);
        entity.setDeltaMovement(drop.velocity);
        entity.dropItem=true;
        entity.time=1;
        entity.getPersistentData().putUUID(RingGuard.FALL,drop.id);
        entity.getPersistentData().putUUID("witherstorm_ring_stage",stage);
        drops.put(drop.id,drop.withEntity(entity.getUUID()));
    }

    private FallingBlockEntity findFall(Drop drop) {
        if (drop.entity!=null && world.getEntity(drop.entity) instanceof FallingBlockEntity tagged
                && tagged.isAlive() && drop.id.equals(RingGuard.fallId(tagged)))
            return tagged;
        var area=new AABB(drop.pos,drop.pos).inflate(96);
        for (var entity : world.getEntitiesOfClass(FallingBlockEntity.class,area))
            if (entity.isAlive() && drop.id.equals(RingGuard.fallId(entity))) return entity;
        return null;
    }

    int fallingEntities(UUID id) {
        if (world==null || id==null) return 0;
        int count=0;
        var drop=drops.get(id);
        var at=drop==null?center:drop.pos;
        if (at==null) return 0;
        for (var entity : world.getEntitiesOfClass(FallingBlockEntity.class,new AABB(at,at).inflate(96)))
            if (entity.isAlive() && id.equals(RingGuard.fallId(entity))) count++;
        return count;
    }

    private BlockPos spawnCell(Vec3 at) {
        var origin=BlockPos.containing(at);
        if (world.isEmptyBlock(origin)) return origin;
        for (var pos : BlockPos.betweenClosed(origin.offset(-1,-1,-1),origin.offset(1,1,1)))
            if (world.isEmptyBlock(pos) && world.isPositionEntityTicking(pos)) return pos.immutable();
        return null;
    }

    private boolean settleFalls() {
        if (drops.isEmpty()) return false;
        boolean changed=false;
        for (var drop : List.copyOf(drops.values())) {
            var current=drops.get(drop.id);
            var entity=findFall(current);
            if (entity!=null) {
                drops.put(drop.id,current.withEntity(entity.getUUID()).at(entity.position(),entity.getDeltaMovement()));
                continue;
            }
            var landed=current.outcome;
            if (landed==null) {
                var observed=RingFallWatch.outcome(drop.id);
                if (observed!=null) landed=observed.pos();
            }
            if (landed!=null) {
                drops.remove(drop.id);
                falling--;
                placed++;
                RingGuard.protect(stage,landed,world.getGameTime()+RingDisk.cooldown());
                RingFallWatch.forget(drop.id);
                changed=true;
                continue;
            }
            var cell=BlockPos.containing(current.pos);
            if (!world.hasChunkAt(cell) || !world.isPositionEntityTicking(cell)) continue;
            // Spawn only when this fall never received an entity. A vanished body without
            // a recorded place or drop stays in the falling ledger.
            if (current.entity==null) spawn(current);
        }
        return changed;
    }

    private static BlockState landing(Drop drop) {
        return drop.origin==Origin.DEBRIS?ShellBlocks.STORM.get().defaultBlockState():drop.cargo.state();
    }

    private record Drop(UUID id,BlockCargo cargo,Origin origin,Vec3 pos,Vec3 velocity,UUID entity,long born,BlockPos outcome) {
        Drop(UUID id,BlockCargo cargo,Origin origin,Vec3 pos,Vec3 velocity,UUID entity,long born) {
            this(id,cargo,origin,pos,velocity,entity,born,null);
        }
        Drop at(Vec3 next,Vec3 speed) { return new Drop(id,cargo,origin,next,speed,entity,born,outcome); }
        Drop withEntity(UUID next) { return new Drop(id,cargo,origin,pos,velocity,next,born,outcome); }
        Drop withOutcome(BlockPos next) { return new Drop(id,cargo,origin,pos,velocity,entity,born,next.immutable()); }

        CompoundTag save() {
            var row=new CompoundTag();
            row.putUUID("Id",id);
            row.put("Cargo",cargo.save());
            row.putByte("Origin",(byte)origin.ordinal());
            row.putDouble("X",pos.x);
            row.putDouble("Y",pos.y);
            row.putDouble("Z",pos.z);
            row.putDouble("VX",velocity.x);
            row.putDouble("VY",velocity.y);
            row.putDouble("VZ",velocity.z);
            if (entity!=null) row.putUUID("Entity",entity);
            row.putLong("Born",born);
            if (outcome!=null) {
                row.putInt("OutcomeX",outcome.getX());
                row.putInt("OutcomeY",outcome.getY());
                row.putInt("OutcomeZ",outcome.getZ());
            }
            return row;
        }

        static Drop read(CompoundTag row) {
            var origin=originOf(row.getByte("Origin"));
            var cargo=origin==Origin.DEBRIS?BlockCargo.readDebris(row.getCompound("Cargo"))
                    :BlockCargo.read(row.getCompound("Cargo"));
            var pos=new Vec3(row.getDouble("X"),row.getDouble("Y"),row.getDouble("Z"));
            var velocity=new Vec3(row.getDouble("VX"),row.getDouble("VY"),row.getDouble("VZ"));
            require(FlowPath.valid(pos) && FlowPath.valid(velocity),"下坠位置或速度无效");
            BlockPos outcome=row.contains("OutcomeX")
                    ? new BlockPos(row.getInt("OutcomeX"),row.getInt("OutcomeY"),row.getInt("OutcomeZ")) : null;
            return new Drop(row.getUUID("Id"),cargo,origin,pos,velocity,
                    row.hasUUID("Entity")?row.getUUID("Entity"):null,row.getLong("Born"),outcome);
        }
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
