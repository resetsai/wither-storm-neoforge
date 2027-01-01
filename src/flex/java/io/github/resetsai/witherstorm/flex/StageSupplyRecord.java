package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.phys.Vec3;

/** Format-1 NBT codec and fail-closed validator for {@link StageSupply}. */
final class StageSupplyRecord {
    static final int FORMAT = 1;

    record Loaded(
            long clock,
            long placed,
            int ringCapacity,
            StormReserve reserve,
            CarryRack hands,
            LinkedHashMap<UUID, StageSupply.Flight> flights) {}

    private StageSupplyRecord() {}

    static CompoundTag save(
            UUID stage,
            long clock,
            long placed,
            int ringCapacity,
            StageSupplyIds ids,
            StormReserve reserve,
            CarryRack hands,
            Map<UUID, StageSupply.Flight> flights) {
        var tag = new CompoundTag();
        tag.putInt("Format", FORMAT);
        tag.putUUID("Stage", stage);
        tag.putLong("Clock", clock);
        tag.putLong("Placed", placed);
        if (ringCapacity > 0) tag.putInt("RingCap", ringCapacity);
        tag.put("Spent", ids.save());
        tag.put("Reserve", reserve.save());
        tag.put("Carried", hands.save());
        var rows = new ListTag();
        for (var f : flights.values()) rows.add(f.save());
        tag.put("Flying", rows);
        return tag;
    }

    static Loaded read(
            CompoundTag tag,
            UUID stage,
            StageSupplyFile file,
            StageSupplyIds ids,
            int maxHands,
            BiPredicate<Vec3, Vec3> nearCheck) {
        require(tag.getInt("Format") == FORMAT && stage.equals(tag.getUUID("Stage")), "整模物料版本或归属不符");
        ids.load(file, tag.getCompound("Spent"));
        long clock = tag.getLong("Clock");
        long placed = tag.getLong("Placed");
        int ringCapacity = tag.contains("RingCap", Tag.TAG_INT) ? tag.getInt("RingCap") : 0;
        require(ringCapacity >= 0 && ringCapacity <= FlowPacket.LIMIT, "环流容量上限无效");
        var reserve = StormReserve.read(tag.getCompound("Reserve"), stage);
        var hands = CarryRack.read(tag);
        var held = tag.getList("Carried", Tag.TAG_COMPOUND);
        var rows = tag.getList("Flying", Tag.TAG_COMPOUND);
        require(held.size() <= maxHands && rows.size() <= FlowPacket.LIMIT, "整模在途物料超限");
        for (int i = 0; i < held.size(); i++) {
            var p = hands.get(held.getCompound(i).getUUID("Player"));
            require(ids.contains(p.id()) && StormLift.material(p.cargo().state()), "手持材料无来源");
        }
        var flights = new LinkedHashMap<UUID, StageSupply.Flight>();
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.getCompound(i);
            var id = row.getUUID("Id");
            var p = BlockPos.of(row.getLong("Source"));
            var start = new Vec3(row.getDouble("X"), row.getDouble("Y"), row.getDouble("Z"));
            short visual = row.contains("Visual", Tag.TAG_SHORT) ? row.getShort("Visual") : 0;
            long shredStart = row.contains("ShredStart", Tag.TAG_LONG) ? row.getLong("ShredStart") : -1L;
            boolean debris = row.getBoolean("Debris");
            require(FlowPath.validVisual(visual), "环流视觉元数据无效");
            boolean isShred = FlowPath.visualPhase(visual) == FlowPath.PHASE_OVERCAP_SHRED;
            require(isShred == (shredStart >= 0), "环流超限销毁标记不匹配");
            var unit = new FlowPath.Unit(
                    id,
                    row.getLong("Born"),
                    Vec3.atCenterOf(p),
                    start,
                    row.contains("Peel") ? FlowPath.Peel.unpack(row.getByte("Peel")) : null,
                    visual);
            var cargo = BlockCargo.read(row.getCompound("Cargo"));
            require(ids.contains(id)
                    && !hands.contains(id)
                    && unit.born() <= clock
                    && (!isShred || (unit.born() <= shredStart && shredStart <= clock))
                    && nearCheck.test(unit.source(), start)
                    && StormLift.material(cargo.state())
                    && flights.putIfAbsent(id, new StageSupply.Flight(unit, p, cargo, shredStart, debris)) == null,
                    "环流材料无来源、重复或越界");
        }
        return new Loaded(clock, placed, ringCapacity, reserve, hands, flights);
    }
}
