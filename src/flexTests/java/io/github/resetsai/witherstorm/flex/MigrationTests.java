package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.IOUtilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class MigrationTests {
    private static final String FLEX = "witherstorm_flex";
    private static final SavedData.Factory<FlexRig> READER = new SavedData.Factory<>(
            () -> { throw new AssertionError("Unexpected implicit creation"); },FlexRig::read);

    // Independent fixture for the original 65d7f12 schema. Do not derive it from today's writer.
    private static CompoundTag first(UUID id,BlockPos anchor,BlockPos origin) {
        var tag = new CompoundTag();
        tag.putInt("Format",1);
        tag.putUUID("Id",id);
        tag.putLong("Anchor",anchor.asLong());
        tag.putLong("Origin",origin.asLong());
        tag.putBoolean("Installed",true);
        tag.putBoolean("Sleeping",false);
        tag.putLong("Version",812);
        tag.putInt("Bend",15);
        tag.putInt("Pitch",-4);
        tag.putInt("Shift",1);
        tag.putDouble("Angle",8.5);
        tag.putDouble("Inclination",-2.5);
        tag.putDouble("Offset",.45);
        return tag;
    }

    private static void write(Path path,CompoundTag data) throws IOException {
        var wrapper = new CompoundTag();
        wrapper.put("data",data);
        NbtUtils.addCurrentDataVersion(wrapper);
        NbtIo.writeCompressed(wrapper,path);
    }

    private static DimensionDataStorage open(GameTestHelper h,Path folder) {
        var level = h.getLevel();
        return new DimensionDataStorage(folder.toFile(),level.getServer().getFixerUpper(),level.registryAccess());
    }

    private static CompoundTag oldPlots() {
        var old = new CompoundTag();
        old.putUUID("Base",UUID.randomUUID());
        old.putUUID("Arm",UUID.randomUUID());
        old.putLong("Anchor",new BlockPos(25,112,-127).asLong());
        old.putInt("Bend",12);
        old.putInt("Pitch",6);
        old.putInt("Shift",2);
        return old;
    }

    private static void close(Path folder) throws IOException {
        IOUtilities.waitUntilIOWorkerComplete();
        Files.deleteIfExists(folder.resolve(FLEX+".dat"));
        Files.deleteIfExists(folder.resolve("witherstorm_blockrig.dat"));
        Files.delete(folder);
    }

    private static void deny(GameTestHelper h,FlexRig current,Path directory) {
        boolean denied = false;
        try { FlexRig.requireVacant(current,directory); }
        catch (IllegalStateException expected) { denied = true; }
        h.assertTrue(denied,"Existing registry not protected");
    }

    @GameTest(template = "joint")
    public static void registryFiles(GameTestHelper h) throws IOException {
        var folder = Files.createTempDirectory("witherstorm-migration-");
        try {
            var old = folder.resolve("witherstorm_blockrig.dat");
            var newer = folder.resolve(FLEX+".dat");
            var plots = oldPlots();
            write(old,plots);
            byte[] original = Files.readAllBytes(old);
            var storage = open(h,folder);
            var empty = storage.get(READER,FLEX);
            h.assertTrue(empty==null && Files.notExists(newer),"Flex created from Plot data");
            FlexRig.requireVacant(empty,folder);
            var id = UUID.randomUUID();
            var valid = first(id,new BlockPos(25,112,-127),Workshop.ORIGIN);
            deny(h,FlexRig.read(valid,h.getLevel().registryAccess()),folder);
            var invalid = valid.copy();
            invalid.putInt("Format",2);
            write(newer,invalid);
            var before = Files.readAllBytes(newer);
            // Reproduce DimensionDataStorage's cached null after an unsuccessful load
            // without deliberately logging a server-side error during healthy CI.
            var cached = storage.get(READER,FLEX);
            h.assertTrue(cached==null,"Expected a cached miss");
            deny(h,cached,folder);
            storage.save();
            IOUtilities.waitUntilIOWorkerComplete();
            h.assertTrue(Arrays.equals(before,Files.readAllBytes(newer)),"Overwrote unrecognized format");
            for (var key : new String[]{"Origin","Anchor"}) {
                var wrong = valid.copy();
                wrong.putString(key,"unparseable");
                reject(h,wrong);
            }
            reject(h,plots);
            reject(h,invalid);
            write(newer,valid);
            var fresh = open(h,folder);
            var loaded = fresh.get(READER,FLEX);
            h.assertTrue(loaded!=null && loaded.id().equals(id),"Valid v1 did not load");
            deny(h,loaded,folder);
            loaded.setDirty();
            fresh.save();
            IOUtilities.waitUntilIOWorkerComplete();
            h.assertTrue(open(h,folder).get(READER,FLEX).id().equals(id)
                    && Arrays.equals(original,Files.readAllBytes(old)),"Round trip modified legacy plots");
            LogUtils.getLogger().info("MIGRATE_FILES isolated=true unknown=preserved wrongAddress=rejected valid=reopened");
        } finally { close(folder); }
        h.succeed();
    }

    private static void reject(GameTestHelper h,CompoundTag tag) {
        boolean denied = false;
        try { FlexRig.read(tag,h.getLevel().registryAccess()); }
        catch (IllegalArgumentException expected) { denied = true; }
        h.assertTrue(denied,"Invalid header accepted "+tag);
    }

    @GameTest(template = "joint",timeoutTicks = 1050)
    public static void firstRoom(GameTestHelper h) { new Room(h,false).run(950); }

    @GameTest(template = "joint",timeoutTicks = 1050)
    public static void threeFrameArm(GameTestHelper h) { new Room(h,true).run(950); }

    private static final class Room extends RigFixture {
        final boolean arm;
        final BlockPos box = origin.offset(8,1,4);
        final BlockPos hole = origin.offset(7,4,0);
        final BlockPos custom = origin.offset(6,1,2);
        final UUID id = rig.id();
        Container chest;
        int age;

        Room(GameTestHelper h,boolean arm) {
            super(h,arm ? 141 : 140,arm);
            this.arm = arm;
        }

        // c44fb84 used the same placement mask with three vanilla materials.
        void oldShell() {
            for (var p : BlockPos.betweenClosed(origin.offset(Workshop.MIN),origin.offset(Workshop.ARM_MAX))) {
                var block = grid.getBlockState(p).getBlock();
                var old = block==ShellBlocks.PLATE.get() ? Blocks.OBSIDIAN :
                        block==ShellBlocks.VEIN.get() ? Blocks.CRYING_OBSIDIAN :
                        block==ShellBlocks.NODE.get() ? Blocks.PEARLESCENT_FROGLIGHT : null;
                if (old!=null) grid.setBlockAndUpdate(p.immutable(),old.defaultBlockState());
            }
        }

        CompoundTag legacy() {
            var tag = first(id,anchor,origin);
            if (!arm) return tag;
            tag.putBoolean("Arm",true);
            tag.putLong("Revision",44);
            tag.putDouble("Stretch",1);
            tag.putInt("Extend",0);
            tag.putDouble("Phase",0);
            tag.putInt("Sway",0);
            var ledger = new CompoundTag();
            ledger.putString("Stage","EMPTY");
            ledger.putLongArray("Reserved",new long[]{custom.subtract(origin).asLong()});
            ledger.putLongArray("Grown",new long[0]);
            tag.put("Growth",ledger);
            var pose = new CompoundTag();
            pose.putDouble("X",anchor.getX());
            pose.putDouble("Y",anchor.getY()+.5);
            pose.putDouble("Z",anchor.getZ()+3.);
            pose.putDouble("Scale",1);
            for (var frame : new String[]{"A","B","C"}) {
                for (String axis : new String[]{"x","y","z"}) pose.putDouble(frame+axis,0);
                pose.putDouble(frame+"w",1);
            }
            tag.put("SafePose",pose);
            return tag;
        }

        void restore(CompoundTag old) {
            rig.release();
            rig = FlexRig.read(old,world.registryAccess());
            var current = rig.save(new CompoundTag(),world.registryAccess());
            for (var key : old.getAllKeys()) if (!key.equals("SafePose"))
                h.assertTrue(old.get(key).equals(current.get(key)),"Value changed "+key);
            h.assertTrue(!rig.ownsResources() && rig.id().equals(id) && rig.arm()==arm && !rig.core.enabled()
                    && current.getDouble("Stretch")==1 && current.getDouble("Amplitude")==0
                    && !current.contains("Twist") && !current.contains("Roll")
                    && rig.base().equals(Vec3.atLowerCornerOf(anchor)) && rig.goal().equals(rig.base()),
                    "Incorrect defaults on load");
            if (arm) h.assertTrue(current.getCompound("SafePose").getInt("Frames")==3,"Old A/B/C pose not converted");
        }

        void checkInventory() {
            int emeralds = chest.countItem(Items.EMERALD);
            for (int x=3;x<=7;x++) {
                var hopper = (Container) grid.getBlockEntity(origin.offset(x,1,4));
                emeralds += hopper.countItem(Items.EMERALD);
                h.assertTrue(hopper.countItem(Items.DIAMOND)==0,"Diamonds left the chest");
            }
            h.assertTrue(emeralds==3 && chest.countItem(Items.DIAMOND)==7 && grid.getBlockEntity(box)==chest,
                    "Inventory changed identity, lost items or duplicated cargo");
        }

        @Override boolean sample() {
            int t = ++age;
            if (t==1) {
                if (arm) oldShell();
                h.assertTrue(grid.getBlockState(hole).is(Blocks.DEEPSLATE_BRICKS) && grid.isEmptyBlock(custom),
                        "Test geometry changed");
                grid.removeBlock(hole,false);
                grid.setBlockAndUpdate(custom,Blocks.GRANITE.defaultBlockState());
                chest = (Container) grid.getBlockEntity(box);
                chest.setItem(14,new ItemStack(Items.DIAMOND,7));
                var source = (Container) grid.getBlockEntity(origin.offset(3,1,4));
                source.setItem(0,new ItemStack(Items.EMERALD,3));
                restore(legacy());
                return false;
            }
            checkInventory();
            h.assertTrue(rig.origin().equals(origin) && rig.anchor().equals(anchor) && rig.id().equals(id)
                    && rig.controlCount()==3 && rig.version()==811+t && grid.isEmptyBlock(hole)
                    && grid.getBlockState(custom).is(Blocks.GRANITE) && rig.projected().cells.current(grid,origin),
                    "Address, matter or version changed on restore "+rig.status());
            if (arm) h.assertTrue(grid.getBlockState(origin.offset(PulseCore.SOCKET)).is(Blocks.PEARLESCENT_FROGLIGHT),
                    "Old core material replaced");
            if (t==13) restore(rig.save(new CompoundTag(),world.registryAccess()));
            if (t<110) return false;
            h.assertTrue(chest.countItem(Items.EMERALD)==3 && Math.abs(rig.pose().yaw()-15)<1,
                    "Original machine or target did not resume "+rig.status());
            LogUtils.getLogger().info("MIGRATE_V1 arm={} version={} yaw={} chest=7+3 sameBlockEntity=true savedTwice=true",
                    arm,rig.version(),rig.pose().yaw());
            return true;
        }
    }
}
