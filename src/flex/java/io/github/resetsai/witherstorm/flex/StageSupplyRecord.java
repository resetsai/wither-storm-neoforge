package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.phys.Vec3;

/** Format-2 NBT codec (with lossless Format-1 legacy read) and fail-closed validator for {@link StageSupply}. */
final class StageSupplyRecord {
    static final int LEGACY_FORMAT = 1;
    static final int FORMAT = 2;

    record Loaded(
            int format,
            long clock,
            long placed,
            int ringCapacity,
            StormReserve reserve,
            CarryRack hands,
            LinkedHashMap<UUID, StageSupply.Flight> flights) {}

    private StageSupplyRecord() {}

    static CompoundTag saveTarget(FlowPath.Target target) {
        var t = new CompoundTag();
        t.putLong("Pos", target.pos().asLong());
        t.putLong("Launch", target.launchTick());
        t.putInt("Duration", target.duration());
        t.putByte("FaceMode", target.packFaceMode());
        return t;
    }

    static FlowPath.Target readTarget(CompoundTag t) {
        require(t.size() == 4, "修复目标含未知字段");
        require(t.contains("Pos", Tag.TAG_LONG)
                && t.contains("Launch", Tag.TAG_LONG)
                && t.contains("Duration", Tag.TAG_INT)
                && t.contains("FaceMode", Tag.TAG_BYTE), "修复目标字段缺失");
        byte faceMode = t.getByte("FaceMode");
        require(FlowPath.Target.validFaceMode(faceMode), "修复目标朝向或模式无效");
        return new FlowPath.Target(
                BlockPos.of(t.getLong("Pos")),
                t.getLong("Launch"),
                t.getInt("Duration"),
                FlowPath.Target.unpackFace(faceMode),
                FlowPath.Target.unpackMode(faceMode));
    }

    static CompoundTag save(
            UUID stage,
            long clock,
            long placed,
            int ringCapacity,
            StageSupplyIds ids,
            StormReserve reserve,
            CarryRack hands,
            Map<UUID, StageSupply.Flight> flights) {
        return saveAsFormat(FORMAT, stage, clock, placed, ringCapacity, ids, reserve, hands, flights);
    }

    static CompoundTag saveAsFormat(
            int format,
            UUID stage,
            long clock,
            long placed,
            int ringCapacity,
            StageSupplyIds ids,
            StormReserve reserve,
            CarryRack hands,
            Map<UUID, StageSupply.Flight> flights) {
        var tag = new CompoundTag();
        tag.putInt("Format", format);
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
        require(tag.contains("Format", Tag.TAG_INT) && tag.hasUUID("Stage"), "整模物料头缺失");
        int format = tag.getInt("Format");
        require((format == LEGACY_FORMAT || format == FORMAT) && stage.equals(tag.getUUID("Stage")), "整模物料版本或归属不符");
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
        var seenTargets = new HashSet<BlockPos>();
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.getCompound(i);
            if (format == LEGACY_FORMAT) {
                require(!row.contains("FromReserve") && !row.contains("RepairTarget"), "Format-1 记录不得包含 Format-2 字段");
            }
            var id = row.getUUID("Id");
            var p = BlockPos.of(row.getLong("Source"));
            var start = new Vec3(row.getDouble("X"), row.getDouble("Y"), row.getDouble("Z"));
            short visual = row.contains("Visual", Tag.TAG_SHORT) ? row.getShort("Visual") : 0;
            long shredStart = row.contains("ShredStart", Tag.TAG_LONG) ? row.getLong("ShredStart") : -1L;
            boolean debris = row.getBoolean("Debris");
            require(!row.contains("FromReserve") || row.contains("FromReserve", Tag.TAG_BYTE), "储备召回字段类型无效");
            require(!row.contains("RepairTarget") || row.contains("RepairTarget", Tag.TAG_COMPOUND), "修复目标字段类型无效");
            boolean fromReserve = row.getBoolean("FromReserve");
            FlowPath.Target target = row.contains("RepairTarget", Tag.TAG_COMPOUND)
                    ? readTarget(row.getCompound("RepairTarget")) : null;
            require(target == null || seenTargets.add(target.pos().immutable()), "修复目标坐标重复");
            require(FlowPath.validVisual(visual), "环流视觉元数据无效");
            int phase = FlowPath.visualPhase(visual);
            boolean isShred = phase == FlowPath.PHASE_OVERCAP_SHRED;
            boolean isRepairPhase = phase == FlowPath.PHASE_REPAIR_DIRECT
                    || phase == FlowPath.PHASE_REPAIR_RECALL
                    || phase == FlowPath.PHASE_LINED_DEFLECT;
            require(isShred == (shredStart >= 0), "环流超限销毁标记不匹配");
            require(!isRepairPhase || target != null, "修复阶段缺少目标字段");
            require(target == null || target.launchTick() <= clock, "修复发射时钟越界");
            if (fromReserve) {
                require(!ids.contains(id) && (phase == FlowPath.PHASE_REPAIR_RECALL
                        || phase == FlowPath.PHASE_LINED_DEFLECT || isShred), "储备召回标记与相位或来源冲突");
            } else {
                require(ids.contains(id), "环流材料无来源");
            }
            var unit = new FlowPath.Unit(
                    id,
                    row.getLong("Born"),
                    Vec3.atCenterOf(p),
                    start,
                    row.contains("Peel") ? FlowPath.Peel.unpack(row.getByte("Peel")) : null,
                    visual,
                    target);
            var cargo = BlockCargo.read(row.getCompound("Cargo"), debris);
            boolean validMaterial = StormLift.material(cargo.state())
                    || (debris && ThroatRouter.isTier4(cargo.state()));
            require(!hands.contains(id)
                    && unit.born() <= clock
                    && (!isShred || (unit.born() <= shredStart && shredStart <= clock))
                    && nearCheck.test(unit.source(), start)
                    && validMaterial
                    && flights.putIfAbsent(id, new StageSupply.Flight(unit, p, cargo, shredStart, debris, fromReserve)) == null,
                    "环流材料无来源、重复或越界");
        }
        return new Loaded(format, clock, placed, ringCapacity, reserve, hands, flights);
    }
}
