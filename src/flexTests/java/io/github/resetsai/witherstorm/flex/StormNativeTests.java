package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.inventory.BrewingStandMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.FurnaceBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormNativeTests {
    private static final BlockPos SITE_A=new BlockPos(-1926,109,138);
    private static final BlockPos SITE_B=SITE_A.offset(-1,0,4);

    private static StormNativePress press(UUID id,long tick,BlockPos site,BlockPos cell,long seq) {
        return new StormNativePress(id,0,tick,1,site,cell,Direction.UP,0,seq);
    }

    private static void shift(ServerPlayer actor,ChestMenu menu,int slot) {
        actor.connection.handleContainerClick(new ServerboundContainerClickPacket(menu.containerId,menu.getStateId(),
                slot,0,ClickType.QUICK_MOVE,ItemStack.EMPTY,new Int2ObjectOpenHashMap<>()));
    }

    private static int findSlot(ChestMenu menu,Item item,boolean playerInventory) {
        for (var s:menu.slots) if ((s.index>=27)==playerInventory && s.getItem().is(item)) return s.index;
        throw new AssertionError("缺少目标物品 "+item+" playerInventory="+playerInventory);
    }

    private static int count(Container c,Item item) {
        int total=0;
        for (int i=0;i<c.getContainerSize();i++) {
            var stack=c.getItem(i);
            if (stack.is(item)) total+=stack.getCount();
        }
        return total;
    }

    private static int totalAcross(Container box,ServerPlayer a,ServerPlayer b,Item item) {
        return count(box,item)+count(a.getInventory(),item)+count(b.getInventory(),item);
    }

    @GameTest(template="joint",timeoutTicks=100)
    public static void pressGateRespawnAndThrottle(GameTestHelper h) {
        var world=h.getLevel();
        var id=UUID.randomUUID();
        var a=PlayerFixture.make(world,"PressA");
        var b=PlayerFixture.make(world,"PressB");
        var head=SITE_A.above();
        h.assertTrue(!StormNativePress.admit(a,press(id,world.getGameTime(),SITE_A,head,0)),
                "Zero sequence accepted");
        h.assertTrue(!StormNativePress.admit(a,press(id,world.getGameTime(),SITE_A,head,-5)),
                "Negative sequence accepted");
        h.assertTrue(StormNativePress.admit(a,press(id,world.getGameTime(),SITE_A,head,1)),
                "First sequence rejected");
        h.assertTrue(!StormNativePress.admit(a,press(id,world.getGameTime(),SITE_A,head,2)),
                "Immediate next press bypassed 3-tick throttle");
        h.assertTrue(!StormNativePress.admit(a,press(id,world.getGameTime(),SITE_A,head,1)),
                "Replayed sequence accepted");
        h.assertTrue(StormNativePress.admit(b,press(id,world.getGameTime(),SITE_A,head,1)),
                "Separate player blocked by another player's gate");

        var respawned=PlayerFixture.connect(world,a.getGameProfile());
        respawned.setId(a.getId());
        h.assertTrue(respawned.equals(a) && respawned!=a,"Fixture did not reuse network ID");
        h.assertTrue(StormNativePress.admit(respawned,press(id,world.getGameTime(),SITE_A,head,1)),
                "Respawned player inherited stale gate via network ID");

        h.runAfterDelay(3,()->{
            h.assertTrue(!StormNativePress.admit(a,press(id,world.getGameTime(),SITE_A,head,1)),
                    "Replayed sequence accepted after throttle window");
            h.assertTrue(StormNativePress.admit(a,press(id,world.getGameTime(),SITE_A,head,2)),
                    "Valid sequence rejected after 3-tick throttle window");
            h.assertTrue(!StormNativePress.admit(a,press(id,world.getGameTime(),SITE_A,head,2)),
                    "Duplicate sequence accepted");
            h.succeed();
        });
    }

    @GameTest(template="joint",timeoutTicks=200)
    public static void dualPlayerCrossSliceContainer(GameTestHelper h) {
        var world=h.getLevel();
        if (!(world.getServer() instanceof GameTestServer)) throw new IllegalStateException("仅限 GameTestServer 运行");
        var rig=StormAssets.load().join();
        var volume=rig.design().volume();
        var palette=StormGenerator.states(volume);
        var id=UUID.randomUUID();
        var stage=new StormPacket(id,world.getGameTime(),BlockPos.ZERO,1,
                StormPacket.Mode.BIND,0,StormScore.idle(),StormScore.idle());
        var work=new StormWorkset(new StormSupport.Source(world,world,stage,rig.rest(),null));
        var head=SITE_A.above();
        var edits=new ArrayList<BlockPos>();
        var a=PlayerFixture.make(world,"DualA");
        var b=PlayerFixture.make(world,"DualB");
        var wrongBody=world.getServer().getLevel(Level.END);
        a.setPos(Vec3.atCenterOf(head).add(0,1.5,0));
        b.setPos(Vec3.atCenterOf(head).add(0,1.5,0));
        try {
            for (var site:new BlockPos[]{SITE_A,SITE_B}) {
                var halo=StormPatch.halo(StormSupport.area(site));
                for (int z=halo.z0();z<halo.z1();z++) for (int x=halo.x0();x<halo.x1();x++)
                    for (int y=halo.y0();y<halo.y1();y++) {
                        var pos=new BlockPos(x,y,z);
                        if (edits.contains(pos)) continue;
                        var state=palette[volume.stateAt(x,y,z)];
                        h.assertTrue(world.isEmptyBlock(pos),"Fixture not empty at "+pos);
                        if (!state.isAir()) {
                            edits.add(pos);
                            h.assertTrue(world.setBlock(pos,state,18),"Write arm at "+pos);
                        }
                    }
                var probe=EntityType.PIG.create(world);
                probe.setPos(Vec3.atCenterOf(site).add(0,1.3,0));
                work.update(stage,rig.rest());
                work.note(probe);
                work.update(stage,rig.rest());
            }
            var srcA=work.get(SITE_A);
            var srcB=work.get(SITE_B);
            h.assertTrue(srcA!=null && srcB!=null && srcA!=srcB,
                    "Missing overlapping BIND windows");
            h.assertTrue(srcA.accepted.includes(head) && srcB.accepted.includes(head),"Head not in overlap");

            edits.add(head);
            var chunk=world.getChunkAt(head);

            // 1. Barrel: dual-player simultaneous open/transfer + OPEN state lifecycle + cross-slice matchesTarget
            world.setBlock(head,Blocks.BARREL.defaultBlockState(),18);
            work.invalidate(head);
            work.update(stage,rig.rest());
            var barrel=(RandomizableContainerBlockEntity)world.getBlockEntity(head);
            h.assertTrue(barrel!=null && !world.getBlockState(head).getValue(BarrelBlock.OPEN),"Barrel not closed initially");
            var closedA=srcA.accepted;
            var closedB=srcB.accepted;
            h.assertTrue(StormNativeAction.matchesTarget(closedA,closedB,srcB,world,chunk,head,barrel,false),
                    "Cross-slice barrel rejected while both slices match");

            barrel.setItem(0,new ItemStack(Items.DIAMOND,3));
            a.getInventory().setItem(0,new ItemStack(Items.COBBLESTONE,17));
            b.getInventory().setItem(0,new ItemStack(Items.EMERALD,5));

            a.openMenu(new SimpleMenuProvider((cid,inv,user)->new ChestMenu(MenuType.GENERIC_9x3,cid,inv,barrel,3),
                    barrel.getDisplayName()));
            h.assertTrue(world.getBlockState(head).getValue(BarrelBlock.OPEN),"Barrel did not open for player A");
            h.assertTrue(StormNativeAction.matchesTarget(closedA,closedA,srcA,world,chunk,head,barrel,true),
                    "justOpened bridge rejected barrel OPEN flip");
            h.assertTrue(!StormNativeAction.matchesTarget(closedA,closedB,srcB,world,chunk,head,barrel,false),
                    "Stale OPEN=false slice accepted without flipped bridge");

            work.invalidate(head);
            work.update(stage,rig.rest());
            var openA=srcA.accepted;
            var openB=srcB.accepted;
            h.assertTrue(StormNativeAction.matchesTarget(openA,openB,srcB,world,chunk,head,barrel,false),
                    "Cross-slice open barrel rejected after refresh");

            b.openMenu(new SimpleMenuProvider((cid,inv,user)->new ChestMenu(MenuType.GENERIC_9x3,cid,inv,barrel,3),
                    barrel.getDisplayName()));
            var menuA=(ChestMenu)a.containerMenu;
            var menuB=(ChestMenu)b.containerMenu;
            h.assertTrue(menuA!=menuB && menuA.getContainer()==barrel && menuB.getContainer()==barrel,
                    "Players did not share the same real BarrelBlockEntity");

            shift(a,menuA,findSlot(menuA,Items.COBBLESTONE,true));
            shift(b,menuB,findSlot(menuB,Items.EMERALD,true));
            shift(b,menuB,findSlot(menuB,Items.DIAMOND,false));
            h.assertTrue(count(barrel,Items.COBBLESTONE)==17 && count(barrel,Items.EMERALD)==5
                    && count(b.getInventory(),Items.DIAMOND)==3,"Dual-player barrel transfers wrong");
            h.assertTrue(totalAcross(barrel,a,b,Items.COBBLESTONE)==17
                    && totalAcross(barrel,a,b,Items.EMERALD)==5
                    && totalAcross(barrel,a,b,Items.DIAMOND)==3,"Barrel items not conserved");

            a.closeContainer();
            h.assertTrue(world.getBlockState(head).getValue(BarrelBlock.OPEN),
                    "Barrel closed prematurely while player B still viewing");
            b.closeContainer();
            h.assertTrue(!world.getBlockState(head).getValue(BarrelBlock.OPEN),
                    "Barrel stayed open after both players closed");
            barrel.clearContent();
            a.getInventory().clearContent();
            b.getInventory().clearContent();

            // 2. Chest: dual-player simultaneous open/transfer + cross-slice matchesTarget + strong negative controls
            world.setBlock(head,Blocks.CHEST.defaultBlockState(),18);
            work.invalidate(head);
            work.update(stage,rig.rest());
            var chest=(RandomizableContainerBlockEntity)world.getBlockEntity(head);
            h.assertTrue(chest!=null,"Chest BE missing");
            var chestA=srcA.accepted;
            var chestB=srcB.accepted;
            h.assertTrue(StormNativeAction.matchesTarget(chestA,chestB,srcB,world,chunk,head,chest,false),
                    "Cross-slice single chest rejected");

            // Negative controls on stream identity, source, and body
            var diffId=new StormSupport(UUID.randomUUID(),chestB.tick(),chestB.revision(),chestB.origin(),
                    chestB.frame(),chestB.cells(),chestB.epoch(),chestB.mode());
            var diffEpoch=new StormSupport(chestB.id(),chestB.tick(),chestB.revision(),chestB.origin(),
                    chestB.frame(),chestB.cells(),chestB.epoch()+1,chestB.mode());
            var diffMode=new StormSupport(chestB.id(),chestB.tick(),chestB.revision(),chestB.origin(),
                    chestB.frame(),chestB.cells(),chestB.epoch(),StormPacket.Mode.LIVE);
            var diffOrigin=new StormSupport(chestB.id(),chestB.tick(),chestB.revision(),chestB.origin().above(),
                    chestB.frame(),chestB.cells(),chestB.epoch(),chestB.mode());
            h.assertTrue(!StormNativeAction.matchesTarget(chestA,diffId,srcB,world,chunk,head,chest,false)
                    && !StormNativeAction.matchesTarget(chestA,diffEpoch,srcB,world,chunk,head,chest,false)
                    && !StormNativeAction.matchesTarget(chestA,diffMode,srcB,world,chunk,head,chest,false)
                    && !StormNativeAction.matchesTarget(chestA,diffOrigin,srcB,world,chunk,head,chest,false)
                    && !StormNativeAction.matchesTarget(chestA,chestB,null,world,chunk,head,chest,false)
                    && !StormNativeAction.matchesTarget(chestA,chestB,srcB,wrongBody,chunk,head,chest,false)
                    && !StormNativeAction.matchesTarget(chestA,null,srcB,world,chunk,head,chest,false),
                    "Negative control accepted mismatched stream/source/body");

            chest.setItem(0,new ItemStack(Items.GOLD_INGOT,4));
            a.getInventory().setItem(0,new ItemStack(Items.IRON_INGOT,11));
            b.getInventory().setItem(0,new ItemStack(Items.LAPIS_LAZULI,9));
            a.openMenu(new SimpleMenuProvider((cid,inv,user)->new ChestMenu(MenuType.GENERIC_9x3,cid,inv,chest,3),
                    chest.getDisplayName()));
            b.openMenu(new SimpleMenuProvider((cid,inv,user)->new ChestMenu(MenuType.GENERIC_9x3,cid,inv,chest,3),
                    chest.getDisplayName()));
            var cmA=(ChestMenu)a.containerMenu;
            var cmB=(ChestMenu)b.containerMenu;
            shift(a,cmA,findSlot(cmA,Items.IRON_INGOT,true));
            shift(b,cmB,findSlot(cmB,Items.LAPIS_LAZULI,true));
            shift(a,cmA,findSlot(cmA,Items.GOLD_INGOT,false));
            h.assertTrue(totalAcross(chest,a,b,Items.IRON_INGOT)==11
                    && totalAcross(chest,a,b,Items.LAPIS_LAZULI)==9
                    && totalAcross(chest,a,b,Items.GOLD_INGOT)==4
                    && count(a.getInventory(),Items.GOLD_INGOT)==4,"Chest items not conserved");
            a.closeContainer();
            b.closeContainer();

            // Negative controls: blocked lid & adjacent chest
            h.assertTrue(world.isEmptyBlock(head.above()),"Expected empty space above chest");
            edits.add(head.above());
            world.setBlock(head.above(),Blocks.STONE.defaultBlockState(),18);
            h.assertTrue(!StormNativeAction.matchesTarget(chestA,chestB,srcB,world,chunk,head,chest,false),
                    "Blocked chest lid accepted");
            world.setBlock(head.above(),Blocks.AIR.defaultBlockState(),18);

            var adj=Stream.of(head.east(),head.west(),head.north(),head.south())
                    .filter(world::isEmptyBlock).findFirst().orElseThrow();
            edits.add(adj);
            var unpaired=Blocks.CHEST.defaultBlockState()
                    .setValue(ChestBlock.TYPE,net.minecraft.world.level.block.state.properties.ChestType.LEFT);
            world.setBlock(adj,unpaired,18);
            h.assertTrue(!StormStorage.isolated(world,adj,unpaired),"Unpaired double-chest half accepted");
            world.setBlock(adj,Blocks.AIR.defaultBlockState(),18);

            // Negative control: stale/replaced BlockEntity instance
            var staleChest=chest;
            chest.clearContent();
            world.setBlock(head,Blocks.BARREL.defaultBlockState(),18);
            h.assertTrue(!StormNativeAction.matchesTarget(chestA,chestB,srcB,world,chunk,head,staleChest,false),
                    "Replaced BlockEntity instance accepted");
        } finally {
            a.closeContainer();
            b.closeContainer();
            var be=world.getBlockEntity(head);
            if (be instanceof Container c) c.clearContent();
            for (var p:edits) world.setBlock(p,Blocks.AIR.defaultBlockState(),18);
        }
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=200)
    public static void liveAttachmentsSliceHandoff(GameTestHelper h) {
        // Verify blacklist/capability held() accepts ordinary, redstone, and single-cell container blocks
        // while rejecting blacklisted, multi-cell, non-block, and component-patched items.
        for (var ok:new Item[]{Items.DIAMOND_BLOCK,Items.OAK_STAIRS,Items.GLASS,Items.OBSERVER,
                Items.COMPARATOR,Items.NOTE_BLOCK,Items.BARREL,Items.CHEST,Items.HOPPER,
                Items.DISPENSER,Items.DROPPER,Items.FURNACE,Items.BLAST_FURNACE,Items.SMOKER,
                Items.STONE,Items.LEVER,Items.REPEATER,Items.REDSTONE,Items.REDSTONE_LAMP,
                Items.REDSTONE_BLOCK,Items.LADDER,Items.OAK_DOOR})
            h.assertTrue(StormNativePress.held(new ItemStack(ok))>0,"Capability held() rejected "+ok);
        for (var bad:new Item[]{Items.COMMAND_BLOCK,Items.STRUCTURE_BLOCK,Items.JIGSAW,
                Items.BARRIER,Items.LIGHT,Items.END_PORTAL_FRAME,Items.SPAWNER,
                Items.WHITE_BED,Items.RESPAWN_ANCHOR,Items.SAND,Items.GRAVEL,
                Items.TRAPPED_CHEST,Items.DIAMOND_PICKAXE,Items.WATER_BUCKET})
            h.assertTrue(StormNativePress.held(new ItemStack(bad))==-1,"Blacklist/held() accepted "+bad);
        var renamed=new ItemStack(Items.HOPPER);
        renamed.set(DataComponents.CUSTOM_NAME,Component.literal("Spoofed"));
        h.assertTrue(StormNativePress.held(renamed)==-1,"Patched component stack accepted");

        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var volume=edits.volume();
        var siteA=new BlockPos(-949,-334,240);
        var siteB=new BlockPos(-945,-334,240);
        var boundsA=StormSupport.area(siteA);
        var boundsB=StormSupport.area(siteB);
        var baseA=edits.window(StormPatch.halo(boundsA));
        var baseB=edits.window(StormPatch.halo(boundsB));

        // Pick an authored-air cell directly on top of a solid group-2 arm cell inside both slices.
        BlockPos anchorCell=null;
        for (int z=236;z<=245 && anchorCell==null;z++)
            for (int x=-950;x<=-944 && anchorCell==null;x++)
                for (int y=-336;y<=-330;y++)
                    if (volume.stateAt(x,y,z)>0 && volume.groupAt(x,y,z)==2
                            && volume.stateAt(x,y+1,z)==0
                            && boundsA.contains(x,y+1,z) && boundsB.contains(x,y+1,z)) {
                        anchorCell=new BlockPos(x,y+1,z);
                        break;
                    }
        h.assertTrue(anchorCell!=null,"No overlap surface cell found on 2nd arm");
        var lever=Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE,AttachFace.FLOOR)
                .setValue(LeverBlock.FACING,Direction.EAST).setValue(LeverBlock.POWERED,false);
        var hopper=Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING,Direction.DOWN);
        var chest=Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.NORTH);
        var cellsA=StormFixtures.read(baseA,new long[]{
                StormFixtures.encode(anchorCell,lever,boundsA),
                StormFixtures.encode(anchorCell.east(),hopper,boundsA),
                StormFixtures.encode(anchorCell.east(2),chest,boundsA)
        },siteA);
        var cellsB=StormFixtures.read(baseB,new long[]{
                StormFixtures.encode(anchorCell,lever,boundsB),
                StormFixtures.encode(anchorCell.east(),hopper,boundsB),
                StormFixtures.encode(anchorCell.east(2),chest,boundsB)
        },siteB);
        h.assertTrue(cellsA!=null && cellsB!=null && !cellsA.parts.isEmpty() && !cellsB.parts.isEmpty(),
                "Failed to construct LIVE attachment slices");

        var id=UUID.randomUUID();
        var origin=new BlockPos(1000,480,160);
        var chain=new ArrayList<StormSupport>();
        StormChart prevChart=null;
        for (int t=2470;t<=2474;t++) {
            var frame=rig.frame(StormScore.sample(t,StormScore.idle()));
            var a=new StormSupport(id,t,2400,origin,frame,cellsA,0,StormPacket.Mode.LIVE);
            var b=new StormSupport(id,t,2400,origin,frame,cellsB,0,StormPacket.Mode.LIVE);
            h.assertTrue(StormJoin.paired(a,b),"LIVE paired rejected matching attachments at t="+t);
            var mat=StormFloor.material(a);
            h.assertTrue(mat!=null,"Missing material for LIVE attachment slice");
            var chart=new StormChart(a,mat);
            if (prevChart!=null) h.assertTrue(prevChart.positive(mat,chart),"Attachment fold at t="+t);
            prevChart=chart;
            chain.add(a);
        }
        // confirmedStep and nextFromSole must now accept valid LIVE chains with non-empty parts.
        h.assertTrue(StormSupport.confirmedStep(chain,chain.get(0),chain.get(1),chain.get(3))==chain.get(3),
                "confirmedStep rejected LIVE attachment chain");
        h.assertTrue(StormSupport.nextFromSole(chain,chain.get(0),chain.get(0),chain.get(4),2470,2470)==chain.get(4)
                || StormSupport.nextFromSole(chain,chain.get(0),chain.get(0),chain.get(4),2470,2470)==chain.get(3),
                "nextFromSole rejected LIVE attachment chain");

        // Negative control: mismatched lever state or missing attachment on slice B must fail paired().
        var flippedLever=lever.setValue(LeverBlock.POWERED,true);
        var mismatchB=StormFixtures.read(baseB,new long[]{
                StormFixtures.encode(anchorCell,flippedLever,boundsB),
                StormFixtures.encode(anchorCell.east(),hopper,boundsB),
                StormFixtures.encode(anchorCell.east(2),chest,boundsB)
        },siteB);
        var missingB=StormFixtures.read(baseB,new long[]{
                StormFixtures.encode(anchorCell,lever,boundsB),
                StormFixtures.encode(anchorCell.east(),hopper,boundsB)
        },siteB);
        var frame2470=rig.frame(StormScore.sample(2470,StormScore.idle()));
        var supA=new StormSupport(id,2470,2400,origin,frame2470,cellsA,0,StormPacket.Mode.LIVE);
        h.assertTrue(!StormJoin.paired(supA,new StormSupport(id,2470,2400,origin,frame2470,mismatchB,0,StormPacket.Mode.LIVE))
                && !StormJoin.paired(supA,new StormSupport(id,2470,2400,origin,frame2470,missingB,0,StormPacket.Mode.LIVE)),
                "paired() accepted mismatched attachment states");
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=260)
    public static void hopperAndRedstoneMovingArm(GameTestHelper h) {
        var world=h.getLevel();
        if (!(world.getServer() instanceof GameTestServer)) throw new IllegalStateException("仅限 GameTestServer 运行");
        var rig=StormAssets.load().join();
        var volume=rig.design().volume();
        var palette=StormGenerator.states(volume);
        var id=UUID.randomUUID();
        var live0=new StormPacket(id,2440,BlockPos.ZERO,1,
                StormPacket.Mode.LIVE,0,StormScore.idle(),StormScore.idle());
        var frame0=rig.rest();
        var work=new StormWorkset(new StormSupport.Source(world,world,live0,frame0,null));
        var edits=new ArrayList<BlockPos>();
        var forced=new ArrayList<ChunkPos>();
        var loaded=new HashSet<ChunkPos>();
        var player=PlayerFixture.make(world,"RedstoneA");
        var wrongBody=world.getServer().getLevel(Level.END);

        // Build a 3x3 stone deck anchored on SITE_A so hopper line (z=138) and redstone line (z=140)
        // stay separated by 1 air row and fully inside both SITE_A and SITE_B grids.
        var h1=new BlockPos(-1926,111,138);
        var h2=h1.east();
        var chestPos=h2.east();
        var leverPos=new BlockPos(-1926,111,140);
        var repeaterPos=leverPos.east();
        var lampPos=repeaterPos.east();
        var cleanup=new Runnable() {
            boolean done;
            @Override public void run() {
                if (done) return;
                done=true;
                for (var pos:new BlockPos[]{h1,h2,chestPos}) {
                    var be=world.getBlockEntity(pos);
                    if (be instanceof Container c) c.clearContent();
                }
                for (int i=edits.size()-1;i>=0;i--) world.setBlock(edits.get(i),Blocks.AIR.defaultBlockState(),18);
                for (var cp:forced) world.setChunkForced(cp.x,cp.z,false);
            }
        };

        try {
            for (var site:new BlockPos[]{SITE_A,SITE_B}) {
                var halo=StormPatch.halo(StormSupport.area(site));
                for (int cz=halo.z0()>>4;cz<=(halo.z1()-1)>>4;cz++)
                    for (int cx=halo.x0()>>4;cx<=(halo.x1()-1)>>4;cx++) {
                        var cp=new ChunkPos(cx,cz);
                        if (loaded.add(cp) && world.setChunkForced(cx,cz,true)) forced.add(cp);
                    }
                for (int z=halo.z0();z<halo.z1();z++) for (int x=halo.x0();x<halo.x1();x++)
                    for (int y=halo.y0();y<halo.y1();y++) {
                        var pos=new BlockPos(x,y,z);
                        if (edits.contains(pos)) continue;
                        var state=palette[volume.stateAt(x,y,z)];
                        h.assertTrue(world.isEmptyBlock(pos),"Fixture not empty at "+pos);
                        if (!state.isAir()) {
                            edits.add(pos);
                            h.assertTrue(world.setBlock(pos,state,18),"Write arm at "+pos);
                        }
                    }
            }

            // Place solid stone bases at y=110 (plus a deck bridge at (-1926,110,139) so both rows
            // share one face-connected group-2 attachment component anchored on SITE_A).
            var bases=new BlockPos[]{h1.below(),h2.below(),chestPos.below(),
                    new BlockPos(-1926,110,139),
                    leverPos.below(),repeaterPos.below(),lampPos.below()};
            for (var bpos:bases) {
                h.assertTrue(volume.stateAt(bpos.getX(),bpos.getY(),bpos.getZ())==0 && world.isEmptyBlock(bpos),
                        "Deck position occupied at "+bpos);
                edits.add(bpos);
                world.setBlock(bpos,Blocks.STONE.defaultBlockState(),18);
            }
            for (var tpos:new BlockPos[]{h1,h2,chestPos,leverPos,repeaterPos,lampPos}) {
                h.assertTrue(volume.stateAt(tpos.getX(),tpos.getY(),tpos.getZ())==0 && world.isEmptyBlock(tpos),
                        "Machine position occupied at "+tpos);
                edits.add(tpos);
            }
            world.setBlock(h1,Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING,Direction.EAST),18);
            world.setBlock(h2,Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING,Direction.EAST),18);
            world.setBlock(chestPos,Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.NORTH),18);
            world.setBlock(leverPos,Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE,AttachFace.FLOOR)
                    .setValue(LeverBlock.FACING,Direction.EAST),18);
            world.setBlock(repeaterPos,Blocks.REPEATER.defaultBlockState().setValue(RepeaterBlock.FACING,Direction.WEST),18);
            world.setBlock(lampPos,Blocks.REDSTONE_LAMP.defaultBlockState(),18);

            // Open both overlapping slices directly in LIVE mode with all 13 attachments present.
            work.update(live0,frame0);
            for (var site:new BlockPos[]{SITE_A,SITE_B}) {
                var probe=EntityType.PIG.create(world);
                probe.setPos(Vec3.atCenterOf(site).add(0,1.3,0));
                probe.setOnGround(true);
                work.note(probe);
                work.update(live0,frame0);
            }
            var srcA=work.get(SITE_A);
            var srcB=work.get(SITE_B);
            h.assertTrue(srcA!=null && srcB!=null && srcA!=srcB
                    && srcA.accepted!=null && srcB.accepted!=null,
                    "Missing overlapping LIVE arm slices with attachments");

            // Verify StormStorage & matchesTarget for real HopperBlockEntity across both slices.
            var firstHopper=(RandomizableContainerBlockEntity)world.getBlockEntity(h1);
            var secondHopper=(RandomizableContainerBlockEntity)world.getBlockEntity(h2);
            var destChest=(RandomizableContainerBlockEntity)world.getBlockEntity(chestPos);
            h.assertTrue(firstHopper!=null && secondHopper!=null && destChest!=null,"Missing machine BEs");
            h.assertTrue(StormStorage.accepts(world.getBlockState(h1))
                    && StormStorage.matches(world.getBlockState(h1),firstHopper)
                    && !StormStorage.matches(world.getBlockState(h1),destChest),
                    "Hopper storage check failed");
            var chunkH1=world.getChunkAt(h1);
            h.assertTrue(StormNativeAction.matchesTarget(srcA.accepted,srcB.accepted,srcB,world,chunkH1,h1,firstHopper,false)
                    && !StormNativeAction.matchesTarget(srcA.accepted,srcB.accepted,srcB,wrongBody,chunkH1,h1,firstHopper,false)
                    && StormJoin.paired(srcA.accepted,srcB.accepted),
                    "Cross-slice LIVE hopper verification failed");

            firstHopper.setItem(0,new ItemStack(Items.IRON_INGOT,3));
        } catch (RuntimeException | AssertionError e) {
            cleanup.run();
            throw e;
        }

        final int[] state={0,0}; // [phase, ticksInPhase]
        h.onEachTick(()->{
            try {
                if (state[0]==3) return;
                int t=state[1]++;
                var liveTick=2440+t;
                var liveStage=new StormPacket(id,liveTick,BlockPos.ZERO,1,
                        StormPacket.Mode.LIVE,0,StormScore.idle(),StormScore.idle());
                var frame=rig.frame(StormScore.sample(liveTick,StormScore.idle()));
                if (state[0]==0) {
                    if (!world.isPositionEntityTicking(h1) || !world.isPositionEntityTicking(lampPos)) return;
                    // Toggle lever ON once chunks are entity-ticking.
                    world.getBlockState(leverPos).useWithoutItem(world,player,
                            new BlockHitResult(Vec3.atCenterOf(leverPos),Direction.UP,leverPos,false));
                    state[0]=1;
                    return;
                }
                var first=(RandomizableContainerBlockEntity)world.getBlockEntity(h1);
                var second=(RandomizableContainerBlockEntity)world.getBlockEntity(h2);
                var dest=(RandomizableContainerBlockEntity)world.getBlockEntity(chestPos);
                var curA=work.get(SITE_A);
                var curB=work.get(SITE_B);
                if (curA!=null) curA.touched=world.getGameTime();
                if (curB!=null) curB.touched=world.getGameTime();
                if (state[0]==1) {
                    if (count(dest,Items.IRON_INGOT)<3 || !world.getBlockState(lampPos).getValue(RedstoneLampBlock.LIT)) return;
                    h.assertTrue(count(first,Items.IRON_INGOT)==0 && count(second,Items.IRON_INGOT)==0
                            && count(dest,Items.IRON_INGOT)==3,"Iron ingots not conserved on moving arm");
                    work.invalidate(h1);
                    work.invalidate(lampPos);
                    work.update(liveStage,frame);
                    var liveA=work.get(SITE_A);
                    var liveB=work.get(SITE_B);
                    h.assertTrue(liveA!=null && liveB!=null
                            && liveA.accepted!=null && liveB.accepted!=null
                            && liveA.accepted.realState(lampPos).getValue(RedstoneLampBlock.LIT)
                            && liveB.accepted.realState(lampPos).getValue(RedstoneLampBlock.LIT)
                            && StormJoin.paired(liveA.accepted,liveB.accepted),
                            "LIT lamp state failed to pair across LIVE slices");
                    // Toggle lever OFF and verify lamp turns off while chest keeps all 3 ingots.
                    world.getBlockState(leverPos).useWithoutItem(world,player,
                            new BlockHitResult(Vec3.atCenterOf(leverPos),Direction.UP,leverPos,false));
                    state[0]=2;
                    return;
                }
                if (state[0]==2 && !world.getBlockState(lampPos).getValue(RedstoneLampBlock.LIT)) {
                    work.invalidate(lampPos);
                    work.update(liveStage,frame);
                    var liveA=work.get(SITE_A);
                    var liveB=work.get(SITE_B);
                    h.assertTrue(liveA!=null && liveB!=null
                            && liveA.accepted!=null && liveB.accepted!=null
                            && !liveA.accepted.realState(lampPos).getValue(RedstoneLampBlock.LIT)
                            && !liveB.accepted.realState(lampPos).getValue(RedstoneLampBlock.LIT)
                            && StormJoin.paired(liveA.accepted,liveB.accepted)
                            && count(dest,Items.IRON_INGOT)==3,
                            "OFF lamp or cargo conservation failed across LIVE slices");
                    state[0]=3;
                    cleanup.run();
                    h.succeed();
                }
            } catch (RuntimeException | AssertionError e) {
                state[0]=3;
                cleanup.run();
                throw e;
            }
        });
    }

    @GameTest(template="joint",timeoutTicks=200)
    public static void blacklistAndFurnaceDispenserStorage(GameTestHelper h) {
        var world=h.getLevel();
        if (!(world.getServer() instanceof GameTestServer)) throw new IllegalStateException("仅限 GameTestServer 运行");
        var rig=StormAssets.load().join();
        var volume=rig.design().volume();
        var palette=StormGenerator.states(volume);
        var id=UUID.randomUUID();
        var stage=new StormPacket(id,world.getGameTime(),BlockPos.ZERO,1,
                StormPacket.Mode.BIND,0,StormScore.idle(),StormScore.idle());
        var work=new StormWorkset(new StormSupport.Source(world,world,stage,rig.rest(),null));
        var head=SITE_A.above();
        var edits=new ArrayList<BlockPos>();
        var wrongBody=world.getServer().getLevel(Level.END);

        // Verify LocalPlacement under a 90-degree rotated local frame maps player look to local facing.
        var player=PlayerFixture.make(world,"PlaceB1");
        PlayerFixture.look(player,Vec3.atCenterOf(head).add(0,1.6,0),Vec3.atCenterOf(head).add(0,1.6,5));
        // Rotate local X -> world Z, local Z -> world -X (90 deg yaw about Y).
        var rotHit=new BlockHitResult(Vec3.atCenterOf(SITE_A),Direction.UP,SITE_A,false);
        var stairsCtx=new LocalPlacement(player,world,InteractionHand.MAIN_HAND,rotHit,
                new Vec3(0,0,1),new Vec3(0,1,0),new Vec3(-1,0,0));
        var stairsState=Blocks.OAK_STAIRS.getStateForPlacement(stairsCtx);
        var furnaceState=Blocks.FURNACE.getStateForPlacement(stairsCtx);
        var observerState=Blocks.OBSERVER.getStateForPlacement(stairsCtx);
        var hopperState=Blocks.HOPPER.getStateForPlacement(stairsCtx);
        h.assertTrue(stairsState!=null && stairsState.getValue(StairBlock.FACING)==Direction.EAST
                && furnaceState!=null && furnaceState.getValue(FurnaceBlock.FACING)==Direction.WEST
                && observerState!=null && observerState.getValue(ObserverBlock.FACING)==Direction.EAST
                && hopperState!=null && hopperState.getValue(HopperBlock.FACING)==Direction.DOWN,
                "Deformed LocalPlacement orientation mismatch stairs="+stairsState
                        +" furnace="+furnaceState+" observer="+observerState+" hopper="+hopperState);

        try {
            for (var site:new BlockPos[]{SITE_A,SITE_B}) {
                var halo=StormPatch.halo(StormSupport.area(site));
                for (int z=halo.z0();z<halo.z1();z++) for (int x=halo.x0();x<halo.x1();x++)
                    for (int y=halo.y0();y<halo.y1();y++) {
                        var pos=new BlockPos(x,y,z);
                        if (edits.contains(pos)) continue;
                        var state=palette[volume.stateAt(x,y,z)];
                        h.assertTrue(world.isEmptyBlock(pos),"Fixture not empty at "+pos);
                        if (!state.isAir()) {
                            edits.add(pos);
                            h.assertTrue(world.setBlock(pos,state,18),"Write arm at "+pos);
                        }
                    }
                var probe=EntityType.PIG.create(world);
                probe.setPos(Vec3.atCenterOf(site).add(0,1.3,0));
                work.update(stage,rig.rest());
                work.note(probe);
                work.update(stage,rig.rest());
            }
            var srcA=work.get(SITE_A);
            var srcB=work.get(SITE_B);
            h.assertTrue(srcA!=null && srcB!=null && srcA!=srcB,"Missing overlapping BIND windows");
            edits.add(head);
            var chunk=world.getChunkAt(head);
            var targets=new Block[]{Blocks.FURNACE,Blocks.BLAST_FURNACE,Blocks.SMOKER,
                    Blocks.DISPENSER,Blocks.DROPPER};
            for (var block:targets) {
                var state=block.defaultBlockState();
                world.setBlock(head,state,18);
                work.invalidate(head);
                work.update(stage,rig.rest());
                var box=(BaseContainerBlockEntity)world.getBlockEntity(head);
                var wrongState=(block==Blocks.FURNACE?Blocks.SMOKER:Blocks.FURNACE).defaultBlockState();
                h.assertTrue(box!=null && StormStorage.accepts(state) && StormStorage.matches(state,box)
                        && !StormStorage.matches(wrongState,box)
                        && StormNativeAction.matchesTarget(srcA.accepted,srcB.accepted,srcB,world,chunk,head,box,false)
                        && !StormNativeAction.matchesTarget(srcA.accepted,srcB.accepted,srcB,wrongBody,chunk,head,box,false)
                        && !StormNativeAction.matchesTarget(srcA.accepted,srcB.accepted,null,world,chunk,head,box,false),
                        "Capability container verification failed for "+block);
            }
        } finally {
            var be=world.getBlockEntity(head);
            if (be instanceof Container c) c.clearContent();
            for (var p:edits) world.setBlock(p,Blocks.AIR.defaultBlockState(),18);
        }
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=200)
    public static void bodyWideJointContinuity(GameTestHelper h) {
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var volume=edits.volume();
        var id=UUID.randomUUID();
        var origin=new BlockPos(1000,480,160);

        // 1. Positive control: real 1:1 arm-root-to-torso joint (group 2 <-> group 0)
        // must pair across LIVE slices, stay non-null in StormFloor.material, and remain
        // positive (unfolded) across consecutive motion frames.
        var member=new BlockPos(-438,-181,122);
        var parent=member.above();
        var boundsM=StormSupport.area(member);
        var boundsP=StormSupport.area(parent);
        var baseM=edits.window(StormPatch.halo(boundsM));
        var baseP=edits.window(StormPatch.halo(boundsP));
        var cellsM=StormFixtures.read(baseM,new long[0],member);
        var cellsP=StormFixtures.read(baseP,new long[0],parent);
        h.assertTrue(cellsM!=null && cellsP!=null,"Missing arm-root windows");

        StormChart prev=null;
        for (int t=2468;t<=2472;t++) {
            var frame=rig.frame(StormScore.sample(t,StormScore.idle()));
            var arm=new StormSupport(id,t,2388,origin,frame,cellsM,0,StormPacket.Mode.LIVE);
            var torso=new StormSupport(id,t,2468,origin,frame,cellsP,0,StormPacket.Mode.LIVE);
            h.assertTrue(arm.group(member)==2 && torso.group(parent)==0 && StormJoin.paired(arm,torso),
                    "Arm-root joint failed to pair at t="+t);
            var mat=StormFloor.material(arm);
            h.assertTrue(mat!=null,"Arm-root material rejected at t="+t);
            var chart=new StormChart(arm,mat);
            if (prev!=null) h.assertTrue(prev.positive(mat,chart),"Arm-root fold at t="+t);
            prev=chart;
        }

        // Verify placing a stone block touching both group 2 and group 0 resolves to parent owner 0.
        BlockPos[] seamSite={null},seamAir={null};
        volume.forGroup(2,(x0,y0,z0,x1,y1,z1,state,group)->{
            if (seamAir[0]!=null) return;
            for (int z=z0;z<z1 && seamAir[0]==null;z++)
                for (int y=y0;y<y1 && seamAir[0]==null;y++)
                    for (int x=x0;x<x1 && seamAir[0]==null;x++) {
                        for (var d:Direction.values()) {
                            int ax=x+d.getStepX(),ay=y+d.getStepY(),az=z+d.getStepZ();
                            if (volume.stateAt(ax,ay,az)!=0) continue;
                            boolean g0=false;
                            for (var d2:Direction.values())
                                if (volume.groupAt(ax+d2.getStepX(),ay+d2.getStepY(),az+d2.getStepZ())==0) {
                                    g0=true;
                                    break;
                                }
                            if (g0) {
                                seamSite[0]=new BlockPos(x,y,z);
                                seamAir[0]=new BlockPos(ax,ay,az);
                                break;
                            }
                        }
                    }
        });
        h.assertTrue(seamAir[0]!=null,"No authored air cell touching both group 2 and group 0");
        var seamBounds=StormSupport.area(seamSite[0]);
        var seamBase=edits.window(StormPatch.halo(seamBounds));
        var seamFixtures=StormFixtures.read(seamBase,
                new long[]{StormFixtures.encode(seamAir[0],Blocks.STONE.defaultBlockState(),seamBounds)},seamSite[0]);
        h.assertTrue(seamFixtures!=null && seamFixtures.group(seamAir[0])==0,
                "Seam attachment failed to bind to shared parent group 0 at "+seamAir[0]);
        var seamSup=new StormSupport(id,2468,2388,origin,rig.frame(StormScore.sample(2468,StormScore.idle())),
                seamFixtures,0,StormPacket.Mode.LIVE);
        var seamMat=StormFloor.material(seamSup);
        h.assertTrue(seamMat!=null && new StormChart(seamSup,seamMat).positive(seamMat,new StormChart(seamSup,seamMat)),
                "Seam attachment distorted arm-root chart at "+seamAir[0]);

        // 2. Strong negative control: find a real hinged side-jaw contact (group 11 sharing a corner with 10)
        // and verify StormFloor.material rejects it so hinged mouths are never welded shut.
        BlockPos[] jawSite={null};
        volume.forGroup(11,(x0,y0,z0,x1,y1,z1,state,group)->{
            if (jawSite[0]!=null) return;
            for (int z=z0;z<z1 && jawSite[0]==null;z++)
                for (int y=y0;y<y1 && jawSite[0]==null;y++)
                    for (int x=x0;x<x1;x++)
                        for (int dz=-1;dz<=1 && jawSite[0]==null;dz++)
                            for (int dy=-1;dy<=1 && jawSite[0]==null;dy++)
                                for (int dx=-1;dx<=1;dx++)
                                    if (volume.groupAt(x+dx,y+dy,z+dz)==10) {
                                        jawSite[0]=new BlockPos(x,y,z);
                                        break;
                                    }
        });
        h.assertTrue(jawSite[0]!=null,"No hinged side-jaw contact (10<->11) found in SVOL");
        var jawBounds=StormSupport.area(jawSite[0]);
        var jawCells=StormFixtures.read(edits.window(StormPatch.halo(jawBounds)),new long[0],jawSite[0]);
        var jawSup=new StormSupport(id,2468,2468,origin,rig.rest(),jawCells,0,StormPacket.Mode.BIND);
        h.assertTrue(!StormFloor.joinedWindow(jawSup) && StormFloor.material(jawSup)==null,
                "Hinged side-jaw seam (10<->11) was welded shut at "+jawSite[0]);
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=200)
    public static void nativeBreakRulesAndAuthoredHole(GameTestHelper h) {
        var world=h.getLevel();
        var player=PlayerFixture.make(world,"BreakB3");
        player.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
        var pos=SITE_A;
        // Positive: authored solid blocks and attached containers with empty hand or pickaxe.
        h.assertTrue(StormNativeAction.breakable(world,pos,Blocks.PRISMARINE.defaultBlockState(),player,ItemStack.EMPTY)
                && StormNativeAction.breakable(world,pos,Blocks.CHEST.defaultBlockState(),player,new ItemStack(Items.DIAMOND_PICKAXE))
                && StormNativeAction.breakable(world,pos,Blocks.STONE.defaultBlockState(),player,new ItemStack(Items.DIAMOND_PICKAXE)),
                "Valid native break target rejected");
        // Negative controls: air, bedrock (negative hardness), fluid, and creative sword (Decision 009).
        h.assertTrue(!StormNativeAction.breakable(world,pos,Blocks.AIR.defaultBlockState(),player,ItemStack.EMPTY)
                && !StormNativeAction.breakable(world,pos,Blocks.BEDROCK.defaultBlockState(),player,new ItemStack(Items.DIAMOND_PICKAXE))
                && !StormNativeAction.breakable(world,pos,Blocks.WATER.defaultBlockState(),player,ItemStack.EMPTY)
                && !StormNativeAction.breakable(world,pos,Blocks.STONE.defaultBlockState(),player,new ItemStack(Items.DIAMOND_SWORD)),
                "Forbidden native break target accepted");
        // Digging a single authored cell removes only that cell while preserving neighbouring arm cells.
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var site=new BlockPos(-949,-334,240);
        h.assertTrue(edits.volume().stateAt(site.getX(),site.getY(),site.getZ())>0,"Expected solid arm cell");
        h.assertTrue(edits.dig(site.getX(),site.getY(),site.getZ()).changed(),"Dig failed");
        var bounds=StormSupport.area(site);
        var holed=StormFixtures.read(edits.window(StormPatch.halo(bounds)),new long[0],site);
        var sup=new StormSupport(UUID.randomUUID(),2468,1,new BlockPos(1000,480,160),rig.rest(),holed,0,StormPacket.Mode.BIND);
        h.assertTrue(sup.state(site)==0 && sup.realState(site).isAir(),"Dug cell still solid");
        boolean neighborSolid=false;
        for (var d:Direction.values()) if (sup.includes(site.relative(d)) && sup.state(site.relative(d))>0) neighborSolid=true;
        h.assertTrue(neighborSolid,"Neighbouring arm cell disappeared after single dig");
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=200)
    public static void generalContactMovingArmMobs(GameTestHelper h) {
        var world=h.getLevel();
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var siteA=new BlockPos(-949,-334,240);
        var siteB=siteA.east(4);
        var cellsA=StormFixtures.read(edits.window(StormPatch.halo(StormSupport.area(siteA))),new long[0],siteA);
        var cellsB=StormFixtures.read(edits.window(StormPatch.halo(StormSupport.area(siteB))),new long[0],siteB);
        var id=UUID.randomUUID();
        var body=new Vec3(20.712672593825970,124.588562329363810,367.727114409876040);
        var shift=h.absolutePos(new BlockPos(8,7,10)).subtract(BlockPos.containing(body));
        var origin=new BlockPos(1000,480,160).offset(shift);
        var at=body.add(Vec3.atLowerCornerOf(shift));

        var history=new StormFloor.History(world);
        ContactGrid<StormChart> firstGrid=null,endGrid=null;
        StormSupport sup2474A=null,sup2474B=null;
        for (int t=2472;t<=2474;t++) {
            var frame=rig.frame(StormScore.sample(t,StormScore.idle()));
            var a=new StormSupport(id,t,2390,origin,frame,cellsA,0,StormPacket.Mode.LIVE);
            history.accept(a);
            if (t==2472) firstGrid=history.grid;
            if (t==2474) {
                sup2474A=a;
                sup2474B=new StormSupport(id,t,2390,origin,frame,cellsB,0,StormPacket.Mode.LIVE);
                endGrid=history.grid;
            }
        }
        h.assertTrue(firstGrid!=null && endGrid!=null && StormJoin.paired(sup2474A,sup2474B),
                "Missing LIVE arm trajectory or seam pair");

        var pig=EntityType.PIG.create(world);
        var villager=EntityType.VILLAGER.create(world);
        var item=EntityType.ITEM.create(world);
        item.setItem(new ItemStack(Items.COBBLESTONE,1));
        var startMotion=new SurfaceMotion(firstGrid);
        var endMotion=new SurfaceMotion(endGrid);
        BlockPos pigFoot=null;
        AABB pigMoved=null;

        for (var entity:new net.minecraft.world.entity.Entity[]{pig,villager,item}) {
            var uuid=entity.getUUID();
            var seat=startMotion.support(entity.getDimensions(entity.getPose()).makeBoundingBox(at.add(0,.5,0)),1.0,.01);
            h.assertTrue(seat!=null,"Could not seat entity on 2nd arm: "+entity.getType());
            entity.setPos(at.x,seat.point().y,at.z);
            entity.setOnGround(true);
            var startBox=entity.getBoundingBox();
            h.assertTrue(StormFloor.physical(entity),"Entity rejected by general physical gate: "+entity.getType());
            var carry=history.travel(entity,firstGrid,startBox,endGrid);
            h.assertTrue(carry!=null && carry.lengthSqr()>1e-4,
                    "No moving-arm carry for "+entity.getType()+" start="+startBox+" seat="+seat.cell());
            var movedBox=startBox.move(carry);
            h.assertTrue(endMotion.support(movedBox,.01,.01)!=null && !endMotion.intersects(movedBox.deflate(1e-5)),
                    "Lost support or penetrated arm for "+entity.getType());
            // Seam landing across overlapping LIVE slices without changing UUID or level.
            var landing=new StormJoin.Landing();
            h.assertTrue(landing.test(sup2474A,endGrid,sup2474B,movedBox)
                    && entity.getUUID().equals(uuid) && entity.level()==world,
                    "Cross-slice seam landing failed for "+entity.getType());
            // Negative controls: airborne and noPhysics.
            h.assertTrue(endMotion.support(movedBox.move(0,2,0),.01,.01)==null,
                    "Airborne entity falsely grounded: "+entity.getType());
            entity.noPhysics=true;
            h.assertTrue(!StormFloor.physical(entity),"noPhysics entity accepted by general physical gate");
            entity.noPhysics=false;
            if (entity==pig) {
                var endSeat=endMotion.support(movedBox,.01,.01);
                pigFoot=endSeat.cell();
                pigMoved=movedBox;
            }
        }
        // Negative control: digging the supporting cell immediately removes support.
        h.assertTrue(pigFoot!=null && pigMoved!=null,"Missing pig end support witness");
        edits.dig(pigFoot.getX(),pigFoot.getY(),pigFoot.getZ());
        var dugCells=StormFixtures.read(edits.window(StormPatch.halo(StormSupport.area(siteA))),new long[0],siteA);
        var dugSup=new StormSupport(id,2474,2391,origin,sup2474A.frame(),dugCells,0,StormPacket.Mode.LIVE);
        var dugMat=StormFloor.material(dugSup);
        var dugMotion=new SurfaceMotion(new ContactGrid<>(dugMat,new StormChart(dugSup,dugMat)));
        var dugFoot=dugMotion.support(pigMoved,.01,.01);
        h.assertTrue(dugFoot==null || !dugFoot.cell().equals(pigFoot),
                "Dug supporting cell still supported entity");
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=200)
    public static void scopedMenuProxyAndGeneralBlockEntities(GameTestHelper h) {
        // 1. General BE blacklist accepts model BEs & workstations while rejecting blacklisted ones.
        for (var ok:new Item[]{Items.BREWING_STAND,Items.CRAFTER,Items.ENCHANTING_TABLE,
                Items.CRAFTING_TABLE,Items.STONECUTTER,Items.SMITHING_TABLE,Items.GRINDSTONE,
                Items.CARTOGRAPHY_TABLE,Items.LECTERN,Items.JUKEBOX})
            h.assertTrue(StormNativePress.held(new ItemStack(ok))>0,"General BE blacklist rejected "+ok);
        for (var bad:new Item[]{Items.TRAPPED_CHEST,Items.COMMAND_BLOCK,Items.SPAWNER,
                Items.WHITE_BED,Items.ANVIL,Items.SAND,Items.WATER_BUCKET})
            h.assertTrue(StormNativePress.held(new ItemStack(bad))==-1,"Blacklist accepted "+bad);
        var renamed=new ItemStack(Items.BREWING_STAND);
        renamed.set(DataComponents.CUSTOM_NAME,Component.literal("Spoofed"));
        h.assertTrue(StormNativePress.held(renamed)==-1,"Patched BE stack accepted");

        var world=h.getLevel();
        var player=PlayerFixture.make(world,"ProxyA");
        var other=PlayerFixture.make(world,"ProxyB");
        var farPos=SITE_A.above(3);
        player.setPos(farPos.getX()+200.5,farPos.getY(),farPos.getZ()+0.5);
        other.setPos(farPos.getX()+200.5,farPos.getY(),farPos.getZ()+0.5);
        boolean[] allow={true};
        try {
            // 2. Scoped AbstractContainerMenu.stillValid proxy (CraftingMenu).
            h.assertTrue(world.isEmptyBlock(farPos),"Far fixture occupied");
            world.setBlock(farPos,Blocks.CRAFTING_TABLE.defaultBlockState(),18);
            var craft=new CraftingMenu(7,player.getInventory(),ContainerLevelAccess.create(world,farPos));
            player.containerMenu=craft;
            h.assertTrue(!craft.stillValid(player),"Unbound far CraftingMenu bypassed vanilla reach");
            StormNativeMenu.bind(player,craft.containerId,world,farPos,null,v->allow[0]);
            h.assertTrue(craft.stillValid(player),"Bound CraftingMenu rejected while valid");
            // Negative controls: other player & respawned same-ID player.
            h.assertTrue(!craft.stillValid(other),"Other player bypassed scoped session");
            var respawned=PlayerFixture.connect(world,player.getGameProfile());
            respawned.setId(player.getId());
            h.assertTrue(!craft.stillValid(respawned),"Respawned player inherited session via network ID");
            // Negative control: callback flips false & auto-clears.
            allow[0]=false;
            h.assertTrue(!craft.stillValid(player),"Denied callback still kept menu open");
            allow[0]=true;
            h.assertTrue(!craft.stillValid(player),"Cleared session stayed alive");
            // Negative control: block replaced.
            StormNativeMenu.bind(player,craft.containerId,world,farPos,null,v->allow[0]);
            world.setBlock(farPos,Blocks.STONE.defaultBlockState(),18);
            h.assertTrue(!craft.stillValid(player),"Replaced workstation still kept menu open");
            player.containerMenu=player.inventoryMenu;

            // 3. Scoped Player.canInteractWithBlock proxy (BrewingStandBlockEntity).
            world.setBlock(farPos,Blocks.BREWING_STAND.defaultBlockState(),18);
            var stand=(BrewingStandBlockEntity)world.getBlockEntity(farPos);
            h.assertTrue(stand!=null,"Missing BrewingStandBlockEntity");
            var brew=new BrewingStandMenu(8,player.getInventory(),stand,
                    new net.minecraft.world.inventory.SimpleContainerData(2));
            player.containerMenu=brew;
            h.assertTrue(!Container.stillValidBlockEntity(stand,player),
                    "Unbound far BrewingStand bypassed vanilla reach");
            StormNativeMenu.bind(player,brew.containerId,world,farPos,stand,v->allow[0]);
            h.assertTrue(Container.stillValidBlockEntity(stand,player),
                    "Bound BrewingStand rejected while valid");
            h.assertTrue(!Container.stillValidBlockEntity(stand,other),
                    "Other player bypassed scoped BE session");
            allow[0]=false;
            h.assertTrue(!Container.stillValidBlockEntity(stand,player),
                    "Denied callback kept BrewingStand open");
            allow[0]=true;
            StormNativeMenu.bind(player,brew.containerId,world,farPos,stand,v->allow[0]);
            world.setBlock(farPos,Blocks.BARREL.defaultBlockState(),18);
            h.assertTrue(!Container.stillValidBlockEntity(stand,player),
                    "Replaced BE kept BrewingStand open");
            // Cold-zone negative control: menu session checks must never force-load an unloaded chunk.
            var coldPos=new BlockPos(25_000_000,104,25_000_000);
            int loadedBefore=world.getChunkSource().getLoadedChunksCount();
            StormNativeMenu.bind(player,brew.containerId,world,coldPos,null,v->true);
            var coldBlockOk=StormNativeMenu.checkBlock(player,world,coldPos,Blocks.CRAFTING_TABLE);
            h.assertTrue(Boolean.FALSE.equals(coldBlockOk)
                    && world.getChunkSource().getLoadedChunksCount()==loadedBefore,
                    "checkBlock force-loaded or accepted cold chunk");
            StormNativeMenu.bind(player,brew.containerId,world,coldPos,null,v->true);
            var coldPosOk=StormNativeMenu.checkBlockPos(player,coldPos);
            h.assertTrue(Boolean.FALSE.equals(coldPosOk)
                    && world.getChunkSource().getLoadedChunksCount()==loadedBefore,
                    "checkBlockPos force-loaded or accepted cold chunk");
            player.containerMenu=player.inventoryMenu;
        } finally {
            StormNativeMenu.clear(player);
            player.containerMenu=player.inventoryMenu;
            other.containerMenu=other.inventoryMenu;
            var be=world.getBlockEntity(farPos);
            if (be instanceof Container c) c.clearContent();
            world.setBlock(farPos,Blocks.AIR.defaultBlockState(),18);
        }
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=200)
    public static void multiCellAtomicPlacementAndRollback(GameTestHelper h) {
        var world=h.getLevel();
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var volume=edits.volume();
        var siteA=new BlockPos(-949,-334,240);
        var siteB=siteA.east(4);
        var boundsA=StormSupport.area(siteA);
        var boundsB=StormSupport.area(siteB);
        var baseA=edits.window(StormPatch.halo(boundsA));
        var baseB=edits.window(StormPatch.halo(boundsB));
        var cellsA=StormFixtures.read(baseA,new long[0],siteA);
        var cellsB=StormFixtures.read(baseB,new long[0],siteB);
        var id=UUID.randomUUID();
        var origin=new BlockPos(1000,480,160);
        var frame=rig.frame(StormScore.sample(2470,StormScore.idle()));
        var supA=new StormSupport(id,2470,2400,origin,frame,cellsA,0,StormPacket.Mode.LIVE);
        var supB=new StormSupport(id,2470,2400,origin,frame,cellsB,0,StormPacket.Mode.LIVE);

        // Pick an authored-air cell on top of a solid arm cell inside both slices with clear room above and east.
        BlockPos anchor=null;
        for (int z=237;z<=244 && anchor==null;z++)
            for (int x=-950;x<=-944 && anchor==null;x++)
                for (int y=-332;y>=-336;y--)
                    if (volume.stateAt(x,y,z)>0 && volume.groupAt(x,y,z)==2
                            && volume.stateAt(x,y+1,z)==0 && volume.stateAt(x,y+2,z)==0
                            && volume.stateAt(x+1,y+1,z)==0
                            && boundsA.contains(x,y+1,z) && boundsB.contains(x,y+1,z)
                            && boundsA.contains(x,y+2,z) && boundsB.contains(x,y+2,z)
                            && boundsA.contains(x+1,y+1,z) && boundsB.contains(x+1,y+1,z)) {
                        anchor=new BlockPos(x,y+1,z);
                        break;
                    }
        h.assertTrue(anchor!=null,"No shared multi-cell anchor on 2nd arm");

        // 1. Positive: 2-cell vertical DoorBlock via extendAll.
        var lower=Blocks.OAK_DOOR.defaultBlockState()
                .setValue(net.minecraft.world.level.block.DoorBlock.HALF,
                        net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER);
        var upper=Blocks.OAK_DOOR.defaultBlockState()
                .setValue(net.minecraft.world.level.block.DoorBlock.HALF,
                        net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER);
        var doorA=StormNativeAction.extendAll(supA,java.util.Map.of(anchor,lower,anchor.above(),upper));
        var doorMat=StormFloor.material(doorA);
        h.assertTrue(doorA.realState(anchor).is(Blocks.OAK_DOOR) && doorA.realState(anchor.above()).is(Blocks.OAK_DOOR)
                && doorMat!=null && new StormChart(doorA,doorMat).positive(doorMat,new StormChart(doorA,doorMat)),
                "Multi-cell door extendAll failed");

        // 2. Positive: 2-cell horizontal workstation + BE (modeling a 2-block mod table) paired across LIVE slices.
        var tableParts=java.util.Map.of(
                anchor,Blocks.CRAFTING_TABLE.defaultBlockState(),
                anchor.east(),Blocks.ENCHANTING_TABLE.defaultBlockState());
        var tableA=StormNativeAction.extendAll(supA,tableParts);
        var tableB=StormNativeAction.extendAll(supB,tableParts);
        h.assertTrue(StormJoin.paired(tableA,tableB),"Multi-cell workstation+BE failed to pair across LIVE slices");

        // 3. Negative controls for extendAll: >8 cells, out-of-bounds, solid authored cell, blacklisted block.
        var tooMany=new java.util.LinkedHashMap<BlockPos,net.minecraft.world.level.block.state.BlockState>();
        for (int i=0;i<=StormNativeAction.MAX_MULTI_CELLS;i++)
            tooMany.put(anchor.offset(i%3,i/3,0),Blocks.STONE.defaultBlockState());
        boolean rejectedCount=false,rejectedOob=false,rejectedSolid=false,rejectedBlack=false;
        try { StormNativeAction.extendAll(supA,tooMany); } catch (IllegalArgumentException | IllegalStateException e) { rejectedCount=true; }
        try { StormNativeAction.extendAll(supA,java.util.Map.of(anchor,Blocks.STONE.defaultBlockState(),
                siteA.offset(20,0,0),Blocks.STONE.defaultBlockState())); } catch (IllegalArgumentException | IllegalStateException e) { rejectedOob=true; }
        try { StormNativeAction.extendAll(supA,java.util.Map.of(anchor,Blocks.STONE.defaultBlockState(),
                anchor.below(),Blocks.STONE.defaultBlockState())); } catch (IllegalArgumentException | IllegalStateException e) { rejectedSolid=true; }
        try { StormNativeAction.extendAll(supA,java.util.Map.of(anchor,Blocks.STONE.defaultBlockState(),
                anchor.east(),Blocks.COMMAND_BLOCK.defaultBlockState())); } catch (IllegalArgumentException | IllegalStateException e) { rejectedBlack=true; }
        h.assertTrue(rejectedCount && rejectedOob && rejectedSolid && rejectedBlack,
                "extendAll failed negative control count="+rejectedCount+" oob="+rejectedOob
                        +" solid="+rejectedSolid+" black="+rejectedBlack);

        // 4. Real GameTestServer multi-cell snapshot capture + reverse rollback for OAK_DOOR (zero leftover half-door).
        var basePos=SITE_A.above(4);
        var player=PlayerFixture.make(world,"DoorB5");
        var snapshots=new ArrayList<net.neoforged.neoforge.common.util.BlockSnapshot>();
        try {
            h.assertTrue(world.isEmptyBlock(basePos) && world.isEmptyBlock(basePos.above()),
                    "Door rollback arena occupied");
            world.captureBlockSnapshots=true;
            try {
                world.setBlock(basePos,lower,Block.UPDATE_ALL);
                lower.getBlock().setPlacedBy(world,basePos,lower,player,new ItemStack(Items.OAK_DOOR));
            } finally {
                world.captureBlockSnapshots=false;
                snapshots.addAll(world.capturedBlockSnapshots);
                world.capturedBlockSnapshots.clear();
            }
            h.assertTrue(snapshots.size()>=2 && world.getBlockState(basePos).is(Blocks.OAK_DOOR)
                    && world.getBlockState(basePos.above()).is(Blocks.OAK_DOOR),
                    "Door placement did not capture both halves snaps="+snapshots.size());
            // Reverse rollback in snapshot order leaves zero leftover half-door.
            var seen=new java.util.LinkedHashMap<BlockPos,net.neoforged.neoforge.common.util.BlockSnapshot>();
            for (var snap:snapshots) seen.putIfAbsent(snap.getPos().immutable(),snap);
            var keys=new ArrayList<>(seen.keySet());
            world.restoringBlockSnapshots=true;
            try {
                for (int i=keys.size()-1;i>=0;i--)
                    world.setBlock(keys.get(i),Blocks.AIR.defaultBlockState(),
                            Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE|Block.UPDATE_SUPPRESS_DROPS);
            } finally { world.restoringBlockSnapshots=false; }
            h.assertTrue(world.isEmptyBlock(basePos) && world.isEmptyBlock(basePos.above()),
                    "Reverse rollback left a partial multi-cell block");
        } finally {
            world.setBlock(basePos.above(),Blocks.AIR.defaultBlockState(),18);
            world.setBlock(basePos,Blocks.AIR.defaultBlockState(),18);
        }
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=200)
    public static void animatedBlockEntitiesAndOverhangCollision(GameTestHelper h) {
        // 1. Animated BE gate & blacklist.
        for (var ok:new Item[]{Items.SHULKER_BOX,Items.BELL,Items.DECORATED_POT,
                Items.CONDUIT,Items.OAK_SIGN,Items.WHITE_BANNER}) {
            var state=((net.minecraft.world.item.BlockItem)ok).getBlock().defaultBlockState();
            if (state.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED))
                state=state.setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED,false);
            h.assertTrue(StormNativePress.held(new ItemStack(ok))>0 && StormFixtures.supported(state),
                    "Animated BE rejected: "+ok);
        }
        h.assertTrue(!StormFixtures.supported(Blocks.CONDUIT.defaultBlockState()),
                "Waterlogged default conduit state was accepted");
        var renamed=new ItemStack(Items.SHULKER_BOX);
        renamed.set(DataComponents.CUSTOM_NAME,Component.literal("Patched"));
        h.assertTrue(StormNativePress.held(renamed)==-1,"Patched shulker box accepted");
        for (var bad:new Item[]{Items.TRAPPED_CHEST,Items.WHITE_BED,Items.BARRIER,Items.STRUCTURE_VOID})
            h.assertTrue(StormNativePress.held(new ItemStack(bad))==-1,"Blacklisted item accepted: "+bad);

        // 2. Deformed 2nd-arm affineBasis math.
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var volume=edits.volume();
        var siteA=new BlockPos(-949,-334,240);
        var siteB=siteA.east(4);
        var boundsA=StormSupport.area(siteA);
        var boundsB=StormSupport.area(siteB);
        var baseA=edits.window(StormPatch.halo(boundsA));
        var baseB=edits.window(StormPatch.halo(boundsB));
        var cellsA=StormFixtures.read(baseA,new long[0],siteA);
        var cellsB=StormFixtures.read(baseB,new long[0],siteB);
        var id=UUID.randomUUID();
        var origin=new BlockPos(1000,480,160);
        var frame=rig.frame(StormScore.sample(2470,StormScore.idle()));
        var supA=new StormSupport(id,2470,2400,origin,frame,cellsA,0,StormPacket.Mode.LIVE);
        var supB=new StormSupport(id,2470,2400,origin,frame,cellsB,0,StormPacket.Mode.LIVE);

        BlockPos anchor=null;
        for (int z=237;z<=244 && anchor==null;z++)
            for (int x=-950;x<=-944 && anchor==null;x++)
                for (int y=-332;y>=-336;y--)
                    if (volume.stateAt(x,y,z)>0 && volume.groupAt(x,y,z)==2
                            && volume.stateAt(x,y+1,z)==0 && volume.stateAt(x,y+2,z)==0
                            && volume.stateAt(x+1,y+1,z)==0
                            && boundsA.contains(x,y+1,z) && boundsB.contains(x,y+1,z)
                            && boundsA.contains(x,y+2,z) && boundsB.contains(x,y+2,z)
                            && boundsA.contains(x+1,y+1,z) && boundsB.contains(x+1,y+1,z)) {
                        anchor=new BlockPos(x,y+1,z);
                        break;
                    }
        h.assertTrue(anchor!=null,"No shared anchor on 2nd arm");

        var vertices=new org.joml.Vector3d[8];
        for (int i=0;i<8;i++) {
            var c=supA.corner(anchor.below(),i);
            vertices[i]=new org.joml.Vector3d(c.x,c.y,c.z);
        }
        var affine=StormChart.affineBasis(vertices);
        h.assertTrue(affine!=null && affine.determinant()>1e-6f,"Invalid affineBasis for deformed 2nd arm");
        for (int[] sample:new int[][]{{0,0,0,0},{1,0,0,1},{0,1,0,2},{0,0,1,4}}) {
            var p=affine.transformPosition(new org.joml.Vector3f(sample[0],sample[1],sample[2]));
            var v=vertices[sample[3]];
            double dist=Math.sqrt((p.x-v.x)*(p.x-v.x)+(p.y-v.y)*(p.y-v.y)+(p.z-v.z)*(p.z-v.z));
            h.assertTrue(dist<1e-4,"affineBasis corner drift="+dist+" idx="+sample[3]);
        }
        var inverted=vertices.clone();
        var tmp=inverted[1]; inverted[1]=inverted[2]; inverted[2]=tmp;
        h.assertTrue(StormChart.affineBasis(inverted)==null,"Inverted affineBasis was accepted");

        // 3. Animated BEs paired across LIVE slices.
        var animParts=java.util.Map.of(
                anchor,Blocks.SHULKER_BOX.defaultBlockState(),
                anchor.east(),Blocks.BELL.defaultBlockState());
        var animA=StormNativeAction.extendAll(supA,animParts);
        var animB=StormNativeAction.extendAll(supB,animParts);
        var animMat=StormFloor.material(animA);
        h.assertTrue(animMat!=null && StormJoin.paired(animA,animB)
                && new StormChart(animA,animMat).positive(animMat,new StormChart(animA,animMat)),
                "Animated BEs failed LIVE slice pairing or positivity");

        // 4. Overhang blocks (Lectern 18/16, Fence 24/16, Wall 24/16) physically active.
        for (var block:new Block[]{Blocks.LECTERN,Blocks.OAK_FENCE,Blocks.COBBLESTONE_WALL}) {
            var overSup=StormNativeAction.extendAll(supA,java.util.Map.of(anchor,block.defaultBlockState()));
            var overMat=StormFloor.material(overSup);
            h.assertTrue(overMat!=null,"Overhang material rejected for "+block);
            var overChart=new StormChart(overSup,overMat);
            h.assertTrue(overChart.positive(overMat,overChart),"Overhang chart inverted for "+block);
            if (block==Blocks.OAK_FENCE) {
                var motion=new SurfaceMotion(new ContactGrid<>(overMat,overChart));
                var low=overChart.project(anchor.getX()+0.5,anchor.getY()+1.1,anchor.getZ()+0.5);
                var high=overChart.project(anchor.getX()+0.5,anchor.getY()+1.4,anchor.getZ()+0.5);
                var probe=new AABB(Math.min(low.x,high.x)-0.1,Math.min(low.y,high.y)-0.05,Math.min(low.z,high.z)-0.1,
                        Math.max(low.x,high.x)+0.1,Math.max(low.y,high.y)+0.05,Math.max(low.z,high.z)+0.1);
                h.assertTrue(motion.intersects(probe),"Fence overhang (y=1.1..1.4) did not block collision probe");
            }
        }

        // 5. Negative control: overhang extending past the top slice boundary must be rejected.
        var topSite=anchor.below(StormSupport.R);
        var topBounds=StormSupport.area(topSite);
        var topCells=StormFixtures.read(edits.window(StormPatch.halo(topBounds)),new long[0],topSite);
        h.assertTrue(topCells!=null,"Missing top-boundary test window");
        var topSup=new StormSupport(id,2470,2400,origin,frame,topCells,0,StormPacket.Mode.LIVE);
        h.assertTrue(anchor.getY()==topSup.max().getY(),"Anchor not on top slice boundary");
        boolean rejectedBoundary=false;
        try {
            var bad=StormNativeAction.extendAll(topSup,java.util.Map.of(anchor,Blocks.OAK_FENCE.defaultBlockState()));
            rejectedBoundary=StormFloor.material(bad)==null;
        } catch (IllegalArgumentException | IllegalStateException e) {
            rejectedBoundary=true;
        }
        h.assertTrue(rejectedBoundary,"Top-boundary overhang was not rejected");
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=300)
    public static void multiPlayerScatteredWindowsAndColdZoneGate(GameTestHelper h) {
        var world=h.getLevel();
        if (!(world.getServer() instanceof GameTestServer)) throw new IllegalStateException("仅限 GameTestServer 运行");
        var rig=StormAssets.load().join();
        var volume=rig.design().volume();
        var palette=StormGenerator.states(volume);
        var stage=new StormPacket(UUID.randomUUID(),world.getGameTime(),BlockPos.ZERO,1,
                StormPacket.Mode.BIND,0,StormScore.idle(),StormScore.idle());
        var jaw=new StormSupport.Source(world,world,stage,rig.rest(),null);
        var work=new StormWorkset(jaw);

        // 1. Zero-actor baseline opens no nearby patch.
        work.update(stage,rig.rest());
        h.assertTrue(work.nearby.isEmpty(),"Zero-actor baseline opened unexpected window");

        // 2. Cold/unloaded zone must never force chunk load or answer as air.
        var far=StormSupport.area(new BlockPos(25_000_000,104,25_000_000));
        int loadedBefore=world.getChunkSource().getLoadedChunksCount();
        h.assertTrue(!StormSupport.Source.ready(world,far)
                && world.getChunkSource().getLoadedChunksCount()==loadedBefore,
                "Cold-zone query forced chunk load or treated unloaded region as ready");

        // 3. Collect 5 disjoint surface sites (> previous CAP=4) inside legal flat-world height.
        var sites=new ArrayList<BlockPos>();
        for (int group:new int[]{2,1}) {
            if (sites.size()>=5) break;
            volume.forGroup(group,(x0,y0,z0,x1,y1,z1,state,g)->{
                if (sites.size()>=5 || state<=0) return;
                for (int z=z0;z<z1 && sites.size()<5;z++)
                    for (int x=x0;x<x1 && sites.size()<5;x++)
                        for (int y=Math.max(64,y0);y<=Math.min(240,y1-1) && sites.size()<5;y++) {
                            if (volume.stateAt(x,y,z)<=0 || volume.stateAt(x,y+1,z)!=0 || volume.stateAt(x,y+2,z)!=0)
                                continue;
                            var candidate=new BlockPos(x,y,z);
                            var halo=StormPatch.halo(StormSupport.area(candidate));
                            if (halo.x0()<jaw.halo.x1() && jaw.halo.x0()<halo.x1()
                                    && halo.y0()<jaw.halo.y1() && jaw.halo.y0()<halo.y1()
                                    && halo.z0()<jaw.halo.z1() && jaw.halo.z0()<halo.z1()) continue;
                            boolean farEnough=true;
                            for (var prev:sites)
                                if (Math.max(Math.abs(x-prev.getX()),Math.abs(z-prev.getZ()))<32) {
                                    farEnough=false;
                                    break;
                                }
                            if (!farEnough) continue;
                            var ray=io.github.resetsai.witherstorm.flex.motion.StormSpatial.ray(
                                    rig.rest(),
                                    new org.joml.Vector3d(x+0.5,y+2.1,z+0.5),
                                    new org.joml.Vector3d(x+0.5,y-6.7,z+0.5));
                            if (ray.status()==io.github.resetsai.witherstorm.flex.motion.StormSpatial.Status.HIT
                                    && !ray.hit().inside() && ray.hit().normal().y()>0
                                    && ray.hit().x()==x && ray.hit().y()==y && ray.hit().z()==z) {
                                sites.add(candidate);
                                break;
                            }
                        }
            });
        }
        h.assertTrue(sites.size()==5,"Found only "+sites.size()+" disjoint surface sites");

        var edits=new ArrayList<BlockPos>();
        var actors=new ArrayList<net.minecraft.world.entity.Entity>();
        try {
            for (var site:sites) {
                var halo=StormPatch.halo(StormSupport.area(site));
                for (int z=halo.z0();z<halo.z1();z++)
                    for (int x=halo.x0();x<halo.x1();x++)
                        for (int y=halo.y0();y<halo.y1();y++) {
                            var p=new BlockPos(x,y,z);
                            world.isEmptyBlock(p); // Ensure pure-air chunks are loaded too.
                            var st=palette[volume.stateAt(x,y,z)];
                            if (!st.isAir()) {
                                edits.add(p);
                                world.setBlock(p,st,18);
                            }
                        }
                var actor=EntityType.COW.create(world);
                actor.setPos(Vec3.atCenterOf(site).add(0,1.3,0));
                actors.add(actor);
                work.note(actor);
                work.update(stage,rig.rest());
            }
            h.assertTrue(work.nearby.size()==5,"Expected 5 scattered windows (> old CAP=4), got "+work.nearby.size());
            for (int i=0;i<5;i++) {
                var src=work.get(sites.get(i));
                h.assertTrue(src!=null && src.accepted!=null && work.nearest(actors.get(i).position())==src,
                        "Scattered window missing or misrouted for site "+i);
            }

            // 4. Idle TTL eviction releases evicted sources and leaves zero chunk refs.
            long now=world.getGameTime();
            var evicted=new StormSupport.Source[3];
            for (int i=0;i<3;i++) {
                evicted[i]=work.get(sites.get(i));
                evicted[i].touched=now-StormWorkset.TTL-1;
            }
            for (int i=3;i<5;i++) work.get(sites.get(i)).touched=now;
            work.update(stage,rig.rest());
            h.assertTrue(work.nearby.size()==2,"Expected 2 active windows after TTL eviction, got "+work.nearby.size());
            for (int i=0;i<3;i++) {
                h.assertTrue(work.get(sites.get(i))==null && evicted[i].accepted==null,
                        "Evicted source still active at site "+i);
                for (var c:evicted[i].chunks) h.assertTrue(c==null,"Evicted source leaked chunk reference");
            }
            for (int i=3;i<5;i++)
                h.assertTrue(work.get(sites.get(i))!=null && work.get(sites.get(i)).accepted!=null,
                        "Fresh source prematurely evicted at site "+i);
        } finally {
            for (var p:edits) world.setBlock(p,Blocks.AIR.defaultBlockState(),18);
        }
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=200)
    public static void vanillaSneakVsUseInteractionSemantics(GameTestHelper h) {
        var world=h.getLevel();
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var volume=edits.volume();
        var siteA=new BlockPos(-949,-334,240);
        var boundsA=StormSupport.area(siteA);
        var baseA=edits.window(StormPatch.halo(boundsA));
        var cellsA=StormFixtures.read(baseA,new long[0],siteA);
        var id=UUID.randomUUID();
        var origin=new BlockPos(1000,480,160);
        var frame=rig.frame(StormScore.sample(2470,StormScore.idle()));
        var supA=new StormSupport(id,2470,2400,origin,frame,cellsA,0,StormPacket.Mode.LIVE);

        BlockPos anchor=null;
        for (int z=237;z<=244 && anchor==null;z++)
            for (int x=-950;x<=-944 && anchor==null;x++)
                for (int y=-332;y>=-336;y--)
                    if (volume.stateAt(x,y,z)>0 && volume.groupAt(x,y,z)==2
                            && volume.stateAt(x,y+1,z)==0 && boundsA.contains(x,y+1,z)) {
                        anchor=new BlockPos(x,y+1,z);
                        break;
                    }
        h.assertTrue(anchor!=null,"No anchor on 2nd arm");
        var rawCell=anchor.below();
        var withChest=StormNativeAction.extendAll(supA,java.util.Map.of(anchor,Blocks.CHEST.defaultBlockState()));
        h.assertTrue(withChest.state(anchor)>=256 && withChest.state(rawCell)<256,"Expected attached vs raw state IDs");

        // 1. StormNativePress.resolveHand routing.
        var hopper=new ItemStack(Items.HOPPER);
        var pickaxe=new ItemStack(Items.DIAMOND_PICKAXE);
        var apple=new ItemStack(Items.GOLDEN_APPLE);
        h.assertTrue(StormNativePress.resolveHand(withChest,anchor,pickaxe,true,false)==StormNativePress.BREAK
                && StormNativePress.resolveHand(withChest,anchor,ItemStack.EMPTY,false,false)==0
                && StormNativePress.resolveHand(withChest,anchor,hopper,false,false)>0
                && StormNativePress.resolveHand(withChest,anchor,pickaxe,false,false)==StormNativePress.USE
                && StormNativePress.resolveHand(withChest,anchor,pickaxe,false,true)==StormNativePress.IGNORE
                && StormNativePress.resolveHand(withChest,rawCell,apple,false,false)==StormNativePress.IGNORE
                && StormNativePress.resolveHand(withChest,rawCell,pickaxe,false,false)==StormNativePress.IGNORE,
                "Unexpected resolveHand routing");

        // 2. StormNativeAction.shouldTryUse routing.
        int hopperId=StormNativePress.held(hopper);
        h.assertTrue(StormNativeAction.shouldTryUse(withChest,anchor,0,false)
                && StormNativeAction.shouldTryUse(withChest,anchor,StormNativePress.USE,false)
                && StormNativeAction.shouldTryUse(withChest,anchor,hopperId,false)
                && !StormNativeAction.shouldTryUse(withChest,anchor,hopperId,true)
                && !StormNativeAction.shouldTryUse(withChest,rawCell,hopperId,false)
                && !StormNativeAction.shouldTryUse(withChest,anchor,StormNativePress.BREAK,false),
                "Unexpected shouldTryUse routing");

        // 3. Real useWithoutItem consumption semantics (lever, 2-cell door, stone).
        var player=PlayerFixture.make(world,"SneakB8");
        var arena=SITE_A.above(4);
        try {
            h.assertTrue(world.isEmptyBlock(arena) && world.isEmptyBlock(arena.above()),"Arena occupied");
            world.setBlock(arena,Blocks.STONE.defaultBlockState(),18);
            var stoneHit=new BlockHitResult(Vec3.atCenterOf(arena),Direction.UP,arena,false);
            h.assertTrue(!world.getBlockState(arena).useWithoutItem(world,player,stoneHit).consumesAction(),
                    "Stone unexpectedly consumed useWithoutItem");

            var lever=Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE,AttachFace.FLOOR);
            world.setBlock(arena,lever,18);
            var leverResult=world.getBlockState(arena).useWithoutItem(world,player,stoneHit);
            h.assertTrue(leverResult.consumesAction() && world.getBlockState(arena).getValue(LeverBlock.POWERED),
                    "Lever did not consume or flip POWERED");

            var lower=Blocks.OAK_DOOR.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.DoorBlock.HALF,
                            net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER);
            var upper=Blocks.OAK_DOOR.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.DoorBlock.HALF,
                            net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER);
            world.setBlock(arena,lower,18);
            world.setBlock(arena.above(),upper,18);
            var doorResult=world.getBlockState(arena).useWithoutItem(world,player,stoneHit);
            h.assertTrue(doorResult.consumesAction()
                    && world.getBlockState(arena).getValue(net.minecraft.world.level.block.DoorBlock.OPEN)
                    && world.getBlockState(arena.above()).getValue(net.minecraft.world.level.block.DoorBlock.OPEN),
                    "Door did not consume or flip OPEN on both halves");
        } finally {
            world.setBlock(arena.above(),Blocks.AIR.defaultBlockState(),18);
            world.setBlock(arena,Blocks.AIR.defaultBlockState(),18);
        }
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=200)
    public static void pairedDoubleChestLifecycleAndSafety(GameTestHelper h) {
        var world=h.getLevel();
        var rig=StormAssets.load().join();
        var edits=new StormEdits(rig.design().volume());
        var volume=edits.volume();
        var siteA=new BlockPos(-949,-334,240);
        var siteB=siteA.east(4);
        var boundsA=StormSupport.area(siteA);
        var boundsB=StormSupport.area(siteB);
        var baseA=edits.window(StormPatch.halo(boundsA));
        var baseB=edits.window(StormPatch.halo(boundsB));
        var cellsA=StormFixtures.read(baseA,new long[0],siteA);
        var cellsB=StormFixtures.read(baseB,new long[0],siteB);
        var id=UUID.randomUUID();
        var origin=new BlockPos(1000,480,160);
        var frame=rig.frame(StormScore.sample(2470,StormScore.idle()));
        var supA=new StormSupport(id,2470,2400,origin,frame,cellsA,0,StormPacket.Mode.LIVE);
        var supB=new StormSupport(id,2470,2400,origin,frame,cellsB,0,StormPacket.Mode.LIVE);

        BlockPos anchor=null;
        for (int z=237;z<=244 && anchor==null;z++)
            for (int x=-950;x<=-944 && anchor==null;x++)
                for (int y=-332;y>=-336;y--)
                    if (volume.stateAt(x,y,z)>0 && volume.groupAt(x,y,z)==2
                            && volume.stateAt(x,y+1,z)==0 && volume.stateAt(x+1,y+1,z)==0
                            && boundsA.contains(x,y+1,z) && boundsB.contains(x,y+1,z)
                            && boundsA.contains(x+1,y+1,z) && boundsB.contains(x+1,y+1,z)) {
                        anchor=new BlockPos(x,y+1,z);
                        break;
                    }
        h.assertTrue(anchor!=null,"No shared double-chest anchor on 2nd arm");
        var north=Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.NORTH);
        // For FACING=NORTH, LEFT connects clockwise (EAST) and RIGHT connects counter-clockwise (WEST).
        var rightHalf=north.setValue(ChestBlock.TYPE,net.minecraft.world.level.block.state.properties.ChestType.RIGHT);
        var leftHalf=north.setValue(ChestBlock.TYPE,net.minecraft.world.level.block.state.properties.ChestType.LEFT);

        // 1. Positive: paired LEFT+RIGHT across LIVE slices, plus in-place SINGLE -> double upgrade.
        var pair=java.util.Map.of(anchor,leftHalf,anchor.east(),rightHalf);
        var pairA=StormNativeAction.extendAll(supA,pair);
        var pairB=StormNativeAction.extendAll(supB,pair);
        var mat=StormFloor.material(pairA);
        h.assertTrue(mat!=null && StormJoin.paired(pairA,pairB)
                && new StormChart(pairA,mat).positive(mat,new StormChart(pairA,mat)),
                "Paired double chest failed LIVE pairing or positivity");
        var singleA=StormNativeAction.extendAll(supA,java.util.Map.of(anchor,north));
        var upgradedA=StormNativeAction.extendAll(singleA,pair);
        h.assertTrue(upgradedA.realState(anchor)==leftHalf && upgradedA.realState(anchor.east())==rightHalf,
                "In-place SINGLE -> double chest upgrade failed");

        // 2. Negative controls: orphaned half, mismatched facing, LEFT+LEFT.
        var southRight=Blocks.CHEST.defaultBlockState()
                .setValue(ChestBlock.FACING,Direction.SOUTH)
                .setValue(ChestBlock.TYPE,net.minecraft.world.level.block.state.properties.ChestType.RIGHT);
        for (var bad:java.util.List.of(
                java.util.Map.of(anchor,leftHalf),
                java.util.Map.of(anchor,leftHalf,anchor.east(),southRight),
                java.util.Map.of(anchor,leftHalf,anchor.east(),leftHalf))) {
            boolean denied=false;
            try { StormNativeAction.extendAll(supA,bad); }
            catch (IllegalArgumentException | IllegalStateException e) { denied=true; }
            h.assertTrue(denied,"Unsafe double-chest configuration accepted: "+bad);
        }

        // 3. Real GameTestServer 54-slot CompoundContainer + dual-lid block + orphan deny.
        var c1=SITE_A.above(4);
        var c2=c1.east();
        try {
            h.assertTrue(world.isEmptyBlock(c1) && world.isEmptyBlock(c2)
                    && world.isEmptyBlock(c1.above()) && world.isEmptyBlock(c2.above()),"Double-chest arena occupied");
            world.setBlock(c1,north,18);
            var be1=(net.minecraft.world.level.block.entity.ChestBlockEntity)world.getBlockEntity(c1);
            be1.setItem(0,new ItemStack(Items.COBBLESTONE,5));
            // Pre-merge check must accept placing rightHalf next to an existing matching SINGLE chest,
            // and reject placing mismatched facing or an unpaired half into empty space.
            h.assertTrue(StormStorage.canPlace(world,c2,rightHalf)
                    && !StormStorage.canPlace(world,c2,southRight)
                    && !StormStorage.isolated(world,c2,rightHalf),
                    "Unexpected pre-merge canPlace() decision for double chest");
            world.setBlock(c1,leftHalf,18);
            world.setBlock(c2,rightHalf,18);
            h.assertTrue(StormStorage.isolated(world,c1,leftHalf) && StormStorage.isolated(world,c2,rightHalf),
                    "Valid paired double chest rejected by isolated()");
            var combined=ChestBlock.getContainer((ChestBlock)Blocks.CHEST,leftHalf,world,c1,false);
            h.assertTrue(combined instanceof net.minecraft.world.CompoundContainer
                    && combined.getContainerSize()==54 && combined.countItem(Items.COBBLESTONE)==5,
                    "Double chest did not yield 54-slot CompoundContainer with preserved items");
            world.setBlock(c2.above(),Blocks.STONE.defaultBlockState(),18);
            h.assertTrue(!StormStorage.isolated(world,c1,leftHalf) && !StormStorage.isolated(world,c2,rightHalf),
                    "Blocked partner lid still allowed double chest");
            world.setBlock(c2.above(),Blocks.AIR.defaultBlockState(),18);
            h.assertTrue(StormStorage.isolated(world,c1,leftHalf),"Unblocked double chest still rejected");
            world.setBlock(c2,Blocks.AIR.defaultBlockState(),18);
            h.assertTrue(!StormStorage.isolated(world,c1,leftHalf),"Orphaned half accepted after partner removed");
        } finally {
            for (var p:new BlockPos[]{c1,c2}) {
                var be=world.getBlockEntity(p);
                if (be instanceof Container c) c.clearContent();
                world.setBlock(p.above(),Blocks.AIR.defaultBlockState(),18);
                world.setBlock(p,Blocks.AIR.defaultBlockState(),18);
            }
        }
        h.succeed();
    }

    @GameTest(template="joint",timeoutTicks=200)
    public static void doubleChestEarlyRollbackPreservesPartnerAndItems(GameTestHelper h) {
        var world=h.getLevel();
        var c1=SITE_A.above(4);
        var c2=c1.east();
        var north=Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.NORTH);
        var leftHalf=north.setValue(ChestBlock.TYPE,net.minecraft.world.level.block.state.properties.ChestType.LEFT);
        var rightHalf=north.setValue(ChestBlock.TYPE,net.minecraft.world.level.block.state.properties.ChestType.RIGHT);
        try {
            h.assertTrue(world.isEmptyBlock(c1) && world.isEmptyBlock(c2)
                    && world.isEmptyBlock(c1.above()) && world.isEmptyBlock(c2.above()),
                    "双箱回滚测试场地被占用");
            world.setBlock(c1,north,18);
            var originalBe=(net.minecraft.world.level.block.entity.ChestBlockEntity)world.getBlockEntity(c1);
            h.assertTrue(originalBe!=null,"原单箱方块实体未创建");
            var stack=new ItemStack(Items.DIAMOND,13);
            var customNbt=new net.minecraft.nbt.CompoundTag();
            customNbt.putString("witherstorm_tag","partner_keep_v1");
            customNbt.putInt("witherstorm_seq",42);
            stack.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                    net.minecraft.world.item.component.CustomData.of(customNbt));
            originalBe.setItem(0,stack);
            var originalTag=originalBe.saveWithFullMetadata(world.registryAccess());

            // 1. 漏洞 5b 强负例：写入主格 c2 并升级伴生格 c1 后，在 upgradedPartner/liveStates/createdBEs 尚未登记前提前失败。
            var changes=new ArrayList<net.neoforged.neoforge.common.util.BlockSnapshot>(2);
            var byPos=new java.util.LinkedHashMap<BlockPos,net.neoforged.neoforge.common.util.BlockSnapshot>();
            var preExisting=new java.util.LinkedHashMap<BlockPos,net.minecraft.world.level.block.entity.BlockEntity>();
            world.captureBlockSnapshots=true;
            try {
                world.setBlock(c2,rightHalf,Block.UPDATE_ALL);
                preExisting.put(c1.immutable(),originalBe);
                world.setBlock(c1,leftHalf,Block.UPDATE_ALL);
            } finally {
                world.captureBlockSnapshots=false;
                changes.addAll(world.capturedBlockSnapshots);
                world.capturedBlockSnapshots.clear();
                for (var snap:changes) byPos.putIfAbsent(snap.getPos().immutable(),snap);
            }
            h.assertTrue(byPos.containsKey(c2) && byPos.containsKey(c1)
                    && world.getBlockState(c1)==leftHalf && world.getBlockState(c2)==rightHalf,
                    "双箱升级快照捕获不完整");
            StormNativeAction.rollbackSnapshots(world,byPos,
                    java.util.Map.of(),java.util.Map.of(),java.util.Map.of(),
                    java.util.Map.of(),java.util.Map.of(),preExisting);
            var afterBe=world.getBlockEntity(c1);
            var keptStack=originalBe.getItem(0);
            var keptData=keptStack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
            h.assertTrue(world.isEmptyBlock(c2) && world.getBlockState(c1)==north
                    && afterBe==originalBe && !originalBe.isRemoved()
                    && originalBe.countItem(Items.DIAMOND)==13
                    && keptStack.is(Items.DIAMOND) && keptStack.getCount()==13
                    && keptData!=null && "partner_keep_v1".equals(keptData.copyTag().getString("witherstorm_tag"))
                    && keptData.copyTag().getInt("witherstorm_seq")==42
                    && originalTag.equals(originalBe.saveWithFullMetadata(world.registryAccess())),
                    "提前回滚破坏了伴生单箱状态、原方块实体或箱内物品与 NBT");

            // 2. 漏洞 5a 强负例：仅写入 c2 后模拟 setPlacedBy 提前抛异常，确认内层 finally 已填充 byPos 并干净撤销 c2。
            changes.clear();
            byPos.clear();
            boolean threw=false;
            world.captureBlockSnapshots=true;
            try {
                world.setBlock(c2,rightHalf,Block.UPDATE_ALL);
                throw new IllegalStateException("模拟伴生写入或 setPlacedBy 异常");
            } catch (IllegalStateException expected) {
                threw=true;
            } finally {
                world.captureBlockSnapshots=false;
                changes.addAll(world.capturedBlockSnapshots);
                world.capturedBlockSnapshots.clear();
                for (var snap:changes) byPos.putIfAbsent(snap.getPos().immutable(),snap);
            }
            h.assertTrue(threw && byPos.containsKey(c2),"异常路径未在内层 finally 捕获已写入快照");
            StormNativeAction.rollbackSnapshots(world,byPos,
                    java.util.Map.of(),java.util.Map.of(),java.util.Map.of(),
                    java.util.Map.of(),java.util.Map.of(),java.util.Map.of());
            h.assertTrue(world.isEmptyBlock(c2) && world.getBlockState(c1)==north
                    && world.getBlockEntity(c1)==originalBe && originalBe.countItem(Items.DIAMOND)==13
                    && originalTag.equals(originalBe.saveWithFullMetadata(world.registryAccess())),
                    "异常早退后未能干净撤销主格 c2 或波及了伴生单箱");
        } finally {
            for (var p:new BlockPos[]{c1,c2}) {
                var be=world.getBlockEntity(p);
                if (be instanceof Container c) c.clearContent();
                world.setBlock(p.above(),Blocks.AIR.defaultBlockState(),18);
                world.setBlock(p,Blocks.AIR.defaultBlockState(),18);
            }
        }
        h.succeed();
    }
}
