package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Authorized workshop swallow stores first, then spends one leftover on a READY wound. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TissueSwallowRepairTests {
    private static final BlockPos SITE = new BlockPos(19,1,1);
    private static final BlockPos NATIVE_AIR = new BlockPos(19,1,0);
    private static final int CUT = 21;
    private static final BlockPos DISTAL = new BlockPos(23,1,4);
    private static final BlockPos DISTAL_TISSUE = new BlockPos(24,1,4);

    @GameTest(template = "joint",timeoutTicks = 540)
    public static void swallowPreferRepair(GameTestHelper h) { exercise(h,496,Mode.PREFER); }

    @GameTest(template = "joint",timeoutTicks = 540)
    public static void swallowNoWoundStored(GameTestHelper h) { exercise(h,497,Mode.STORE); }

    @GameTest(template = "joint",timeoutTicks = 540)
    public static void swallowNbtHeld(GameTestHelper h) { exercise(h,498,Mode.NBT); }

    @GameTest(template = "joint",timeoutTicks = 620)
    public static void swallowPreferRejected(GameTestHelper h) { exercise(h,499,Mode.REJECT); }

    @GameTest(template = "joint",timeoutTicks = 620)
    public static void swallowDisconnectedRejected(GameTestHelper h) { exercise(h,501,Mode.DISCONNECT); }

    @GameTest(template = "joint",timeoutTicks = 700)
    public static void swallowPostArrivalPermission(GameTestHelper h) { exercise(h,502,Mode.AFTER_PERMISSION); }

    @GameTest(template = "joint",timeoutTicks = 700)
    public static void swallowPostArrivalDisconnect(GameTestHelper h) { exercise(h,503,Mode.AFTER_DISCONNECT); }

    @GameTest(template = "joint")
    public static void swallowStoredMissingStockRejected(GameTestHelper h) {
        var tag = new CompoundTag();
        tag.putString("Stage","STORED");
        tag.putLongArray("Reserved",new long[0]);
        tag.putLongArray("Grown",new long[]{new BlockPos(19,1,0).asLong()});
        var copy = new GrowthLedger((c,l) -> {});
        try {
            copy.read(tag);
            h.fail("STORED save without Stock or StockSpent was accepted");
        } catch (IllegalStateException expected) {
            h.assertTrue(expected.getMessage()!=null && expected.getMessage().contains("缺失已吞入物料"),
                    "Wrong rejection: "+expected.getMessage());
        }
        LogUtils.getLogger().info("FLEX_SWALLOW_REPAIR storedMissingStock=rejected grown=unrelated");
        h.succeed();
    }

    private enum Mode { PREFER, STORE, NBT, REJECT, DISCONNECT, AFTER_PERMISSION, AFTER_DISCONNECT }

    private static void exercise(GameTestHelper h,int index,Mode mode) {
        new StormIntakeTests.Test(h,index) {
            final BlockPos target = origin.offset(SITE);
            final BlockPos nativeAt = origin.offset(NATIVE_AIR);
            final List<BlockPos> gap = new ArrayList<>();
            int occupied, age;
            boolean flying, primed;

            void refresh() { ledger.read(rig.growth.save(),rig); }
            void persist() { rig.growth.read(ledger.save(),rig); }

            void openWound(BlockPos local) {
                grid.removeBlock(origin.offset(local),false);
                rig.growth.protect(local);
                refresh();
            }

            void restockSource() {
                world.setBlockAndUpdate(source,Blocks.GRANITE.defaultBlockState());
                look();
            }

            boolean stored() {
                return ledger.save().getString("Stage").equals("STORED") && displays().isEmpty();
            }

            void startSwallow(VolumeAccess ctx) {
                intake.start(ctx,source,source,true);
                flying = true;
            }

            void sever() {
                gap.clear();
                for (int y = Workshop.MIN.getY(); y <= Workshop.MAX.getY(); y++)
                    for (int z = Workshop.MIN.getZ(); z <= Workshop.MAX.getZ(); z++) {
                        var local = new BlockPos(CUT,y,z);
                        var at = origin.offset(local);
                        if (grid.isEmptyBlock(at)) continue;
                        gap.add(local);
                        grid.removeBlock(at,false);
                        if (rig.growth.tissue.registered(local)) rig.growth.reserve(rig,local,local);
                    }
                h.assertTrue(gap.size()>=8,"Cut plane missed the load path");
                refresh();
            }

            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    refresh();
                    look();
                    occupied = rig.projected().cells.occupied().size();
                    return false;
                }
                if (!primed) {
                    refresh();
                    if (mode==Mode.DISCONNECT) {
                        sever();
                        grid.removeBlock(origin.offset(DISTAL),false);
                        rig.growth.protect(DISTAL);
                        refresh();
                    } else if (mode!=Mode.STORE) openWound(SITE);
                    if (mode==Mode.NBT) {
                        var chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.WEST);
                        world.setBlockAndUpdate(source,chest);
                        ((ChestBlockEntity)world.getBlockEntity(source)).setItem(3,new ItemStack(Items.DIAMOND,5));
                        look();
                    }
                    primed = true;
                    return false;
                }
                if (flying) {
                    intake.tick(rig,world,grid);
                    if (!stored()) {
                        h.assertTrue(frame<500,"Swallow stalled "+intake.status());
                        return false;
                    }
                    flying = false;
                    persist();
                    refresh();
                }
                return switch (mode) {
                    case PREFER -> prefer(ctx);
                    case STORE -> store(ctx);
                    case NBT -> nbt(ctx);
                    case REJECT -> reject(ctx);
                    case DISCONNECT -> disconnect(ctx);
                    case AFTER_PERMISSION -> afterArrival(ctx,false);
                    case AFTER_DISCONNECT -> afterArrival(ctx,true);
                };
            }

            boolean prefer(VolumeAccess ctx) {
                if (age==0) {
                    h.assertTrue(ledger.tissue.damaged(SITE) && grid.isEmptyBlock(target)
                            && ledger.front(rig,SITE).reason()==WoundFront.Reason.READY,
                            "Registered wound was not ready");
                    startSwallow(ctx);
                    age++;
                    return false;
                }
                if (age==1) {
                    h.assertTrue(world.isEmptyBlock(source) && grid.getBlockState(target).is(Blocks.GRANITE)
                            && ledger.stock().size()==0 && ledger.tissue.assimilated(SITE)
                            && !ledger.tissue.damaged(SITE),
                            "Swallowed leftover did not fill the registered wound");
                    age++;
                    return false;
                }
                h.assertTrue(rig.projected().cells.getBlockState(SITE).is(Blocks.GRANITE)
                        && rig.projected().cells.surface().getBlockState(SITE).is(ShellBlocks.STORM.get())
                        && rig.growth.tissue.covered().contains(SITE) && !rig.growth.tissue.damaged(SITE)
                        && rig.growth.stock().size()==0 && rig.projected().cells.occupied().size()==occupied,
                        "Prefer repair missing after refresh");
                var copy = new GrowthLedger((c,l) -> {});
                copy.read(rig.growth.save(),rig);
                h.assertTrue(copy.stock().size()==0 && copy.tissue.assimilated(SITE)
                        && !copy.tissue.damaged(SITE) && grid.getBlockState(target).is(Blocks.GRANITE)
                        && !copy.healFromStock(ctx),"Reload copied leftover or lost the fill");
                LogUtils.getLogger().info(
                        "FLEX_SWALLOW_REPAIR preferRepair=filled source=0 stock=0 assimilated=1 shell=storm_block occupied={} reload=ok",
                        occupied);
                return true;
            }

            boolean store(VolumeAccess ctx) {
                if (age==0) {
                    startSwallow(ctx);
                    age++;
                    return false;
                }
                h.assertTrue(world.isEmptyBlock(source) && ledger.stock().size()==1
                        && ledger.stock().count(Blocks.GRANITE.defaultBlockState())==1
                        && ledger.tissue.wounds().isEmpty() && grid.isEmptyBlock(nativeAt)
                        && grid.isEmptyBlock(origin.offset(new BlockPos(27,1,0)))
                        && rig.projected().cells.occupied().size()==occupied,
                        "No-wound swallow left stock or filled a growth site");
                LogUtils.getLogger().info(
                        "FLEX_SWALLOW_REPAIR noWoundStored=1 wound=empty growth=empty occupied={}",occupied);
                return true;
            }

            boolean nbt(VolumeAccess ctx) {
                if (age==0) {
                    h.assertTrue(ledger.tissue.damaged(SITE) && grid.isEmptyBlock(target)
                            && ledger.front(rig,SITE).reason()==WoundFront.Reason.READY,
                            "Registered wound was not ready");
                    startSwallow(ctx);
                    age++;
                    return false;
                }
                h.assertTrue(world.isEmptyBlock(source) && ledger.stock().size()==1 && ledger.stock().packed()==1
                        && grid.isEmptyBlock(target) && ledger.tissue.damaged(SITE)
                        && ledger.front(rig,SITE).reason()==WoundFront.Reason.READY
                        && rig.projected().cells.occupied().size()==occupied-1,
                        "NBT cargo repaired a wound or left the warehouse");
                LogUtils.getLogger().info(
                        "FLEX_SWALLOW_REPAIR nbtHeld=1 packed=1 wound=empty stock=1");
                return true;
            }

            boolean disconnect(VolumeAccess ctx) {
                if (age==0) {
                    var links = rig.connectivity();
                    h.assertTrue(!links.driveable() && !links.rooted(DISTAL_TISSUE)
                            && ledger.tissue.damaged(DISTAL) && grid.isEmptyBlock(origin.offset(DISTAL))
                            && ledger.front(rig,DISTAL).reason()==WoundFront.Reason.DISCONNECTED,
                            "Distal wound was not disconnected");
                    age++;
                    return false;
                }
                deny(() -> intake.start(ctx,source,source,true));
                h.assertTrue(world.getBlockState(source).is(Blocks.GRANITE) && ledger.stock().size()==0
                        && grid.isEmptyBlock(origin.offset(DISTAL)) && ledger.tissue.damaged(DISTAL)
                        && ledger.front(rig,DISTAL).reason()==WoundFront.Reason.DISCONNECTED,
                        "Disconnected arm stored or repaired swallowed leftover");
                LogUtils.getLogger().info(
                        "FLEX_SWALLOW_REPAIR disconnected=DISCONNECTED stock=0 wound=empty source=kept");
                return true;
            }

            boolean reject(VolumeAccess ctx) {
                switch (age++) {
                    case 0 -> {
                        h.assertTrue(ledger.tissue.damaged(SITE) && grid.isEmptyBlock(target)
                                && ledger.front(rig,SITE).reason()==WoundFront.Reason.READY
                                && ledger.stock().size()==0,"Reject setup wound was not ready");
                        grid.setBlockAndUpdate(target,Blocks.GLASS.defaultBlockState());
                        ledger.protect(SITE);
                        persist();
                    }
                    case 1 -> {
                        refresh();
                        h.assertTrue(ledger.front(rig,SITE).reason()==WoundFront.Reason.GLASS,
                                "Glass wound was not lined");
                        restockSource();
                        startSwallow(ctx);
                    }
                    case 2 -> {
                        h.assertTrue(grid.getBlockState(target).is(Blocks.GLASS) && ledger.stock().size()==1,
                                "Glass consumed swallowed leftover");
                        grid.removeBlock(target,false);
                        ledger.protect(SITE);
                        persist();
                    }
                    case 3 -> {
                        refresh();
                        h.assertTrue(ledger.front(rig,SITE).reason()==WoundFront.Reason.READY,
                                "Wound did not reopen");
                        ledger.reserve(rig,SITE,SITE);
                        persist();
                    }
                    case 4 -> {
                        refresh();
                        h.assertTrue(ledger.front(rig,SITE).reason()==WoundFront.Reason.PROTECTED,
                                "Reserved wound was not protected");
                        restockSource();
                        startSwallow(ctx);
                    }
                    case 5 -> {
                        h.assertTrue(grid.isEmptyBlock(target) && ledger.stock().size()==2
                                && ledger.front(rig,SITE).reason()==WoundFront.Reason.PROTECTED,
                                "Reserved cell consumed swallowed leftover");
                        var other = neighbour();
                        h.assertTrue(other!=null,"Missing neighbour tissue");
                        grid.removeBlock(origin.offset(other),false);
                        ledger.protect(other);
                        persist();
                    }
                    case 6 -> {
                        refresh();
                        var other = readyNeighbour();
                        h.assertTrue(other!=null,"Neighbour wound was not ready");
                        grid.setBlockAndUpdate(origin.offset(other),Blocks.STONE.defaultBlockState());
                        persist();
                    }
                    case 7 -> {
                        refresh();
                        var other = occupiedWound();
                        h.assertTrue(other!=null && ledger.front(rig,other).reason()==WoundFront.Reason.OCCUPIED
                                && !ledger.tissue.assimilated(other),"Player fill was not occupied");
                        restockSource();
                        startSwallow(ctx);
                    }
                    case 8 -> {
                        var other = occupiedWound();
                        h.assertTrue(other!=null && grid.getBlockState(origin.offset(other)).is(Blocks.STONE)
                                && ledger.stock().size()==3 && !ledger.tissue.assimilated(other),
                                "Player fill consumed swallowed leftover");
                        grid.removeBlock(origin.offset(other),false);
                        ledger.protect(other);
                        persist();
                    }
                    case 9 -> {
                        refresh();
                        var other = readyNeighbour();
                        h.assertTrue(other!=null,"Player fill did not reopen");
                        var veto = new GrowthTests.PlaceVeto(player,origin.offset(other),false);
                        NeoForge.EVENT_BUS.register(veto);
                        restockSource();
                        intake.start(ctx,source,source,true);
                        try {
                            for (int i=0;i<110 && !stored();i++) intake.tick(rig,world,grid);
                        } finally { NeoForge.EVENT_BUS.unregister(veto); }
                        persist();
                        refresh();
                        h.assertTrue(veto.calls==1 && grid.isEmptyBlock(origin.offset(other))
                                && ledger.stock().size()==4 && ledger.tissue.damaged(other),
                                "Write failure left material in both warehouse and world");
                        ledger.reserve(rig,other,other);
                        persist();
                    }
                    case 10 -> {
                        refresh();
                        var other = reservedNeighbour();
                        h.assertTrue(other!=null && ledger.front(rig,other).reason()==WoundFront.Reason.PROTECTED,
                                "Neighbour wound was not reserved before native-air swallow");
                        h.assertTrue(!ledger.tissue.registered(NATIVE_AIR) && grid.isEmptyBlock(nativeAt),
                                "Native air was registered");
                        restockSource();
                        startSwallow(ctx);
                    }
                    case 11 -> {
                        h.assertTrue(grid.isEmptyBlock(nativeAt) && ledger.stock().size()==5
                                && !ledger.tissue.registered(NATIVE_AIR),
                                "Native air consumed swallowed leftover");
                        restockSource();
                        intake.start(ctx,source,source,true);
                        admin = false;
                        intake.tick(rig,world,grid);
                        admin = true;
                        h.assertTrue(ledger.stock().size()==5 && ledger.save().getString("Stage").equals("HELD")
                                && displays().isEmpty(),"Permission loss stored or repaired");
                        ledger.refund(ctx);
                        persist();
                        refresh();
                        h.assertTrue(world.getBlockState(source).is(Blocks.GRANITE) && ledger.stock().size()==5
                                && !ledger.save().getString("Stage").equals("HELD"),
                                "Refund did not restore granite or left HELD");
                        LogUtils.getLogger().info(
                                "FLEX_SWALLOW_REPAIR glass=blocked reserved=blocked playerFill=blocked placeVeto=rollback nativeAir=blocked permission=held stock=5 refund=granite");
                        return true;
                    }
                    default -> h.fail("Unexpected reject step");
                }
                return false;
            }

            boolean afterArrival(VolumeAccess ctx,boolean dropLink) {
                switch (age++) {
                    case 0 -> {
                        h.assertTrue(ledger.tissue.damaged(SITE) && grid.isEmptyBlock(target)
                                && ledger.front(rig,SITE).reason()==WoundFront.Reason.READY,
                                "Post-arrival wound was not ready");
                        grid.setBlockAndUpdate(target,Blocks.GLASS.defaultBlockState());
                        ledger.protect(SITE);
                        persist();
                    }
                    case 1 -> {
                        refresh();
                        h.assertTrue(ledger.front(rig,SITE).reason()==WoundFront.Reason.GLASS,
                                "Glass wound was not lined before first swallow");
                        startSwallow(ctx);
                    }
                    case 2 -> {
                        h.assertTrue(grid.getBlockState(target).is(Blocks.GLASS) && ledger.stock().size()==1
                                && world.isEmptyBlock(source),"First swallow did not stay in stock");
                        grid.removeBlock(target,false);
                        ledger.protect(SITE);
                        persist();
                    }
                    case 3 -> {
                        refresh();
                        h.assertTrue(ledger.front(rig,SITE).reason()==WoundFront.Reason.READY
                                && grid.isEmptyBlock(target),"Wound did not reopen after stock arrival");
                        if (dropLink) disconnected = true;
                        else admin = false;
                        intake.tick(rig,world,grid);
                        h.assertTrue(ledger.stock().size()==1 && grid.isEmptyBlock(target)
                                && ledger.tissue.damaged(SITE) && displays().isEmpty()
                                && world.isEmptyBlock(source),
                                "Post-arrival permission loss spent stock or duplicated material");
                        admin = true;
                        disconnected = false;
                        grid.setBlockAndUpdate(target,Blocks.GLASS.defaultBlockState());
                        ledger.protect(SITE);
                        persist();
                    }
                    case 4 -> {
                        refresh();
                        restockSource();
                        world.setBlockAndUpdate(source.above(),Blocks.GRANITE.defaultBlockState());
                        look();
                        intake.start(ctx,source,source.above(),true);
                        flying = true;
                    }
                    case 5 -> {
                        // First cell of the two-block column has arrived; stop before the second debit.
                        h.assertTrue(ledger.stock().size()==2 && grid.getBlockState(target).is(Blocks.GLASS)
                                && (world.isEmptyBlock(source) ^ world.isEmptyBlock(source.above())),
                                "Multi-swallow did not store the first leftover");
                        if (dropLink) disconnected = true;
                        else admin = false;
                        intake.tick(rig,world,grid);
                        persist();
                        refresh();
                        int remaining = (world.getBlockState(source).is(Blocks.GRANITE) ? 1 : 0)
                                + (world.getBlockState(source.above()).is(Blocks.GRANITE) ? 1 : 0);
                        h.assertTrue(ledger.stock().size()==2 && remaining==1
                                && grid.getBlockState(target).is(Blocks.GLASS) && displays().isEmpty(),
                                "Mid-swallow permission loss stored twice or duplicated material");
                        grid.removeBlock(target,false);
                        ledger.protect(SITE);
                        persist();
                    }
                    case 6 -> {
                        refresh();
                        h.assertTrue(ledger.stock().size()==2 && grid.isEmptyBlock(target)
                                && ledger.tissue.damaged(SITE)
                                && ledger.front(rig,SITE).reason()==WoundFront.Reason.READY,
                                "Wound closed or stock changed after mid-swallow loss");
                        admin = true;
                        disconnected = false;
                        LogUtils.getLogger().info(dropLink
                                ? "FLEX_SWALLOW_REPAIR postArrival=disconnect stock=2 wound=open remaining=1"
                                : "FLEX_SWALLOW_REPAIR postArrival=permission stock=2 wound=open remaining=1");
                        return true;
                    }
                    default -> h.fail("Unexpected post-arrival step");
                }
                return false;
            }

            BlockPos neighbour() {
                for (var face : Direction.values()) {
                    var p = SITE.relative(face);
                    if (ledger.tissue.registered(p) && !ledger.tissue.damaged(p)) return p;
                }
                return null;
            }

            BlockPos occupiedWound() {
                for (var face : Direction.values()) {
                    var p = SITE.relative(face);
                    if (grid.getBlockState(origin.offset(p)).is(Blocks.STONE) && ledger.tissue.damaged(p)) return p;
                }
                return null;
            }

            BlockPos readyNeighbour() {
                for (var face : Direction.values()) {
                    var p = SITE.relative(face);
                    if (grid.isEmptyBlock(origin.offset(p)) && ledger.tissue.damaged(p)
                            && ledger.front(rig,p).reason()==WoundFront.Reason.READY) return p;
                }
                return null;
            }

            BlockPos reservedNeighbour() {
                for (var face : Direction.values()) {
                    var p = SITE.relative(face);
                    if (ledger.tissue.damaged(p) && ledger.front(rig,p).reason()==WoundFront.Reason.PROTECTED)
                        return p;
                }
                return null;
            }
        }.run(560);
    }
}
