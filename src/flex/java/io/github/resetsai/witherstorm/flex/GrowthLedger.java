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
    private boolean toStock;
    // Written only when healFromStock spends the last warehouse unit while Stage is STORED.
    private boolean stockSpent;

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

    boolean healFromCargo(VolumeAccess ctx,BlockState material) {
        return repair(ctx,material,false);
    }

    boolean healFromStock(VolumeAccess ctx) {
        return !busy && !pending() && repair(ctx,stock.peekNatural(),true);
    }

    // The world and the ledger have independent writers. Confirm the chunk first,
    // then charge exactly one owner. A rejected receipt must undo BOTH writers.
    private boolean repair(VolumeAccess ctx,BlockState material,boolean fromStock) {
        if (busy || pending() || material==null || !TissueRepair.authorized(ctx)) return false;
        busy=true;
        try {
            var before=save();
            var installed=TissueRepair.installStock(this,ctx,material);
            if (installed==null) return false;
            var target=installed.local();
            try {
                GrowthChunk.confirm(ctx.grid(),ctx.address(target),installed.state());
                require(TissueRepair.authorized(ctx),"修补授权已变更");
                if (fromStock) {
                    stock.take(material);
                    if (stage==Stage.STORED && stock.size()==0) stockSpent=true;
                }
                tissue.assimilate(ctx.rig(),target,installed.state());
                grown.add(target);
                ctx.rig().setDirty();
                checkpoint.persist(ctx,this);
            } catch (RuntimeException failure) {
                try {
                    rollbackRepair(ctx,installed,before);
                } catch (RuntimeException unconfirmed) {
                    failure.addSuppressed(unconfirmed);
                }
                throw failure;
            }
            LogUtils.getLogger().info("{} rig={} target={} block={} stock={}",
                    fromStock?"FLEX_STOCK_REPAIR":"FLEX_RING_REPAIR",ctx.rig().id(),
                    target.toShortString(),installed.state().getBlock(),stock.size());
            return true;
        } finally {
            busy=false;
        }
    }

    private void rollbackRepair(VolumeAccess ctx,TissueRepair installed,CompoundTag before) {
        var at=ctx.address(installed.local());
        var grid=ctx.grid();
        require(grid.isPositionEntityTicking(at) && !grid.restoringBlockSnapshots
                && !grid.captureBlockSnapshots && grid.getBlockEntity(at)==null,"修复目标不再可回滚");
        if (grid.getBlockState(at)==installed.state()) {
            grid.restoringBlockSnapshots=true;
            try {
                require(grid.setBlock(at,Blocks.AIR.defaultBlockState(),Block.UPDATE_ALL|Block.UPDATE_SUPPRESS_DROPS),
                        "修复回滚不明确");
            } finally {
                grid.restoringBlockSnapshots=false;
            }
        }
        require(grid.getBlockState(at).is(Blocks.AIR),"第三方替换了修复目标，保留现场");
        read(before,ctx.rig());
        ctx.rig().setDirty();
        GrowthChunk.confirm(grid,at,Blocks.AIR.defaultBlockState());
        require(tissue.damaged(installed.local()) && !tissue.assimilated(installed.local()),
                "修复回滚后仍双持有");
        checkpoint.persist(ctx,this);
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
        transfer(ctx,source,true,java.util.Objects.requireNonNull(check),store);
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

    boolean intercept(VolumeAccess ctx, Flight ticket, java.util.function.BooleanSupplier visible) {
        // ADR 0013: bare-hand grab is retired. Existing carried parcels may still be placed.
        return false;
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

    private String transfer(VolumeAccess ctx, BlockPos source, boolean coat, Consumer<BlockPos> flight) {
        return transfer(ctx,source,coat,flight,false);
    }

    private String transfer(VolumeAccess ctx, BlockPos source, boolean coat, Consumer<BlockPos> flight,boolean store) {
        require(!busy && !pending(), "已有未结转移，请先恢复");
        busy = true;
        try {
            GrowthRules.sourceAccess(ctx,source);
            var material = ctx.world().getBlockState(source).getBlock();
            var sourceBox = ctx.world().getBlockEntity(source);
            var selected = flight == null ? BlockCargo.legacy(material) : BlockCargo.capture(ctx.world(),source);
            GrowthRules.source(ctx,source,selected,flight != null);
            BlockPos local;
            if (coat) {
                var site = CoatSite.nearest(ctx,grown);
                local = site.target();
                // Store still checks chunks, sight, pistons and attachment. Only the intact
                // 3×3 panel and its reservations are skipped, because nothing is placed there.
                String reason = site.conflict(ctx,reserved,grown,store?tissue:null);
                if (reason != null) throw new IllegalStateException("最近的外表面 " + local.toShortString() + " · " + reason);
            } else local = next(ctx);
            require(ctx.permits(local,VolumeActionEvent.Operation.ABSORB), "目标禁止吸附");
            require(!NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(ctx.world(),source,
                    selected.state(),ctx.player())).isCanceled(), "来源拒绝移除");
            GrowthRules.source(ctx,source,selected,flight != null);
            require(admitted(ctx,local,store), "附着位置已变化");
            if (flight != null) flight.accept(local);
            require(ctx.world().hasChunkAt(source) && ctx.world().getBlockEntity(source)==sourceBox,
                    "来源容器已替换，停止吸附");
            op = new Transfer(UUID.randomUUID(),ctx.player().getUUID(),ctx.rig().id(),
                    source.immutable(),local,material);
            cargo = selected;
            toStock = store;
            record(ctx, Stage.PREPARED);
            GrowthRules.source(ctx,source,selected,flight != null);
            require(admitted(ctx,local,store), "附着位置已变化");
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
        require(op.owner.equals(ctx.player().getUUID()) && op.rig.equals(ctx.rig().id())
                && GrowthRules.slot(ctx.rig(),op.target) && ctx.grid().isPositionEntityTicking(ctx.address(op.target)),
                "操作员、结构或目标区域不可用");
    }

    private boolean admitted(VolumeAccess ctx, BlockPos local, boolean store) {
        return store ? storeLanding(ctx,local) : GrowthRules.candidate(ctx,local,reserved,grown);
    }

    /** Store still needs a reachable empty ingress cell. The coat panel itself is not a placement target. */
    private boolean storeLanding(VolumeAccess ctx, BlockPos local) {
        if (!GrowthRules.slot(ctx.rig(),local) || reserved.contains(local) || grown.contains(local)) return false;
        var site = CoatSite.at(ctx.rig(),local);
        if (site != null) return site.conflict(ctx,reserved,grown,tissue) == null;
        var at = ctx.address(local);
        return ctx.grid().isPositionEntityTicking(at) && ctx.grid().isEmptyBlock(at)
                && ctx.grid().getBlockEntity(at)==null && GrowthRules.clear(ctx,local);
    }

    private void canInstall(VolumeAccess ctx) {
        verify(ctx);
        require(ctx.world().isEmptyBlock(op.source) && admitted(ctx,op.target,toStock),
                "来源、目标或支撑已变化，材料仍在暂存");
        if (!toStock) cargo.destination(ctx.grid(),ctx.address(op.target));
    }

    private String install(VolumeAccess ctx, Runnable check) {
        canInstall(ctx);
        require(ctx.permits(op.target,VolumeActionEvent.Operation.ABSORB), "权限已变化，材料仍在暂存");
        canInstall(ctx);
        if (check != null) check.run();
        if (toStock) {
            // The ingress is a real, accessible empty cell; no material is placed at it.
            // The old HELD payload and the new reserve commit share the same saved root.
            require(stage==Stage.HELD && ctx.player().isCreative(),"入仓操作或权限已变更");
            stock.add(cargo,op.rig,StormReserve.directory(ctx.world(),op.rig));
            stockSpent = false;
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
        require(!grown.contains(op.target) && !ctx.grid().getBlockState(ctx.address(op.target)).is(op.material),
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
            require(ctx.world().isEmptyBlock(op.source) && cargo.matches(ctx.grid(),at)
                    && !reserved.contains(op.target), "目标交付状态不明确，暂停核账");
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
        if (stockSpent) tag.putBoolean("StockSpent",true);
        if (toStock) tag.putBoolean("ToStock",true);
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
        stockSpent = tag.getBoolean("StockSpent");
        rack = CarryRack.read(tag);
        toStock = tag.getBoolean("ToStock");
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
        if (stage == Stage.EMPTY) return;
        // STORED means the last arrival entered the warehouse. Prefer-repair may spend the last unit
        // only when healFromStock wrote StockSpent; unrelated grown cells are not a credential.
        require(stage!=Stage.STORED || stock.size()!=0 || stockSpent,"缺失已吞入物料");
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
        }
    }
}
