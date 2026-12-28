package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.logistics.vault.ItemVaultBlockEntity;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;
import org.slf4j.Logger;

@GameTestHolder("witherstorm_create_lab")
@PrefixGameTestTemplate(false)
public final class CreateLabTests {
    private static final Logger LOG = LogUtils.getLogger();

    @GameTest(template = "joint", timeoutTicks = 850)
    public static void transmissionAndVault(GameTestHelper h) {
        new RigFixture(h, 6, true) {
            int frame, samples, slot;
            float rpm;
            Vec3 start;
            int unloaded;
            KineticBlockEntity previousMotor;
            ItemVaultBlockEntity previousVault;
            final List<Integer> controls = new ArrayList<>();
            final BlockPos power = origin.offset(19,2,2);
            final BlockPos gap = shaft(35);
            final BlockState axle = block("shaft").setValue(BlockStateProperties.AXIS, Direction.Axis.X);

            BlockPos shaft(int x) { return origin.offset(x,1,2); }
            BlockPos vault(int x) { return origin.offset(x,1,3); }
            BlockState block(String name) {
                var value = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("create",name));
                h.assertTrue(value != Blocks.AIR, "Missing Create block " + name);
                return value.defaultBlockState();
            }

            void put(BlockPos pos, BlockState state) {
                h.assertTrue(grid.isEmptyBlock(pos) && grid.setBlockAndUpdate(pos,state), "Could not place " + pos);
            }

            KineticBlockEntity kinetic(int x) {
                h.assertTrue(grid.getBlockEntity(shaft(x)) instanceof KineticBlockEntity, "No kinetics at " + x);
                return (KineticBlockEntity)grid.getBlockEntity(shaft(x));
            }

            ItemVaultBlockEntity store(int x) {
                h.assertTrue(grid.getBlockEntity(vault(x)) instanceof ItemVaultBlockEntity, "No vault at " + x);
                return (ItemVaultBlockEntity)grid.getBlockEntity(vault(x));
            }

            IItemHandler items(int x) {
                var result = grid.getCapability(Capabilities.ItemHandler.BLOCK,vault(x),Direction.UP);
                h.assertTrue(result != null, "Missing item capability at " + x);
                return result;
            }

            void checkStore(int expected) {
                var controller = store(35).getControllerBE();
                h.assertTrue(controller != null && controller.getHeight() == 3 && controller.getWidth() == 1,
                        "Vault did not form a 1x1x3 multiblock");
                int total = 0;
                for (int x = 35; x <= 37; x++) {
                    var vault = store(x);
                    var local = new BlockPos(x,1,3);
                    h.assertTrue(rig.connectivity().rooted(local) && !rig.connectivity().controlled(local)
                            && rig.projected().cells.getBlockState(local) == grid.getBlockState(vault(x)),
                            "Vault detached or treated as a structural support " + x);
                    h.assertTrue(vault.getControllerBE() == controller, "Split vault at " + x);
                    var own = vault.getInventoryOfBlock();
                    for (int i = 0; i < own.getSlots(); i++) {
                        var stack = own.getStackInSlot(i);
                        if (stack.isEmpty()) continue;
                        h.assertTrue(stack.is(Items.DIAMOND), "Foreign item");
                        total += stack.getCount();
                    }
                }
                h.assertTrue(total == expected && items(37).getStackInSlot(slot).getCount() == expected,
                        "Vault lost or duplicated items " + total + "/" + expected);
            }

            void checkKinetics(int sign) {
                var motor = kinetic(2);
                h.assertTrue(motor.getSpeed() == rpm && rpm != 0 && motor.network != null, "Motor stalled");
                h.assertTrue(grid.getBlockState(shaft(19)).getValue(BlockStateProperties.POWERED) == (sign < 0),
                        "Gearshift ignored redstone input");
                for (int x = 2; x <= 40; x++) {
                    if (x == 35 && sign == 0) continue;
                    boolean unpowered = sign == 0 && x > 35;
                    float expected = unpowered ? 0 : sign < 0 && x > 19 ? -rpm : rpm;
                    var k = kinetic(x);
                    h.assertTrue(k.getSpeed() == expected && (unpowered || motor.network.equals(k.network)),
                            "Frame " + frame + " shaft " + x + " RPM " + k.getSpeed() + " expected " + expected);
                    var local = new BlockPos(x,1,2);
                    h.assertTrue(rig.connectivity().rooted(local) && !rig.connectivity().controlled(local)
                            && rig.projected().cells.getBlockState(local) == grid.getBlockState(shaft(x)),
                            "Machine detached from projected grid at " + local);
                }
                samples++;
            }

            @Override boolean sample() {
                frame++;
                h.assertTrue(rig.obstacle() == null, "Rig stalled " + rig.status());
                int n = rig.controlCount();
                if (controls.isEmpty() || controls.getLast() != n) controls.add(n);
                if (frame == 1) {
                    h.assertTrue((origin.getX() & 15) == 12, "Invalid chunk seam");
                    for (int x = 3; x <= 40; x++) put(shaft(x), x == 19
                            ? block("gearshift").setValue(BlockStateProperties.AXIS, Direction.Axis.X) : axle);
                    put(shaft(2),block("creative_motor").setValue(BlockStateProperties.FACING,Direction.EAST));
                    for (int x = 35; x <= 37; x++)
                        put(vault(x),block("item_vault").setValue(BlockStateProperties.HORIZONTAL_AXIS,Direction.Axis.X));
                    LOG.info("FLEX_CREATE_PLACED x=2..40 seams=3/4,19/20,35/36 chunks=4 vault=35..37");
                }
                if (frame < 30) return false;
                if (frame == 30) {
                    rpm = kinetic(2).getSpeed();
                    start = rig.projected().map.project(40.5,1.5,2.5);
                    h.assertTrue(rig.pose().straight(), "Expected straight rig");
                    checkKinetics(1);
                    LOG.info("FLEX_CREATE_STATIC motor={} output={} slots={} width={} length={}",
                            rpm,kinetic(40).getSpeed(),items(35).getSlots(),store(35).getWidth(),store(35).getHeight());
                    int slots = items(35).getSlots();
                    h.assertTrue(slots == 3 * store(35).getInventoryOfBlock().getSlots(), "Missing shared slots");
                    slot = slots - 1;
                    checkStore(0);
                    h.assertTrue(items(35).insertItem(slot,new ItemStack(Items.DIAMOND,17),false).isEmpty(), "Insertion failed");
                    rig.setTarget("bend",88);
                }
                if (frame <= 193 || frame >= 239) checkStore(17);
                if (frame == 193) {
                    var middle = store(36).getInventoryOfBlock();
                    for (int i = 0; i < middle.getSlots(); i++)
                        h.assertTrue(middle.getStackInSlot(i).isEmpty(), "Refusing to remove occupied vault");
                    h.assertTrue(grid.removeBlock(vault(36),false), "Vault removal failed");
                }
                if (frame == 216) {
                    var left = items(35);
                    var right = items(37);
                    h.assertTrue(store(35).getControllerBE() == store(35) && store(37).getControllerBE() == store(37)
                            && left.getSlots()*3 == slot+1 && right.getSlots()*3 == slot+1,
                            "Split vault retained shared capability");
                    int diamonds = 0;
                    for (var inventory : List.of(left,right)) for (int i = 0; i < inventory.getSlots(); i++) {
                        var stack = inventory.getStackInSlot(i);
                        if (!stack.isEmpty()) {
                            h.assertTrue(stack.is(Items.DIAMOND), "Foreign item after vault split");
                            diamonds += stack.getCount();
                        }
                    }
                    h.assertTrue(diamonds == 17, "Inventory loss after split");
                    LOG.info("FLEX_CREATE_SPLIT slots={}/{} diamonds={} yaw={}",left.getSlots(),right.getSlots(),diamonds,rig.pose().yaw());
                    put(vault(36),block("item_vault").setValue(BlockStateProperties.HORIZONTAL_AXIS,Direction.Axis.X));
                }
                if (frame == 239) LOG.info("FLEX_CREATE_REFORMED slots={} diamonds={} yaw={}",
                        items(35).getSlots(),items(37).getStackInSlot(slot).getCount(),rig.pose().yaw());
                if (frame > 30 && (frame <= 60 || frame >= 99 && frame <= 110 || frame >= 139))
                    checkKinetics(1);
                if (frame == 60) put(power,Blocks.REDSTONE_BLOCK.defaultBlockState());
                if (frame >= 68 && frame <= 90) checkKinetics(-1);
                if (frame == 90) {
                    LOG.info("FLEX_CREATE_REVERSE motor={} output={} yaw={}",rpm,kinetic(40).getSpeed(),rig.pose().yaw());
                    h.assertTrue(grid.removeBlock(power,false), "Power removal failed");
                }
                if (frame == 110) h.assertTrue(grid.removeBlock(gap,false), "Shaft removal failed");
                if (frame >= 118 && frame <= 130) checkKinetics(0);
                if (frame == 130) {
                    LOG.info("FLEX_CREATE_GAP before={} after={} yaw={}",kinetic(34).getSpeed(),kinetic(40).getSpeed(),rig.pose().yaw());
                    put(gap,axle);
                }
                if (frame == 175) {
                    LOG.info("FLEX_CREATE_SLEEP output={} vault={} controls={}",kinetic(40).getSpeed(),items(37).getStackInSlot(slot).getCount(),n);
                    var tag = rig.save(new CompoundTag(),world.registryAccess());
                    previousMotor = kinetic(2);
                    previousVault = store(37);
                    rig.sleep();
                    h.assertTrue(!rig.ownsResources(),"Retained rig resources");
                    h.runAfterDelay(140,() -> {
                        for (int x = origin.getX() >> 4; x <= shaft(40).getX() >> 4; x++)
                            if (grid.getChunkSource().getChunkNow(x,origin.getZ() >> 4) == null) unloaded++;
                        rig = FlexRig.read(tag,world.registryAccess());
                    });
                }
                if (frame == 176) {
                    h.assertTrue(unloaded == 4 && kinetic(2) != previousMotor && store(37) != previousVault,
                            "No real chunk reload, unloaded=" + unloaded);
                    LOG.info("FLEX_CREATE_RELOAD unloaded={} motorReplaced=true vaultReplaced=true output={} diamonds={}",
                            unloaded,kinetic(40).getSpeed(),items(37).getStackInSlot(slot).getCount());
                }
                if (frame < 300) return false;
                double travel = rig.projected().map.project(40.5,1.5,2.5).distanceTo(start);
                h.assertTrue(controls.equals(List.of(3,5,9)) && travel > 20 && Math.abs(rig.pose().yaw()-88) < 1,
                        "Insufficient drive motion " + controls + " " + travel + " " + rig.status());
                var out = items(37).extractItem(slot,17,false);
                h.assertTrue(out.is(Items.DIAMOND) && out.getCount()==17,"Extraction failed");
                checkStore(0);
                h.assertTrue(grid.getEntitiesOfClass(ItemEntity.class,new AABB(vault(36)).inflate(16),
                        e -> e.getItem().is(Items.DIAMOND)).isEmpty(), "Duplicated loose diamond");
                LOG.info("FLEX_CREATE_OK motor={} output={} samples={} controls={} yaw={} projectedTravel={} slots={} extracted={} left=0 loose=0",
                        rpm,kinetic(40).getSpeed(),samples,controls,rig.pose().yaw(),travel,slot+1,out.getCount());
                return true;
            }
        }.run(780);
    }
}
