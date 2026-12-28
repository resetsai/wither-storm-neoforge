package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TissueRepairTests {
    private static final BlockPos SITE = new BlockPos(19,1,1);

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void damagedArmRepaired(GameTestHelper h) { exercise(h,213,false); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void reservedArmNotRepaired(GameTestHelper h) { exercise(h,214,true); }

    private static void exercise(GameTestHelper h,int index,boolean reserved) {
        new StormIntakeTests.Test(h,index) {
            final BeamExcavation beam = new BeamExcavation();
            final BlockPos target = origin.offset(SITE);
            Vec3 mouth;
            ItemEntity delivered;
            int age;
            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    grid.removeBlock(target,false);
                    if (reserved) rig.growth.reserve(rig,SITE,SITE);
                    else rig.growth.protect(SITE); // player dug the wound
                    mouth = Vec3.atCenterOf(source).add(0,0,-6);
                    rig.setTarget("bend",4);
                    world.setBlockAndUpdate(source,Blocks.CALCITE.defaultBlockState());
                    beam.start(player,source,source);
                    return false;
                }
                if (frame==1) {
                    ledger.read(rig.growth.save(),rig);
                    h.assertTrue(ledger.tissue.damaged(SITE) && grid.isEmptyBlock(target),"Wound auto-filled");
                    var loose = new ItemEntity(world,mouth.x,mouth.y,mouth.z,new ItemStack(Items.CALCITE));
                    h.assertTrue(world.addFreshEntity(loose),"Missing loose item");
                    try {
                        h.assertTrue(!ledger.heal(ctx,loose) && loose.isAlive() && grid.isEmptyBlock(target),
                                "Unrelated drop caused a repair");
                    } finally { loose.discard(); }
                }
                var hit = frame==1 ? world.clip(new ClipContext(mouth,Vec3.atCenterOf(source),
                        ClipContext.Block.OUTLINE,ClipContext.Fluid.ANY,player)) : null;
                var arrivals = beam.tick(world,mouth,hit);
                if (delivered==null) {
                    h.assertTrue(frame<40 && grid.isEmptyBlock(target),"No physical delivery or early repair");
                    if (arrivals.isEmpty()) return false;
                    delivered = arrivals.getFirst();
                    h.assertTrue(world.isEmptyBlock(source) && delivered.getItem().is(Items.CALCITE)
                            && delivered.getItem().getCount()==1,"Source was not exchanged for one item");
                }
                if (reserved) {
                    h.assertTrue(!ledger.heal(ctx,delivered) && grid.isEmptyBlock(target)
                            && ledger.tissue.damaged(SITE) && delivered.isAlive(),"Consumed material for reserved cell");
                    beam.stop();
                    h.assertTrue(!delivered.hasPickUpDelay() && !ledger.heal(ctx,delivered),"Released item remained authorized");
                    LogUtils.getLogger().info("FLEX_REPAIR_TEST naturalDamage=detected reservation=blocked freeItem=1 noBeamReplay=true");
                    return true;
                }
                switch (age++) {
                    case 0 -> {
                        grid.setBlockAndUpdate(target,Blocks.GLASS.defaultBlockState());
                        ledger.protect(SITE);
                    }
                    case 1 -> {
                        h.assertTrue(!ledger.heal(ctx,delivered) && delivered.isAlive()
                                && grid.getBlockState(target).is(Blocks.GLASS),"Glass consumed material");
                        grid.removeBlock(target,false);
                    }
                    case 2 -> {
                        admin = false;
                        h.assertTrue(!ledger.heal(ctx,delivered),"Authorization loss ignored");
                        admin = true;
                        var denied = new GrowthTests.Veto(rig.id());
                        NeoForge.EVENT_BUS.register(denied);
                        try { h.assertTrue(!ledger.heal(ctx,delivered),"Absorb veto ignored"); }
                        finally { NeoForge.EVENT_BUS.unregister(denied); }
                        var veto = new GrowthTests.PlaceVeto(player,target,false);
                        NeoForge.EVENT_BUS.register(veto);
                        try { h.assertTrue(!ledger.heal(ctx,delivered),"Place veto ignored"); }
                        finally { NeoForge.EVENT_BUS.unregister(veto); }
                        h.assertTrue(denied.calls==1 && veto.calls==1 && grid.isEmptyBlock(target) && delivered.isAlive(),
                                "Veto lost material " + denied.calls + "/" + veto.calls);
                        h.assertTrue(ledger.heal(ctx,delivered) && delivered.isRemoved()
                                && !ledger.heal(ctx,delivered) && grid.getBlockState(target).is(Blocks.CALCITE)
                                && ledger.tissue.assimilated(SITE) && !ledger.tissue.damaged(SITE),
                                "Failed single debit into wound");
                        rig.growth.read(ledger.save(),rig);
                    }
                    default -> {
                        h.assertTrue(rig.projected().cells.getBlockState(SITE).is(Blocks.CALCITE)
                                && rig.growth.tissue.covered().contains(SITE) && !rig.growth.tissue.damaged(SITE)
                                && world.getEntity(delivered.getUUID())==null,"Repair missing after refresh");
                        LogUtils.getLogger().info("FLEX_REPAIR_TEST source=calcite loose=blocked glass=blocked revoke=blocked absorbVeto=blocked placeVeto=rollback delivered=1 consumed=1 covered=1 replay=0 reload=ok");
                        return true;
                    }
                }
                return false;
            }
            @Override void cleanup() {
                beam.stop();
                if (delivered!=null) delivered.discard();
                super.cleanup();
            }
        }.run(465);
    }
}
