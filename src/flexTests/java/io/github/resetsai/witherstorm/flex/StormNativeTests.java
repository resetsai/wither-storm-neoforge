package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormScore;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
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
        throw new AssertionError("Missing "+item+" playerInventory="+playerInventory);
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
        if (!(world.getServer() instanceof GameTestServer)) throw new IllegalStateException("GT only");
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
            world.setBlock(adj,Blocks.CHEST.defaultBlockState(),18);
            h.assertTrue(!StormNativeAction.matchesTarget(chestA,chestB,srcB,world,chunk,head,chest,false),
                    "Adjacent chest accepted");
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
}
