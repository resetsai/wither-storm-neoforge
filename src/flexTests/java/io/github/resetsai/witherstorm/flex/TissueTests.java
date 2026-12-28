package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TissueTests {
    private static final BlockPos SITE = new BlockPos(19,1,0), PANEL = SITE.south();

    @GameTest(template = "joint",timeoutTicks = 450)
    public static void identityAndLining(GameTestHelper h) {
        new RigFixture(h,210,true) {
            int frame;
            @Override boolean sample() {
                var ledger = rig.growth;
                var tissue = ledger.tissue;
                var at = origin.offset(PANEL);
                switch (frame++) {
                    case 0 -> {
                        h.assertTrue(tissue.registered(PANEL) && !tissue.assimilated(PANEL)
                                && !tissue.registered(PulseCore.SOCKET) && !tissue.registered(SITE),"Invalid fresh registration");
                        try { tissue.register(rig,new BlockPos(48,0,0),Blocks.STONE.defaultBlockState()); h.fail("Outside volume"); }
                        catch (IllegalStateException expected) {}
                        grid.removeBlock(at,false); // geometric damage detected on the next captured state
                    }
                    case 1 -> {
                        h.assertTrue(tissue.damaged(PANEL) && ledger.front(rig,PANEL).reason()==WoundFront.Reason.READY,
                                "Natural damage not repairable");
                        grid.setBlockAndUpdate(at,Blocks.GLASS.defaultBlockState());
                        ledger.protect(PANEL);
                    }
                    case 2 -> {
                        h.assertTrue(ledger.front(rig,PANEL).reason()==WoundFront.Reason.GLASS,"Glass did not seal wound");
                        grid.setBlockAndUpdate(at,Blocks.STONE.defaultBlockState());
                        ledger.protect(PANEL);
                    }
                    case 3 -> {
                        h.assertTrue(!tissue.assimilated(PANEL) && ledger.front(rig,PANEL).reason()==WoundFront.Reason.OCCUPIED,
                                "Player block assimilated");
                        grid.removeBlock(at,false);
                        ledger.protect(PANEL);
                    }
                    default -> {
                        h.assertTrue(ledger.front(rig,PANEL).reason()==WoundFront.Reason.READY,"Ordinary edits acted as reservations");
                        ledger.reserve(rig,PANEL,PANEL);
                        h.assertTrue(ledger.front(rig,PANEL).reason()==WoundFront.Reason.PROTECTED,"Reservation ignored");
                        var saved = ledger.save();
                        var copy = new GrowthLedger();
                        copy.read(saved,rig);
                        h.assertTrue(copy.save().equals(saved) && copy.tissue.damaged(PANEL)
                                && copy.front(rig,PANEL).reason()==WoundFront.Reason.PROTECTED,"Damage or reservation lost");
                        var old = saved.copy();
                        old.remove("Tissue");
                        old.remove("Permanent");
                        var legacy = new GrowthLedger();
                        legacy.read(old,rig);
                        h.assertTrue(!legacy.tissue.registered(PANEL) && legacy.tissue.covered().isEmpty(),
                                "Guessing player ownership in an old save");
                        LogUtils.getLogger().info("FLEX_TISSUE_TEST fresh={} excludedCore=true damage=detected glass=blocked playerStone=untouched removedCover=ready reserved=blocked reload=ok legacy=unclaimed",tissue.size());
                        return true;
                    }
                }
                return false;
            }
        }.run(420);
    }

    public static final class Veto {
        final BlockPos target;
        boolean spawn;
        int calls;
        Veto(BlockPos target) { this.target = target; }
        @SubscribeEvent public void onBreak(BlockEvent.BreakEvent event) {
            if (!spawn && event.getPos().equals(target)) {
                calls++;
                event.setCanceled(true);
            }
        }
        @SubscribeEvent public void onJoin(EntityJoinLevelEvent event) {
            if (spawn && event.getEntity() instanceof ItemEntity item && item.position().distanceToSqr(exit)<4) {
                calls++;
                event.setCanceled(true);
            }
        }
        Vec3 exit;
    }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void assimilatedHarvest(GameTestHelper h) { harvest(h,211,false); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void assimilatedSilk(GameTestHelper h) { harvest(h,212,true); }

    private static void harvest(GameTestHelper h,int index,boolean silk) {
        new StormIntakeTests.Test(h,index) {
            final BlockPos target = origin.offset(SITE);
            final ItemStack gems = new ItemStack(Items.DIAMOND,5);
            final Veto veto = new Veto(target);
            boolean installed;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    ledger.read(rig.growth.save(),rig);
                    world.setBlockAndUpdate(source,Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.NORTH));
                    var box = (ChestBlockEntity)world.getBlockEntity(source);
                    gems.set(DataComponents.CUSTOM_NAME,Component.literal("试验"));
                    box.setItem(7,gems.copy());
                    intake.start(ctx,source,source);
                    h.assertTrue(!ledger.tissue.assimilated(SITE),"Covered before delivery");
                    return false;
                }
                if (!installed) {
                    intake.tick(rig,world,grid);
                    if (grid.isEmptyBlock(target)) {
                        h.assertTrue(frame<100,"No delivery " + intake.status());
                        return false;
                    }
                    h.assertTrue(ledger.tissue.covered().equals(Set.of(SITE)),"Delivery did not claim material");
                    rig.growth.read(ledger.save(),rig);
                    installed = true;
                    return false;
                }
                var box = (ChestBlockEntity)grid.getBlockEntity(target);
                var center = ctx.center(SITE);
                PlayerFixture.look(player,center.add(0,0,-3),center);
                var hit = Aim.pick(player,rig.projected());
                h.assertTrue(hit!=null && hit.pos().equals(SITE),"No chest hit");
                var state = box.getBlockState();
                var tool = new ItemStack(Items.DIAMOND_PICKAXE);
                if (silk) tool.enchant(world.registryAccess().registryOrThrow(Registries.ENCHANTMENT)
                        .getHolderOrThrow(Enchantments.SILK_TOUCH),1);
                player.setItemInHand(InteractionHand.MAIN_HAND,tool);
                box.setItem(7,gems.copyWithCount(3)); // current inventory, not the payload at capture
                veto.exit = center;
                NeoForge.EVENT_BUS.register(veto);
                try {
                    h.assertTrue(!BlockEdits.destroy(ctx,hit,state),"Break veto ignored");
                    veto.spawn = true;
                    h.assertTrue(!BlockEdits.destroy(ctx,hit,state),"Output veto ignored");
                } finally { NeoForge.EVENT_BUS.unregister(veto); }
                h.assertTrue(veto.calls==2 && box.getItem(7).getCount()==3 && rig.growth.tissue.assimilated(SITE),
                        "Veto lost ownership or contents");
                h.assertTrue(BlockEdits.destroy(ctx,hit,state),"Cannot harvest assimilated chest");
                h.assertTrue(!BlockEdits.destroy(ctx,hit,state),"Repeated break replayed");
                var drops = world.getEntitiesOfClass(ItemEntity.class,new AABB(center,center).inflate(2));
                h.assertTrue(drops.size()==1 && grid.isEmptyBlock(target) && box.isEmpty()
                        && grid.getEntitiesOfClass(ItemEntity.class,new AABB(target).inflate(2)).isEmpty(),
                        "Wrong number of drops");
                var result = drops.getFirst().getItem();
                h.assertTrue(result.getCount()==1 && (silk ? result.is(Items.CHEST)
                        && ItemStack.matches(gems.copyWithCount(3),result.get(DataComponents.CONTAINER).getStackInSlot(7))
                        : result.is(ShellBlocks.STORM.get().asItem()) && !result.has(DataComponents.CONTAINER)),
                        "Output was not one sealed item or one empty storm block");
                drops.getFirst().discard();
                var saved = rig.growth.save();
                h.assertTrue(saved.getLongArray("Grown").length==1 && rig.growth.tissue.covered().isEmpty()
                        && rig.growth.tissue.damaged(SITE),"Harvest confused history and current ownership");
                LogUtils.getLogger().info("FLEX_TISSUE_TEST creative=true silk={} veto=break,spawn history=1 covered=0 damaged=1 dropped={} currentContents={}",silk,result.getItem(),silk ? 3 : 0);
                return true;
            }
        }.run(475);
    }
}
