package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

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
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** One server-side owner for the stage. No entities, world tickets or material in a motion packet. */
final class StageSupply {
    static final int CIRCULATE=400;
    private static final int CHECKPOINT=100, MAX_HANDS=1024, MAX_DISTANCE=8192;
    private record Flight(FlowPath.Unit unit,BlockPos source,BlockCargo cargo) {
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
            return row;
        }
    }

    private final UUID stage;
    private final StageSupplyIds ids;
    private final LinkedHashMap<UUID,Flight> flights=new LinkedHashMap<>();
    private List<FlowPath.Unit> motion;
    private CarryRack hands=new CarryRack();
    private StormReserve reserve=new StormReserve();
    private ServerLevel world;
    private StageSupplyFile file;
    private boolean busy,failed;
    private long clock,placed,repaired,lastTick=Long.MIN_VALUE;
    private Vec3 center;
    private double radius;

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
    }

    long time() { return clock; }
    long stored() { return reserve.size(); }
    long placed() { return placed; }
    long repaired() { return repaired; }
    int credited() { return ids.size(); }
    CarryRack.Parcel carrying(UUID player) { return failed ? null : hands.get(player); }
    String status() {
        String base = failed ? "整模物料暂停核账" : "实收 "+credited()+" 格 · 环流 "+flights.size()
                +" 格 · 手持 "+hands.size()+" 格 · 放回 "+placed+" 格"
                +(repaired>0 ? " · 修复 "+repaired+" 格" : "")+" · "+reserve.status();
        return base;
    }

    List<FlowPath.Unit> units() {
        if (failed) return List.of();
        if (motion==null) motion=flights.values().stream().map(Flight::unit).toList();
        return motion;
    }

    private void balance() {
        require(clock>=0 && placed>=0 && repaired>=0 && placed+repaired<=ids.size() && reserve.packed()==0
                && reserve.size()==(long)ids.size()-flights.size()-hands.size()-placed-repaired,
                "整模物料归属或数量不符");
    }

    private CompoundTag save() {
        balance();
        var tag=new CompoundTag();
        tag.putInt("Format",1);
        tag.putUUID("Stage",stage);
        tag.putLong("Clock",clock);
        tag.putLong("Placed",placed);
        if (repaired>0) tag.putLong("Repaired",repaired);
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
        repaired=tag.getLong("Repaired");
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
            var cargo=BlockCargo.read(row.getCompound("Cargo"));
            require(ids.contains(id) && !hands.contains(id) && unit.born()<=clock && near(unit.source(),start)
                    && StormLift.material(cargo.state())
                    && flights.putIfAbsent(id,new Flight(unit,p,cargo))==null,"环流材料无来源、重复或越界");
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
            if (!near(source,point) || flights.size()>=FlowPacket.LIMIT || ids.full()
                    || !TendrilTrace.loaded(world,held.source())) return false;
            var checked=cut.pending(world);
            require(checked!=null && same(held,checked),"触手交付收据已变化");
            var unit=new FlowPath.Unit(held.id(),clock,source,point,held.peel());
            failed=true;
            ids.add(file,held.id());
            flights.put(held.id(),new Flight(unit,held.source(),held.cargo()));
            motion=null;
            persist();
            require(cut.ack(world,held.id()),"整模已入账，触手收据待确认");
            return true;
        } finally { busy=false; }
    }

    /** Call once per accepted server frame. Neither wall time nor unloaded time earns a delivery. */
    void tick(ServerLevel level,Vec3 point,double lane) {
        load(level);
        anchor(point,lane);
        long now=level.getGameTime();
        if (lastTick==now) return;
        lastTick=now;
        if (flights.isEmpty()) return;
        clock=Math.incrementExact(clock);
        boolean changed=false;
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
        if (changed || clock%CHECKPOINT==0) persist();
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

    /** Spend one real collected natural block from reserve to heal one exposed authored scar. */
    boolean repairScar(ServerLevel body) {
        if (world == null || failed || busy || world.noSave || body == null || body.noSave
                || body.dimension() != StormGenerator.KEY) return false;
        load(world);
        var material = reserve.peekNatural();
        if (material == null) return false;
        var target = StormScars.findRepairable(body);
        if (target == null) return false;
        busy = true;
        try {
            if (!StormScars.applyRepair(body, target, material)) return false;
            failed = true;
            reserve.take(material);
            repaired++;
            persist();
            com.mojang.logging.LogUtils.getLogger().info(
                    "STORM_SCAR_REPAIR pos={} material={} authored={} repaired={} stored={}",
                    target.pos().toShortString(), material.getBlock(), target.authored().getBlock(),
                    repaired, reserve.size());
            return true;
        } finally {
            busy = false;
        }
    }
}
