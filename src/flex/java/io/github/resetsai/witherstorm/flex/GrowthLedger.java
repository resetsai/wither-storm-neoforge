package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.IOUtilities;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;

/** One in-flight block per rig. No inventory or entity represents an escrowed block. */
final class GrowthLedger {
    private enum Stage { EMPTY, PREPARED, HELD, INSTALLING, DONE, CANCELED, REFUNDING, REFUNDED, STORED, CARRIED }

    private record Transfer(UUID id, UUID owner, UUID rig, BlockPos source, BlockPos target, Block material) {}
    interface Checkpoint { void persist(VolumeAccess ctx, GrowthLedger ledger); }
    private final Checkpoint checkpoint;
    // Ordinary growth respects every player edit. Wound repair respects explicit reservations.
    private final Set<BlockPos> reserved = new HashSet<>();
    private final Set<BlockPos> permanent = new HashSet<>();
    final TissueBook tissue = new TissueBook();
    private boolean initial = true;
    private StormReserve stock = new StormReserve();
    private boolean toStock, toRepair;

    StormReserve stock() { return stock; }
    private final Set<BlockPos> grown = new HashSet<>();
    private Transfer op;
    private BlockCargo cargo; // Only while pending. Terminal receipts retain no inventory data.
    // A save callback can replace a container with a byte-identical one. A retry in the
    // same process may acknowledge only the instance observed before that save.
    private WeakReference<BlockEntity> receipt;
    private Stage stage = Stage.EMPTY;
    private boolean busy;
    // A transient claim prevents manual delivery during flight. A restart restores plain HELD.
    record Flight(UUID id, BlockPos source, BlockPos target, BlockState state) {}
    private Flight airborne;

    GrowthLedger() { this(GrowthLedger::flush); }
    GrowthLedger(Checkpoint checkpoint) { this.checkpoint = checkpoint; }

    void protect(BlockPos local) {
        reserved.add(local.immutable());
        tissue.damage(local);
    }

    void registerArm(FlexRig rig,ServerLevel grid) {
        require(initial,"不能从既有建筑反推原生组织");
        initial = false;
        if (!rig.arm()) return;
        Armature.plan((p,symbol) -> {
            if (symbol!='P') tissue.register(rig,p,grid.getBlockState(rig.origin().offset(p)));
        });
        rig.setDirty();
    }

    void reconcile(FlexRig rig,CellGrid cells) {
        if (tissue.reconcile(rig,cells,rig.projected()==null || rig.projected().cells!=cells)) rig.setDirty();
    }

    WoundFront front(FlexRig rig,BlockPos local) {
        return WoundFront.inspect(rig.projected().cells,local,tissue::registered,tissue::damaged,
                permanent::contains,rig.connectivity()::rooted);
    }

    /** Only the actual arrival from this operator's live beam can pay for a repair. */
    boolean heal(VolumeAccess ctx,ItemEntity item) {
        if (busy || pending() || !ctx.live() || !BeamExcavation.delivered(ctx.player(),item)) return false;
        busy = true;
        try {
            var installed = TissueRepair.install(this,ctx,item);
            if (installed == null) return false;
            var target = installed.local();
            GrowthChunk.confirm(ctx.grid(),ctx.address(target),installed.state());
            tissue.assimilate(ctx.rig(),target,installed.state());
            grown.add(target);
            ctx.rig().setDirty();
            checkpoint.persist(ctx,this);
            LogUtils.getLogger().info("FLEX_TISSUE_REPAIR rig={} item={} target={} block={}",
                    ctx.rig().id(),item.getUUID(),target.toShortString(),installed.state().getBlock());
            return true;
        } finally {
            busy = false;
        }
    }

    boolean harvest(VolumeAccess ctx,ProjectedGrid.Hit hit,BlockState state) {
        if (busy || pending()) return false;
        busy = true;
        try {
            return TissueHarvest.destroy(ctx,hit,state);
        } catch (IllegalStateException unavailable) {
            LogUtils.getLogger().debug("FLEX_TISSUE_DENY {}",unavailable.getMessage());
            return false;
        } finally {
            busy = false;
        }
    }

    String reserve(FlexRig rig, BlockPos a, BlockPos b) {
        require(!busy && rig.contains(a) && rig.contains(b), "预留区域越界或正在搬运");
        for (var p : BlockPos.betweenClosed(a,b)) {
            permanent.add(p.immutable());
            reserved.add(p.immutable());
        }
        rig.setDirty();
        return status();
    }

    String status() {
        String counts = "历史附着 " + grown.size() + " 格，禁生长 " + reserved.size() + " 格";
        return op == null ? counts : counts + " · " + stage + " " + op.id + " " + key(op.material)
                + " " + op.source.toShortString() + " → " + op.target.toShortString();
    }

    private boolean pending() {
        return stage == Stage.PREPARED || stage == Stage.HELD || stage == Stage.INSTALLING || stage == Stage.REFUNDING;
    }

    String preview(VolumeAccess ctx) {
        require(!busy && !pending(), "已有未结转移，请先核对台账");
        GrowthRules.active(ctx);
        var site = CoatSite.nearest(ctx,grown);
        var center = ctx.center(site.target());
        String reason = site.conflict(ctx,reserved,grown);
        return String.format(Locale.ROOT,"局部 %s · 主世界中心 %.2f %.2f %.2f · %s",site.target().toShortString(),
                center.x,center.y,center.z,reason == null ? "净空通过，执行时另验来源和权限" : reason);
    }

    String absorb(VolumeAccess ctx, BlockPos source) { return transfer(ctx,source,false,null); }

    String coat(VolumeAccess ctx, BlockPos source) { return transfer(ctx,source,true,null); }

    Flight beginFlight(VolumeAccess ctx, BlockPos source, Consumer<BlockPos> check) {
        return beginFlight(ctx,source,false,check);
    }

    Flight beginFlight(VolumeAccess ctx, BlockPos source, boolean store,Consumer<BlockPos> check) {
        transfer(ctx,source,true,java.util.Objects.requireNonNull(check),store,false);
        return airborne;
    }

    Flight beginRepairFlight(VolumeAccess ctx, BlockPos source, Consumer<BlockPos> check) {
        transfer(ctx,source,true,java.util.Objects.requireNonNull(check),false,true);
        return airborne;
    }

    private CarryRack rack=new CarryRack();

    CarryRack.Parcel carrying(UUID player) { return rack.get(player); }

    private void saveNow(VolumeAccess ctx) {
        ctx.rig().setDirty();
        checkpoint.persist(ctx,this);
    }

    boolean placeCarried(VolumeAccess ctx,UUID id,BlockPos block,net.minecraft.core.Direction side) {
        if (busy || ctx.world().noSave) return false;
        busy=true;
        try {
            return rack.place(ctx,id,block,side,() -> saveNow(ctx));
        } finally { busy=false; }
    }

    private boolean mayTake(VolumeAccess ctx,Flight ticket) {
        if (!ctx.live() || !CarryRack.available(ctx.player()) || ctx.world().noSave || ctx.grid().noSave
                || ticket==null || ticket!=airborne || stage!=Stage.HELD || !ctx.rig().id().equals(op.rig)
                || rack.get(ctx.player().getUUID())!=null) return false;
        var level=ctx.world();
        return level.isPositionEntityTicking(op.source) && level.mayInteract(ctx.player(),op.source)
                && level.isEmptyBlock(op.source);
    }

    boolean intercept(VolumeAccess ctx, Flight ticket, java.util.function.BooleanSupplier visible) {
        if (busy || !mayTake(ctx,ticket) || !visible.getAsBoolean()) return false;
        busy=true;
        try {
            if (!ctx.permits(op.target,VolumeActionEvent.Operation.INTERCEPT) || !mayTake(ctx,ticket)
                    || !visible.getAsBoolean()) return false;
            rack.take(ctx,op.id,cargo,op.source);
            airborne=null;
            record(ctx,Stage.CARRIED);
            return true;
        } finally { busy=false; }
    }

    void release(Flight ticket) {
        if (airborne == ticket) airborne = null;
    }

    String arrive(VolumeAccess ctx, Flight ticket, Runnable check) {
        require(!busy && ticket != null && airborne == ticket && stage == Stage.HELD
                && ticket.id.equals(op.id), "飞行凭据已过期");
        busy = true;
        try {
            return install(ctx,check);
        } finally {
            airborne = null;
            busy = false;
        }
    }

    private BlockPos repairSite(VolumeAccess ctx, BlockPos source) {
        var rig = ctx.rig();
        var origin = net.minecraft.world.phys.Vec3.atCenterOf(source);
        var target = tissue.wounds().stream()
                .filter(p -> front(rig,p).reason() == WoundFront.Reason.READY)
                .min(java.util.Comparator.<BlockPos>comparingDouble(p -> ctx.center(p).distanceToSqr(origin))
                        .thenComparing(BlockPos::compareTo)).orElse(null);
        require(target != null, "没有可用的裸露修复面");
        return target;
    }

    private boolean repairCandidate(VolumeAccess ctx, BlockPos local) {
        var rig = ctx.rig();
        var cells = rig.projected().cells;
        if (!rig.contains(local) || front(rig,local).reason() != WoundFront.Reason.READY
                || GrowthRules.current(ctx) != cells || !TissueRepair.safeStroke(cells,local)) return false;
        return GrowthRules.clear(ctx,local)
                && CoatSite.clearOfWorldPistons(ctx,rig.projected().bounds(local));
    }

    private boolean validTarget(VolumeAccess ctx, BlockPos local, boolean repair) {
        return repair ? repairCandidate(ctx,local) : GrowthRules.candidate(ctx,local,reserved,grown);
    }

    private String transfer(VolumeAccess ctx, BlockPos source, boolean coat, Consumer<BlockPos> flight) {
        return transfer(ctx,source,coat,flight,false,false);
    }

    private String transfer(VolumeAccess ctx, BlockPos source, boolean coat, Consumer<BlockPos> flight,boolean store,boolean repair) {
        require(!busy && !pending(), "已有未结转移，请先恢复");
        require(!(store && repair), "入仓和修复不能同时指定");
        busy = true;
        try {
            GrowthRules.sourceAccess(ctx,source);
            var material = ctx.world().getBlockState(source).getBlock();
            var sourceBox = ctx.world().getBlockEntity(source);
            var selected = flight == null ? BlockCargo.legacy(material) : BlockCargo.capture(ctx.world(),source);
            require(!repair || BeamExcavation.natural(selected.state()), "伤口修复仅接受天然实心材料");
            GrowthRules.source(ctx,source,selected,flight != null);
            BlockPos local;
            if (repair) {
                local = repairSite(ctx,source);
                require(repairCandidate(ctx,local), "最近修复面 " + local.toShortString() + " 被占用、遮挡或受限");
            } else if (coat) {
                var site = CoatSite.nearest(ctx,grown);
                local = site.target();
                String reason = site.conflict(ctx,reserved,grown);
                if (reason != null) throw new IllegalStateException("最近的外表面 " + local.toShortString() + " · " + reason);
            } else local = next(ctx);
            require(ctx.permits(local,VolumeActionEvent.Operation.ABSORB)
                    && (!repair || ctx.permits(local,VolumeActionEvent.Operation.PLACE)), "目标禁止吸附");
            require(!NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(ctx.world(),source,
                    selected.state(),ctx.player())).isCanceled(), "来源拒绝移除");
            GrowthRules.source(ctx,source,selected,flight != null);
            require(validTarget(ctx,local,repair), repair ? "修复位置或玻璃遮挡已变化" : "附着位置已变化");
            if (flight != null) flight.accept(local);
            require(ctx.world().hasChunkAt(source) && ctx.world().getBlockEntity(source)==sourceBox,
                    "来源容器已替换，停止吸附");
            op = new Transfer(UUID.randomUUID(),ctx.player().getUUID(),ctx.rig().id(),
                    source.immutable(),local,material);
            cargo = selected;
            toStock = store;
            toRepair = repair;
            record(ctx, Stage.PREPARED);
            GrowthRules.source(ctx,source,selected,flight != null);
            require(validTarget(ctx,local,repair), repair ? "修复位置或玻璃遮挡已变化" : "附着位置已变化");
            if (flight != null) flight.accept(local);
            require(ctx.world().hasChunkAt(source) && ctx.world().getBlockEntity(source)==sourceBox,
                    "来源容器已替换，停止吸附");
            cargo.remove(ctx.world(),source);
            record(ctx, Stage.HELD);
            if (flight == null) return install(ctx,null);
            airborne = new Flight(op.id,op.source,op.target,cargo.state());
            return status();
        } finally {
            busy = false;
        }
    }

    private BlockPos next(VolumeAccess ctx) {
        for (int x = GrowthRules.first(ctx.rig()); x <= GrowthRules.last(ctx.rig()); x++) {
            for (int z = 2; z <= 3; z++) {
                var candidate = new BlockPos(x,0,z);
                if (GrowthRules.candidate(ctx,candidate,reserved,grown)) return candidate;
            }
        }
        throw new IllegalStateException("没有安全、可达且连通的空闲末端");
    }

    private void verify(VolumeAccess ctx) {
        GrowthRules.sourceAccess(ctx,op.source);
        boolean slotOk = toRepair ? ctx.rig().contains(op.target) : GrowthRules.slot(ctx.rig(),op.target);
        require(op.owner.equals(ctx.player().getUUID()) && op.rig.equals(ctx.rig().id())
                && slotOk && ctx.grid().isPositionEntityTicking(ctx.address(op.target)),
                "操作员、结构或目标区域不可用");
    }

    private void canInstall(VolumeAccess ctx) {
        verify(ctx);
        require(ctx.world().isEmptyBlock(op.source) && validTarget(ctx,op.target,toRepair),
                "来源、目标或支撑已变化，材料仍在暂存");
        cargo.destination(ctx.grid(),ctx.address(op.target));
    }

    private String install(VolumeAccess ctx, Runnable check) {
        canInstall(ctx);
        require(ctx.permits(op.target,VolumeActionEvent.Operation.ABSORB)
                && (!toRepair || ctx.permits(op.target,VolumeActionEvent.Operation.PLACE)), "权限已变化，材料仍在暂存");
        canInstall(ctx);
        if (check != null) check.run();
        if (toStock) {
            // The ingress is a real, accessible empty cell; no material is placed at it.
            // The old HELD payload and the new reserve commit share the same saved root.
            require(stage==Stage.HELD && ctx.player().isCreative(),"入仓操作或权限已变更");
            stock.add(cargo,op.rig,StormReserve.directory(ctx.world(),op.rig));
            record(ctx,Stage.STORED);
            return stock.status();
        }
        record(ctx,Stage.INSTALLING);
        canInstall(ctx);
        if (check != null) check.run();
        var at = ctx.address(op.target);
        cargo.place(ctx.grid(),at);
        return finish(ctx);
    }

    private String finish(VolumeAccess ctx) {
        record(ctx,Stage.DONE);
        return status();
    }

    /** Return a debited block only before the first delivery intent, and only to its own address. */
    String refund(VolumeAccess ctx) {
        require(!busy && airborne == null && stage == Stage.HELD, "只有 HELD 暂存材料可以原位退还");
        busy = true;
        try {
            verify(ctx);
            unclaimed(ctx);
            GrowthRefund.check(ctx,op.source,cargo);
            record(ctx,Stage.REFUNDING);
            verify(ctx);
            unclaimed(ctx);
            String refused = GrowthRefund.place(ctx,op.source,cargo);
            if (refused != null) {
                // Only a verified rollback of our own tentative block can restore the debit.
                record(ctx,Stage.HELD);
                throw new IllegalStateException(refused + "，材料仍在暂存");
            }
            return refunded(ctx);
        } finally {
            busy = false;
        }
    }

    private void unclaimed(VolumeAccess ctx) {
        boolean claimed = toRepair ? !tissue.damaged(op.target) : grown.contains(op.target);
        require(!claimed && !ctx.grid().getBlockState(ctx.address(op.target)).is(op.material),
                "目标已有同种材料或交付记录，暂停核账");
    }

    private String refunded(VolumeAccess ctx) {
        unclaimed(ctx);
        require(cargo.matches(ctx.world(),op.source), "退还结果不明确，暂停核账");
        record(ctx,Stage.REFUNDED);
        return status();
    }

    String recover(VolumeAccess ctx) {
        require(!busy && airborne == null,"正在搬运");
        if (!pending()) return status();
        busy = true;
        try {
            verify(ctx);
            var at = ctx.address(op.target);
            if (stage == Stage.PREPARED) {
                require(cargo.matches(ctx.world(),op.source)
                        && ctx.grid().isEmptyBlock(at), "来源扣除状态不明确，暂停核账");
                record(ctx,Stage.CANCELED);
                return status();
            }
            if (stage == Stage.HELD) return install(ctx,null);
            // After a refund intent the source might already have been mined. Never place it again.
            if (stage == Stage.REFUNDING) return refunded(ctx);
            // The target may have been placed and subsequently mined. Never replay a write here.
            boolean protectedTarget = toRepair ? permanent.contains(op.target) : reserved.contains(op.target);
            require(ctx.world().isEmptyBlock(op.source) && cargo.matches(ctx.grid(),at)
                    && !protectedTarget, "目标交付状态不明确，暂停核账");
            return finish(ctx);
        } finally {
            busy = false;
        }
    }

    private void confirmCargo(ServerLevel level,BlockPos at) {
        if (cargo.state().hasBlockEntity()) {
            var chunk = level.getChunkSource().getChunkNow(at.getX()>>4,at.getZ()>>4);
            var current = chunk==null ? null : chunk.getBlockEntity(at);
            require(current!=null && !current.isRemoved() && (receipt==null || receipt.get()==current),
                    "交付容器身份不明，暂停核账");
            receipt = new WeakReference<>(current);
            GrowthChunk.confirm(level,at,cargo);
            require(level.getChunkSource().getChunkNow(at.getX()>>4,at.getZ()>>4)==chunk
                    && chunk.getBlockEntity(at)==current && !current.isRemoved(),"保存时交付容器已替换，暂停核账");
        } else GrowthChunk.confirm(level,at,cargo);
    }

    private void record(VolumeAccess ctx, Stage next) {
        // Never expose an advanced receipt (even to an ordinary autosave) before its block is verified.
        if (next == Stage.HELD) GrowthChunk.confirm(ctx.world(),op.source,Blocks.AIR.defaultBlockState());
        if (next == Stage.REFUNDED) confirmCargo(ctx.world(),op.source);
        if (next == Stage.DONE) {
            confirmCargo(ctx.grid(),ctx.address(op.target));
            tissue.assimilate(ctx.rig(),op.target,cargo.state());
            grown.add(op.target);
        }
        stage = next;
        if (!pending()) {
            cargo = null;
            receipt = null;
            toStock = false;
            toRepair = false;
        }
        ctx.rig().setDirty();
        checkpoint.persist(ctx,this);
        LogUtils.getLogger().info("FLEX_GROWTH rig={} actor={} {}", op.rig,op.owner,status());
    }

    // NeoForge's SavedData worker logs write failures rather than throwing, so verify the NBT.
    private static void flush(VolumeAccess ctx, GrowthLedger ledger) {
        var storage = ctx.world().getDataStorage();
        storage.save();
        IOUtilities.waitUntilIOWorkerComplete();
        try {
            var data = storage.readTagFromDisk("witherstorm_flex",null,
                    SharedConstants.getCurrentVersion().getDataVersion().getVersion()).getCompound("data");
            require(data.hasUUID("Id") && data.getUUID("Id").equals(ctx.rig().id())
                    && data.getCompound("Growth").equals(ledger.save()), "台账落盘核验失败，暂停吸附");
        } catch (IOException e) {
            throw new IllegalStateException("无法核验吸附台账，暂停吸附",e);
        }
    }

    private static String key(Block block) { return BuiltInRegistries.BLOCK.getKey(block).toString(); }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.putString("Stage",stage.name());
        if (stock.size()!=0) tag.put("Stock",stock.save());
        if (toStock) tag.putBoolean("ToStock",true);
        if (toRepair) tag.putBoolean("ToRepair",true);
        if (!rack.isEmpty()) tag.put("Carried",rack.save());
        // Missing Permanent means "all old reservations are permanent". Preserve the exact
        // legacy ledger until the two sets differ, including an explicitly empty subset.
        if (tissue.size()!=0) tag.put("Tissue",tissue.save());
        if (!permanent.equals(reserved))
            tag.putLongArray("Permanent",permanent.stream().mapToLong(BlockPos::asLong).sorted().toArray());
        tag.putLongArray("Reserved",reserved.stream().mapToLong(BlockPos::asLong).sorted().toArray());
        tag.putLongArray("Grown",grown.stream().mapToLong(BlockPos::asLong).sorted().toArray());
        if (op != null) {
            tag.putUUID("Operation",op.id);
            tag.putUUID("Owner",op.owner);
            tag.putUUID("Rig",op.rig);
            tag.putLong("Source",op.source.asLong());
            tag.putLong("Target",op.target.asLong());
            tag.putString("Material",key(op.material));
            if (pending()) tag.put("Cargo",cargo.save());
        }
        return tag;
    }

    void read(CompoundTag tag) { read(tag,null); }

    void read(CompoundTag tag, FlexRig rig) {
        initial = false;
        stock = tag.contains("Stock") ? StormReserve.read(tag.getCompound("Stock"),rig==null ? null : rig.id())
                : new StormReserve();
        rack = CarryRack.read(tag);
        toStock = tag.getBoolean("ToStock");
        toRepair = tag.getBoolean("ToRepair");
        require(!(toStock && toRepair),"台账模式冲突");
        if (tag.isEmpty()) return;
        java.util.function.Predicate<BlockPos> inside = rig==null ? p -> Workshop.contains(p,true) : rig::contains;
        tissue.read(tag.getCompound("Tissue"),inside);
        reserved.clear();
        permanent.clear();
        grown.clear();
        op = null;
        cargo = null;
        receipt = null;
        require(tag.contains("Reserved",Tag.TAG_LONG_ARRAY) && tag.contains("Grown",Tag.TAG_LONG_ARRAY),
                "吸附记录缺失");
        for (long p : tag.getLongArray("Reserved")) reserved.add(BlockPos.of(p));
        if (tag.contains("Permanent",Tag.TAG_LONG_ARRAY)) {
            for (long p : tag.getLongArray("Permanent")) permanent.add(BlockPos.of(p));
            require(reserved.containsAll(permanent),"预留记录不一致");
        } else permanent.addAll(reserved); // Old saves cannot distinguish construction and reservations.
        for (long p : tag.getLongArray("Grown")) grown.add(BlockPos.of(p));
        stage = Stage.valueOf(tag.getString("Stage"));
        require(!toStock || stage==Stage.HELD || stage==Stage.PREPARED || stage==Stage.REFUNDING,"入仓凭据阶段错误");
        require(!toRepair || stage==Stage.HELD || stage==Stage.PREPARED || stage==Stage.INSTALLING || stage==Stage.REFUNDING,"修复凭据阶段错误");
        if (stage == Stage.EMPTY) return;
        require(stage!=Stage.STORED || stock.size()!=0,"缺失已吞入物料");
        var block = BuiltInRegistries.BLOCK.getOptional(net.minecraft.resources.ResourceLocation.parse(tag.getString("Material")))
                .filter(BlockCargo::supports)
                .orElseThrow(() -> new IllegalArgumentException("未知吸附材料"));
        require(tag.contains("Source",Tag.TAG_LONG) && tag.contains("Target",Tag.TAG_LONG), "吸附坐标缺失");
        op = new Transfer(tag.getUUID("Operation"),tag.getUUID("Owner"),tag.getUUID("Rig"),
                BlockPos.of(tag.getLong("Source")),BlockPos.of(tag.getLong("Target")),block);
        require(stage==Stage.CARRIED || !rack.contains(op.id),"同一材料不能同时属于手持和转移记录");
        if (pending()) {
            cargo = tag.contains("Cargo") ? BlockCargo.read(tag.getCompound("Cargo")) : BlockCargo.legacy(block);
            require(cargo.state().is(block),"台账材料与载荷不一致");
            require(!toRepair || BeamExcavation.natural(cargo.state()),"修复载荷必须是天然实心材料");
        }
    }
}
