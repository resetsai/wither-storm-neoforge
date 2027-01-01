package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import it.unimi.dsi.fastutil.objects.Reference2LongOpenHashMap;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Owned by one GrowthLedger or StageSupply. Normal terrain and cooled storm debris are tracked
 * in separate buckets (one long per state), while container payloads stay in bounded sealed pages.
 * No payload is exposed as an operational inventory or sent with a pose.
 */
final class StormReserve {
    static final int PAGE_COUNT = 64;
    static final int PAGE_BYTES = 192*1024;
    private static final long READ_LIMIT = 4L*1024*1024;
    private static final int FORMAT = 1;

    record LoosePick(BlockState state,boolean debris) {}

    private record Page(UUID id,long first,int size) {
        CompoundTag tag() {
            var n = new CompoundTag();
            n.putUUID("Id",id);
            n.putLong("First",first);
            n.putInt("Size",size);
            return n;
        }
    }

    private final Reference2LongOpenHashMap<BlockState> bulk = new Reference2LongOpenHashMap<>();
    private final Reference2LongOpenHashMap<BlockState> cooledDebris = new Reference2LongOpenHashMap<>();
    private final TreeMap<Long,Page> pages = new TreeMap<>();
    private final ArrayList<CompoundTag> tail = new ArrayList<>();
    private long loose,debrisLoose,packed;
    private int bytes;
    private UUID owner;

    long size() { return loose+debrisLoose+packed; }
    long naturalCount() { return loose; }
    long debrisCount() { return debrisLoose; }
    long packed() { return packed; }
    int sealed() { return pages.size(); }
    int variants() { return bulk.size(); }
    long count(BlockState state) { return bulk.getLong(state); }
    long debrisCount(BlockState state) { return cooledDebris.getLong(state); }
    String status() {
        var base = "已吞入 " + size() + " 格 · 普通材料 " + loose + " 格，" + variants()
                + " 种状态 · 带数据 " + packed + " 格 · 封存 " + sealed() + " 页";
        return debrisLoose==0 ? base : base + " · 冷却残骸 " + debrisLoose + " 格";
    }

    static Path directory(ServerLevel world,UUID id) {
        return world.getServer().getWorldPath(LevelResource.ROOT).resolve("data")
                .resolve("witherstorm_stock").resolve(id.toString());
    }

    private void room(long amount) {
        require(amount>0 && amount<=Long.MAX_VALUE-size(),"吞入材料计数溢出");
    }

    void add(BlockState state,long amount) {
        require(BlockCargo.supports(state.getBlock()) && !state.hasBlockEntity()
                        && state.getFluidState().isEmpty(), "该方块需要完整数据或不支持吞入");
        room(amount);
        bulk.addTo(state,amount);
        loose+=amount;
    }

    /** Record cooled combat debris (storm tissue or detached blocks) into COOLED_DEBRIS (conserved in size()). */
    void addDebris(BlockState state,long amount) {
        require((state.is(ShellBlocks.STORM.get()) || BlockCargo.supports(state.getBlock()))
                        && !state.hasBlockEntity() && state.getFluidState().isEmpty(), "该残骸方块需要完整数据或不支持吞入");
        room(amount);
        cooledDebris.addTo(state,amount);
        debrisLoose+=amount;
    }

    /** Consume cooled debris for tier-4 repair dispatch (never touches packed containers). */
    void consumeDebris(BlockState state,long amount) {
        require(amount>0 && state!=null && cooledDebris.getLong(state)>=amount,"冷却残骸储备不足");
        long remaining=cooledDebris.getLong(state)-amount;
        if (remaining==0L) cooledDebris.removeLong(state);
        else cooledDebris.put(state,remaining);
        debrisLoose-=amount;
    }

    /** Take 1 loose unit matching allowlist from bulk (debrisBucket=false) or cooledDebris (true). Never touches packed. */
    Optional<LoosePick> takeLoose(Predicate<BlockState> allowlist,boolean debrisBucket) {
        var map=debrisBucket ? cooledDebris : bulk;
        if (map.isEmpty()) return Optional.empty();
        BlockState chosen=null;
        for (var entry : map.reference2LongEntrySet()) {
            if (entry.getLongValue()<=0L) continue;
            var s=entry.getKey();
            if (allowlist!=null && !allowlist.test(s)) continue;
            if (chosen==null || s.toString().compareTo(chosen.toString())<0) chosen=s;
        }
        if (chosen==null) return Optional.empty();
        takeLooseExact(chosen,debrisBucket);
        return Optional.of(new LoosePick(chosen,debrisBucket));
    }

    /** Take 1 specific loose unit from bulk or cooledDebris (used by takeLoose & rollback). Never touches packed. */
    void takeLooseExact(BlockState state,boolean debrisBucket) {
        var map=debrisBucket ? cooledDebris : bulk;
        long count=map.getLong(state);
        require(state!=null && count>=1L,"储备不足，无法取出");
        if (count==1L) map.removeLong(state);
        else map.put(state,count-1L);
        if (debrisBucket) debrisLoose--;
        else loose--;
    }

    /** Return 1 loose unit to bulk or cooledDebris (rollback or deflected/aborted recall). Never touches packed. */
    void rollbackTake(BlockState state,boolean debrisBucket) {
        if (debrisBucket) addDebris(state,1L);
        else add(state,1L);
    }

    /** Roll back a single unpersisted loose unit addition after a PreCommitException. */
    void rollbackUnit(BlockState state,boolean debris) {
        if (debris) {
            long count=cooledDebris.getLong(state);
            require(count>=1,"残骸回滚计数不足");
            if (count==1) cooledDebris.removeLong(state);
            else cooledDebris.put(state,count-1);
            debrisLoose--;
        } else {
            long count=bulk.getLong(state);
            require(count>=1,"储备回滚计数不足");
            if (count==1) bulk.removeLong(state);
            else bulk.put(state,count-1);
            loose--;
        }
    }

    void add(BlockCargo cargo,UUID rig,Path root) {
        if (!cargo.state().hasBlockEntity()) {
            add(cargo.state(),1);
            return;
        }
        room(1);
        require(owner==null || owner.equals(rig),"物料仓归属不匹配");
        var entry=cargo.save();
        int weight=entry.sizeInBytes();
        require(weight>0 && weight<=512*1024, "吞入数据过大");
        // Seal only an already committed tail. A failed write never references a partial file
        // and leaves the incoming cargo under the original HELD transaction.
        if (!tail.isEmpty() && (tail.size()>=PAGE_COUNT || bytes+weight>PAGE_BYTES)) seal(root);
        tail.add(entry);
        owner=rig;
        bytes+=weight;
        packed++;
    }

    private static Path file(Path root,Page page) { return root.resolve(page.id()+".nbt.gz"); }

    private static ListTag payload(Page page,UUID rig,Path root) throws IOException {
        var path=file(root,page);
        require(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) && Files.size(path)<=READ_LIMIT,
                "物料仓分页缺失或过大，暂停读取");
        var row=NbtIo.readCompressed(path,NbtAccounter.create(READ_LIMIT));
        require(row.getInt("Format")==FORMAT && row.hasUUID("Owner") && row.getUUID("Owner").equals(rig)
                && row.getCompound("Page").equals(page.tag()),"物料分页归属或序号不匹配");
        var entries=row.getList("Cargo",Tag.TAG_COMPOUND);
        require(entries.size()==page.size(),"物料分页数量不符");
        return entries;
    }

    private void seal(Path root) {
        var page=new Page(UUID.randomUUID(),packed-tail.size(),tail.size());
        var row=new CompoundTag();
        row.putInt("Format",FORMAT);
        row.putUUID("Owner",owner);
        row.put("Page",page.tag());
        var entries=new ListTag();
        entries.addAll(tail);
        row.put("Cargo",entries);
        try {
            Files.createDirectories(root);
            try (var stream=Files.newOutputStream(file(root,page),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)) {
                NbtIo.writeCompressed(row,stream);
            }
            require(entries.equals(payload(page,owner,root)),"物料分页写入核验失败");
        } catch (IOException ex) {
            throw new IllegalStateException("无法写入物料仓，保留原始材料",ex);
        }
        pages.put(page.first(),page);
        tail.clear();
        bytes=0;
    }

    /** Administrative read-back. Materialisation, if any, must separately debit the ledger. */
    BlockCargo inspect(UUID rig,Path root,long index) {
        require(rig!=null && rig.equals(owner) && index>=0 && index<packed,"物料归属或索引无效");
        long split=packed-tail.size();
        if (index>=split) return BlockCargo.read(tail.get((int)(index-split)));
        var page=pages.floorEntry(index).getValue();
        try {
            var cargo=BlockCargo.read(payload(page,rig,root).getCompound((int)(index-page.first())));
            require(cargo.state().hasBlockEntity(),"物料分页存在非容器载荷");
            return cargo;
        } catch (IOException e) {
            throw new IllegalStateException("无法核验物料分页",e);
        }
    }

    CompoundTag save() {
        var tag=new CompoundTag();
        tag.putInt("Format",FORMAT);
        tag.putLong("Count",size());
        var states=new ListTag();
        for (var state:bulk.keySet().stream().sorted(Comparator.comparing(BlockState::toString)).toList()) {
            var cell=new CompoundTag();
            cell.put("State",NbtUtils.writeBlockState(state));
            cell.putLong("Count",count(state));
            states.add(cell);
        }
        tag.put("Bulk",states);
        if (debrisLoose>0) {
            var debris=new ListTag();
            for (var state:cooledDebris.keySet().stream().sorted(Comparator.comparing(BlockState::toString)).toList()) {
                var cell=new CompoundTag();
                cell.put("State",NbtUtils.writeBlockState(state));
                cell.putLong("Count",debrisCount(state));
                debris.add(cell);
            }
            tag.put("Debris",debris);
        }
        if (packed>0) {
            tag.putUUID("Owner",owner);
            tag.putLong("Packed",packed);
            var index=new ListTag();
            pages.values().forEach(p -> index.add(p.tag()));
            tag.put("Pages",index);
            var open=new ListTag();
            for (var e:tail) open.add(e.copy());
            tag.put("Tail",open);
        }
        return tag;
    }

    static StormReserve read(CompoundTag tag,UUID rig) {
        var fresh=new StormReserve();
        require(tag.getInt("Format")==FORMAT,"未知物料仓版本");
        var states=tag.getList("Bulk",Tag.TAG_COMPOUND);
        for (int i=0;i<states.size();i++) {
            var cell=states.getCompound(i);
            var state=NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),cell.getCompound("State"));
            require(!fresh.bulk.containsKey(state),"物料状态键重复");
            fresh.add(state,cell.getLong("Count"));
        }
        if (tag.contains("Debris",Tag.TAG_LIST)) {
            var debris=tag.getList("Debris",Tag.TAG_COMPOUND);
            for (int i=0;i<debris.size();i++) {
                var cell=debris.getCompound(i);
                var state=NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),cell.getCompound("State"));
                require(!fresh.cooledDebris.containsKey(state),"残骸物料状态键重复");
                fresh.addDebris(state,cell.getLong("Count"));
            }
        }
        if (tag.hasUUID("Owner")) {
            fresh.owner=tag.getUUID("Owner");
            require(rig==null || rig.equals(fresh.owner),"物料仓不属于这个结构");
            var ids=new HashSet<UUID>();
            var pages=tag.getList("Pages",Tag.TAG_COMPOUND);
            for (int i=0;i<pages.size();i++) {
                var row=pages.getCompound(i);
                var page=new Page(row.getUUID("Id"),row.getLong("First"),row.getInt("Size"));
                require(ids.add(page.id()) && page.size()>0 && page.size()<=PAGE_COUNT
                        && fresh.packed==page.first(),"重复或不连续的物料分页");
                fresh.room(page.size());
                fresh.pages.put(page.first(),page);
                fresh.packed+=page.size();
            }
            var entries=tag.getList("Tail",Tag.TAG_COMPOUND);
            require(entries.size()<=PAGE_COUNT,"物料尾页过长");
            for (int i=0;i<entries.size();i++) {
                var e=entries.getCompound(i);
                int weight=e.sizeInBytes();
                require(BlockCargo.read(e).state().hasBlockEntity() && weight>0 && weight<=512*1024
                        && (i==0 || fresh.bytes+weight<=PAGE_BYTES),"无效的物料尾页");
                fresh.room(1);
                fresh.tail.add(e.copy());
                fresh.bytes+=weight;
                fresh.packed++;
            }
        } else {
            require(!tag.contains("Packed") && !tag.contains("Pages") && !tag.contains("Tail"),
                    "无归属物料仓不得包含封存载荷");
        }
        require(fresh.save().equals(tag),"物料仓数据损坏或不完整，拒绝覆盖");
        return fresh;
    }
}
