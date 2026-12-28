package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkDataEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class CargoPlacementTests {
    private static final BlockState CHEST=Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.EAST);
    private static final BlockState BARREL=Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING,Direction.UP);
    private static final BlockState LOG=Blocks.OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS,Direction.Axis.X);

    private abstract static class Test extends StormIntakeTests.Test {
        BlockPos at;
        BlockHitResult face;
        BlockCargo cargo;
        final ItemStack gems=new ItemStack(Items.EMERALD,7);
        final Component name=Component.literal("风中来客");

        Test(GameTestHelper h,int index) { super(h,index); }

        void supply(BlockState state) {
            var origin=source.east(3);
            h.assertTrue(world.isEmptyBlock(origin),"Occupied supply");
            world.setBlockAndUpdate(origin,state);
            if (state.hasBlockEntity()) {
                var box=(RandomizableContainerBlockEntity)world.getBlockEntity(origin);
                gems.set(DataComponents.CUSTOM_NAME,Component.literal("盒中物"));
                box.setItem(4,gems.copy());
                var data=box.saveWithFullMetadata(world.registryAccess());
                data.putString("CustomName",Component.Serializer.toJson(name,world.registryAccess()));
                box.loadWithComponents(data,world.registryAccess());
            }
            cargo=BlockCargo.capture(world,origin);
            cargo.remove(world,origin);
            at=source.north();
            var center=Vec3.atCenterOf(source);
            var eye=center.add(0,0,-4);
            PlayerFixture.look(player,eye,center);
            face=world.clip(new ClipContext(eye,center,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,player));
            h.assertTrue(face.getBlockPos().equals(source) && face.getDirection()==Direction.NORTH,"Wrong face");
            h.assertTrue(CargoPlacement.preflight(player,face,cargo).equals(at) && world.isEmptyBlock(at),"Preflight wrote data");
        }

        boolean place() { return CargoPlacement.place(player,face,cargo,at); }

        void clean() {
            h.assertTrue(world.getEntitiesOfClass(ItemEntity.class,new AABB(at).inflate(5)).isEmpty()
                    && !world.captureBlockSnapshots && !world.restoringBlockSnapshots
                    && world.capturedBlockSnapshots.isEmpty(),"Placement leaked drops or snapshots");
        }

        @Override void cleanup() {
            if (source!=null) {
                for (var p : new BlockPos[]{source.east(3),source.north(),source.north(2),source.north().east()}) {
                    if (world.getBlockEntity(p) instanceof RandomizableContainerBlockEntity box) box.clearContent();
                    world.removeBlock(p,false);
                }
            }
            super.cleanup();
        }
    }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void carriedSingleChest(GameTestHelper h) { positive(h,322,CHEST); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void carriedBarrel(GameTestHelper h) { positive(h,323,BARREL); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void carriedAxis(GameTestHelper h) { positive(h,324,LOG); }

    private static void positive(GameTestHelper h,int index,BlockState state) {
        new Test(h,index) {
            @Override boolean step(VolumeAccess ctx,int frame) {
                supply(state);
                admin=false; // ordinary creative operator, no command privileges
                h.assertTrue(!CargoPlacement.confirmed(player,at,cargo)
                        && !CargoPlacement.place(player,face,cargo,at.east()) && world.isEmptyBlock(at),
                        "Changed target accepted");
                h.assertTrue(place() && cargo.matches(world,at) && CargoPlacement.confirmed(player,at,cargo)
                        && !place(),"No receipt or replay");
                if (state.hasBlockEntity()) {
                    var box=(RandomizableContainerBlockEntity)world.getBlockEntity(at);
                    h.assertTrue(ItemStack.matches(box.getItem(4),gems) && name.equals(box.getCustomName()),"Name or components lost");
                    box.setItem(4,gems.copyWithCount(6));
                    h.assertTrue(!CargoPlacement.confirmed(player,at,cargo),"Stale live contents accepted");
                    box.setItem(4,gems.copy());
                    h.assertTrue(CargoPlacement.confirmed(player,at,cargo),"Matching receipt rejected");
                }
                // Restoring the same live image without a matching on-disk image must not acknowledge.
                cargo.remove(world,at);
                GrowthChunk.confirm(world,at,Blocks.AIR.defaultBlockState());
                cargo.place(world,at);
                h.assertTrue(!CargoPlacement.confirmed(player,at,cargo) && cargo.matches(world,at),"Stale disk accepted");
                clean();
                LogUtils.getLogger().info("FLEX_CARGO_PLACE state={} count={} disk=true staleDisk=denied replay=denied drops=0",
                        state,state.hasBlockEntity()?7:0);
                return true;
            }
        }.run(470);
    }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void exactSurfaceAndOccupants(GameTestHelper h) {
        new Test(h,325) {
            @Override boolean step(VolumeAccess ctx,int frame) {
                supply(CHEST);
                var center=Vec3.atCenterOf(source);
                deny(() -> CargoPlacement.preflight(player,face.withDirection(Direction.UP),cargo));
                deny(() -> CargoPlacement.preflight(player,new BlockHitResult(face.getLocation().add(.2,0,0),
                        Direction.NORTH,source,false),cargo));
                PlayerFixture.look(player,center.add(0,0,-10),center);
                h.assertTrue(!place(),"Reach");
                PlayerFixture.look(player,center.add(0,0,-1),center);
                h.assertTrue(!place(),"Player inside target");
                PlayerFixture.look(player,center.add(0,0,-4),center);
                player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.STICK));
                h.assertTrue(!place(),"Hand changed");
                player.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
                player.setGameMode(GameType.ADVENTURE);
                h.assertTrue(!place(),"Game mode");
                player.setGameMode(GameType.CREATIVE);
                world.setBlockAndUpdate(at.north(),Blocks.STONE.defaultBlockState());
                h.assertTrue(!place(),"Wall");
                world.removeBlock(at.north(),false);
                world.setBlockAndUpdate(at.east(),CHEST);
                h.assertTrue(!place(),"Paired container");
                world.removeBlock(at.east(),false);
                world.setBlockAndUpdate(at,Blocks.STONE.defaultBlockState());
                h.assertTrue(!place() && world.getBlockState(at).is(Blocks.STONE),"Existing block replaced");
                world.removeBlock(at,false);
                var stand=new ArmorStand(world,at.getX()+.5,at.getY(),at.getZ()+.5);
                h.assertTrue(world.addFreshEntity(stand),"No occupant");
                try { h.assertTrue(!place(),"Occupied by entity"); }
                finally { stand.discard(); }
                h.assertTrue(world.isEmptyBlock(at) && CargoPlacement.preflight(player,face,cargo).equals(at),"Denial mutated world");
                var panel=ctx.center(new BlockPos(19,1,1));
                h.assertTrue(!CargoPlacement.clearProjection(rig.projected(),center,center.add(0,0,1),
                        new AABB(panel,panel).inflate(.45)),"Projected occupancy");
                h.assertTrue(!CargoPlacement.clearProjection(rig.projected(),panel.add(0,0,-3),panel,
                        new AABB(at)),"Projected occlusion");
                world.setBlockAndUpdate(at,Blocks.STONE.defaultBlockState());
                var positions=new ArrayList<>(List.of(at));
                var rigid=SubLevelAssemblyHelper.assembleBlocks(world,at,positions,BoundingBox3i.from(positions));
                try {
                    var actual=rigid.logicalPose().transformPosition(Vec3.atCenterOf(rigid.getPlot().getCenterBlock()));
                    h.assertTrue(actual.distanceTo(Vec3.atCenterOf(at))<.01 && world.isEmptyBlock(at),"Wrong rigid fixture");
                    LogUtils.getLogger().info("FLEX_CARGO_RIGID listed={} cachedOverlap={} plotLoaded={}",
                            SubLevelContainer.getContainer(world).getAllSubLevels().contains(rigid),
                            rigid.boundingBox().intersects(new AABB(at).deflate(1e-6)),
                            rigid.getPlot().getLoadedChunks().size());
                    var pose=rigid.logicalPose();
                    var bounds=new dev.ryanhcode.sable.companion.math.BoundingBox3d(new AABB(at).deflate(1e-6)).transformInverse(pose);
                    var mapped=BlockPos.containing(pose.transformPositionInverse(Vec3.atCenterOf(at)));
                    var plot=rigid.getPlot();
                    var resident=plot.getLoadedChunks().iterator().next().getChunk();
                    var key=new net.minecraft.world.level.ChunkPos(mapped);
                    LogUtils.getLogger().info("FLEX_CARGO_RIGID expected={} mapped={} inverse={} plot={} resident={} cell={} contains={} lookup={}",
                            plot.getCenterBlock(),mapped,bounds.toMojang(),plot.getBoundingBox(),resident.getPos(),
                            resident.getBlockState(mapped),plot.contains(key),plot.getChunkHolder(key)!=null);
                    h.assertTrue(!place() && world.isEmptyBlock(at),"Rigid overlap accepted");
                } finally {
                    SubLevelContainer.getContainer(world).removeSubLevel(rigid,SubLevelRemovalReason.REMOVED);
                }
                clean();
                LogUtils.getLogger().info("FLEX_CARGO_PLACE deny=face,point,reach,player,hand,mode,wall,chest,solid,entity,projection,sable drops=0");
                return true;
            }
        }.run(470);
    }

    private enum Hook { VETO, WALL, SWAP, INSERT, SAVE }

    public static final class Change {
        final Test test;
        final Hook hook;
        int calls;
        ChestBlockEntity box;
        Change(Test test,Hook hook) { this.test=test; this.hook=hook; }

        private void swap() {
            var at=test.at;
            var world=test.world;
            var original=(ChestBlockEntity)world.getBlockEntity(at);
            var image=original.saveWithFullMetadata(world.registryAccess());
            original.clearContent();
            world.removeBlockEntity(at);
            box=new ChestBlockEntity(at,CHEST);
            world.setBlockEntity(box);
            box.loadWithComponents(image,world.registryAccess());
        }

        @SubscribeEvent public void onSave(ChunkDataEvent.Save event) {
            if (hook==Hook.SAVE && calls==0 && event.getLevel()==test.world
                    && event.getChunk().getPos().equals(new net.minecraft.world.level.ChunkPos(test.at))) {
                calls++;
                swap();
            }
        }

        @SubscribeEvent public void onPlace(BlockEvent.EntityPlaceEvent event) {
            if (hook==Hook.SAVE || event.getEntity()!=test.player || !event.getPos().equals(test.at)) return;
            calls++;
            var original=(ChestBlockEntity)test.world.getBlockEntity(test.at);
            test.h.assertTrue(original.isEmpty(),"Event saw an undelivered inventory");
            switch (hook) {
                case VETO -> event.setCanceled(true);
                case WALL -> test.world.setBlockAndUpdate(test.at.north(),Blocks.STONE.defaultBlockState());
                case SWAP -> { swap(); event.setCanceled(true); }
                case INSERT -> {
                    box=original;
                    box.setItem(4,new ItemStack(Items.COAL,3));
                }
                default -> throw new AssertionError();
            }
        }
    }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void placementCanceled(GameTestHelper h) { changed(h,326,Hook.VETO); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void occludedDuringPlace(GameTestHelper h) { changed(h,327,Hook.WALL); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void emptyShellReplaced(GameTestHelper h) { changed(h,328,Hook.SWAP); }

    @GameTest(template = "joint",timeoutTicks = 500)
    public static void shellAndSaveReplaced(GameTestHelper h) { changed(h,329,Hook.INSERT); }

    private static void changed(GameTestHelper h,int index,Hook first) {
        new Test(h,index) {
            @Override boolean step(VolumeAccess ctx,int frame) {
                supply(CHEST);
                var hook=frame==0 ? first : Hook.SAVE;
                var change=new Change(this,hook);
                NeoForge.EVENT_BUS.register(change);
                boolean rollback=hook==Hook.VETO || hook==Hook.WALL;
                try {
                    if (rollback) h.assertTrue(!place(),"Veto ignored");
                    else deny(this::place);
                } finally { NeoForge.EVENT_BUS.unregister(change); }
                h.assertTrue(change.calls==1,"Missing or repeated callback " + hook);
                if (rollback) {
                    h.assertTrue(world.isEmptyBlock(at) && world.getBlockEntity(at)==null
                            && !CargoPlacement.confirmed(player,at,cargo),"Bad rollback");
                    if (hook==Hook.WALL) world.removeBlock(at.north(),false);
                    h.assertTrue(place() && CargoPlacement.confirmed(player,at,cargo),"Retry failed");
                } else {
                    h.assertTrue(world.getBlockEntity(at)==change.box,"Foreign box rolled back");
                    var item=change.box.getItem(4);
                    h.assertTrue(switch (hook) {
                        case SWAP -> item.isEmpty();
                        case INSERT -> item.is(Items.COAL) && item.getCount()==3;
                        case SAVE -> ItemStack.matches(gems,item);
                        default -> false;
                    },"Foreign contents changed");
                }
                clean();
                LogUtils.getLogger().info("FLEX_CARGO_PLACE hook={} rollback={} pending={} drops=0",hook,rollback,!rollback);
                if (hook==Hook.INSERT) {
                    change.box.clearContent();
                    world.removeBlock(at,false);
                    return false;
                }
                return true;
            }
        }.run(470);
    }
}
