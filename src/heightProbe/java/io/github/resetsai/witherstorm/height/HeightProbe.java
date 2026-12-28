package io.github.resetsai.witherstorm.height;

import com.mojang.logging.LogUtils;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/** Explicit two-process probe in a dedicated void dimension. Never uses the production workshop. */
@EventBusSubscriber(modid = "witherstorm")
public final class HeightProbe {
    private static final Logger LOG = LogUtils.getLogger();
    private static final ResourceKey<Level> KEY = ResourceKey.create(Registries.DIMENSION,
            ResourceLocation.fromNamespaceAndPath("witherstorm","height_probe"));
    private static final int LOW = -2032, HIGH = 2031;
    private static final int[] MARKS = {LOW,-1500,-1200,-900,-600,-300,0,300,600,900,1200,1500,HIGH};
    private static final Line[] LINES = {new Line(-1504,Items.DIAMOND,3), new Line(1504,Items.EMERALD,5)};
    private static HeightProbe active;

    private final ServerLevel level;
    private final boolean reopen;
    private int age, elapsed = -1, tickets;
    private String token;

    private HeightProbe(ServerLevel level, boolean reopen) {
        this.level = level;
        this.reopen = reopen;
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        if (!Boolean.getBoolean("witherstorm.heightProbe") || !Boolean.getBoolean("witherstorm.showcase")) return;
        var root = Commands.literal("heightprobe").requires(s -> s.hasPermission(2) && s.getServer().isSingleplayer());
        for (String action : new String[]{"install","verify"})
            root.then(Commands.literal(action).executes(c -> {
                var world = c.getSource().getServer().getLevel(KEY);
                if (active != null || world == null || !world.getForcedChunks().isEmpty()) {
                    LOG.error("FLEX_HEIGHT_FAIL unavailable or occupied probe dimension");
                    return 0;
                }
                active = new HeightProbe(world,action.equals("verify"));
                return 1;
            }));
        event.getDispatcher().register(root);
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        var test = active;
        if (test == null || event.getServer() != test.level.getServer()) return;
        try {
            if (!test.step()) return;
            test.close();
            LOG.info("FLEX_HEIGHT_OK mode={} token={} tickets=0 ticks={}",
                    test.reopen ? "verify" : "install",test.token,test.age);
        } catch (RuntimeException failure) {
            LOG.error("FLEX_HEIGHT_FAIL mode={} ticks={}",test.reopen ? "verify" : "install",test.age,failure);
            if (active != null) test.close();
        }
    }

    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        if (active != null && event.getServer() == active.level.getServer()) {
            LOG.error("FLEX_HEIGHT_FAIL stopped before completion");
            active.close();
        }
    }

    private static void require(boolean valid, String reason) {
        if (!valid) throw new IllegalStateException(reason);
    }

    private void close() {
        active = null;
        while (tickets > 0) level.setChunkForced(--tickets,0,false);
        require(level.getForcedChunks().isEmpty(),"probe ticket leak");
    }

    private boolean step() {
        require(++age < 300,"timeout");
        if (age == 1) {
            require(level.getMinBuildHeight() == LOW && level.getMaxBuildHeight() == HIGH+1
                    && level.getSectionsCount() == 254 && level.dimensionType().logicalHeight() == 4064,
                    "unexpected build range");
            for (int x = 0; x < 2; x++) {
                require(level.setChunkForced(x,0,true),"chunk already forced");
                tickets++;
            }
        }
        for (var line : LINES)
            if (!level.isPositionEntityTicking(line.in()) || !level.isPositionEntityTicking(line.out())) return false;
        if (elapsed < 0) {
            if (reopen) {
                var name = chest(LINES[0].out()).getItem(0).get(DataComponents.CUSTOM_NAME);
                require(name != null && name.getString().matches("height-[0-9a-f]{16}"),"missing persisted marker");
                token = name.getString();
                checkComplete();
                // Recycle exactly one previously stored item on each line. Never create items on reopen.
                for (var line : LINES) {
                    var output = chest(line.out());
                    var one = output.removeItem(0,1);
                    require(one.getCount() == 1,"could not withdraw one saved item");
                    output.setChanged();
                    var input = chest(line.in());
                    input.setItem(0,one);
                    input.setChanged();
                    require(input.countItem(line.item()) == 1 && output.countItem(line.item()) == line.count()-1,
                            "could not reinsert saved item");
                    checkItems(line);
                }
                LOG.info("FLEX_HEIGHT_REOPEN token={} restored=25 diamonds=3 emeralds=5 lamps=on/on recycled=1/1",token);
            } else {
                install();
            }
            bounds();
            for (var line : LINES) {
                checkLine(line,true);
                require(level.removeBlock(line.power(),false),"failed to cut power");
            }
            elapsed = 0;
            return false;
        }
        elapsed++;
        for (var line : LINES) checkItems(line);
        if (elapsed == 10) {
            for (var line : LINES) {
                checkLine(line,false);
                put(line.power(),Blocks.REDSTONE_BLOCK.defaultBlockState());
                checkLine(line,true);
            }
        }
        if (elapsed < 10) return false;
        for (var line : LINES)
            if (chest(line.out()).countItem(line.item()) != line.count()) return false;
        checkComplete();
        LOG.info("FLEX_HEIGHT_LINES token={} seams=-1504/1504 lamps=on/off/on lowerDiamonds=3 upperEmeralds=5 "
                + "x=15/16 inputs=0 hoppers=0 transferTicks={}",token,elapsed);
        return true;
    }

    private void bounds() {
        for (int y = LOW; y <= HIGH; y++) {
            var p = marker(y);
            require(level.isInWorldBounds(p) && BlockPos.of(p.asLong()).equals(p)
                    && level.getSectionYFromSectionIndex(level.getSectionIndex(y)) == y >> 4,"invalid Y or address");
        }
        for (int y : new int[]{LOW-1,HIGH+1}) {
            var p = marker(y);
            require(!level.isInWorldBounds(p) && !level.setBlockAndUpdate(p,Blocks.OBSIDIAN.defaultBlockState())
                    && level.getBlockState(p).isAir(),"out-of-range write accepted");
        }
        LOG.info("FLEX_HEIGHT_BOUNDS min={} max={} height={} sections={} packed=4064 rejected=-2033/2032",
                LOW,HIGH,level.getHeight(),level.getSectionsCount());
    }

    private void install() {
        require(countBlocks() == 0,"refusing to rebuild a nonempty probe");
        token = "height-" + String.format(java.util.Locale.ROOT,"%016x",level.random.nextLong());
        for (int y : MARKS) put(marker(y),material(y));
        for (var line : LINES) {
            put(line.out(),Blocks.CHEST.defaultBlockState());
            put(line.east(),Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING,Direction.EAST));
            put(line.down(),Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING,Direction.DOWN));
            put(line.in(),Blocks.CHEST.defaultBlockState());
            put(line.lamp(),Blocks.REDSTONE_LAMP.defaultBlockState());
            checkLine(line,false);
            put(line.power(),Blocks.REDSTONE_BLOCK.defaultBlockState());
            var stack = new ItemStack(line.item(),line.count());
            stack.set(DataComponents.CUSTOM_NAME,Component.literal(token));
            var input = chest(line.in());
            input.setItem(0,stack);
            input.setChanged();
            checkItems(line);
        }
    }

    private void put(BlockPos p, BlockState state) {
        require(level.isEmptyBlock(p) && level.setBlockAndUpdate(p,state),"failed to place at " + p);
    }

    private void checkComplete() {
        for (int y : MARKS) require(level.getBlockState(marker(y)) == material(y),"lost marker at " + y);
        for (var line : LINES) {
            checkLine(line,true);
            checkItems(line);
            require(chest(line.out()).countItem(line.item()) == line.count(),"incomplete delivery");
        }
        require(countBlocks() == 25,"unexpected occupancy");
        require(level.getForcedChunks().size() == 2,"incorrect probe ticket count");
        LOG.info("FLEX_HEIGHT_BLOCKS markers=13 span=-1500..1500 delta=3000 extremes=-2032/2031 blocks=25 "
                + "forced=2 totalSections=508");
    }

    private int countBlocks() {
        int count = 0;
        for (int x = 0; x < 2; x++) {
            var chunk = level.getChunkSource().getChunkNow(x,0);
            require(chunk != null && chunk.getSections().length == 254,"missing tall chunk");
            for (var section : chunk.getSections()) if (!section.hasOnlyAir())
                for (int i = 0; i < 4096; i++)
                    if (!section.getBlockState(i & 15,i >> 8,(i >> 4) & 15).isAir()) count++;
        }
        return count;
    }

    private void checkLine(Line line, boolean powered) {
        var lamp = level.getBlockState(line.lamp());
        require(lamp.is(Blocks.REDSTONE_LAMP) && lamp.getValue(RedstoneLampBlock.LIT) == powered
                && level.getBlockState(line.power()).is(powered ? Blocks.REDSTONE_BLOCK : Blocks.AIR),
                "bad power across seam " + line.seam());
        require(level.getBlockState(line.down()).is(Blocks.HOPPER) && level.getBlockState(line.east()).is(Blocks.HOPPER)
                && level.getBlockState(line.down()).getValue(HopperBlock.FACING) == Direction.DOWN
                && level.getBlockState(line.east()).getValue(HopperBlock.FACING) == Direction.EAST,"bad hopper direction");
    }

    private ChestBlockEntity chest(BlockPos p) {
        require(level.getBlockEntity(p) instanceof ChestBlockEntity,"missing chest " + p);
        return (ChestBlockEntity)level.getBlockEntity(p);
    }

    private void checkItems(Line line) {
        require(level.getBlockEntity(line.down()) instanceof HopperBlockEntity
                && level.getBlockEntity(line.east()) instanceof HopperBlockEntity,"missing hopper");
        int total = 0;
        for (var p : new BlockPos[]{line.in(),line.down(),line.east(),line.out()}) {
            require(level.getBlockEntity(p) instanceof Container,"missing inventory " + p);
            var inventory = (Container)level.getBlockEntity(p);
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                var stack = inventory.getItem(i);
                if (stack.isEmpty()) continue;
                require(stack.is(line.item()) && Component.literal(token).equals(stack.get(DataComponents.CUSTOM_NAME)),
                        "foreign or unmarked item");
                total += stack.getCount();
            }
        }
        require(total == line.count(),"changed inventory total");
    }

    private static BlockPos marker(int y) { return new BlockPos(8,y,8); }

    private static BlockState material(int y) {
        if (y == LOW) return Blocks.OBSIDIAN.defaultBlockState();
        if (y == HIGH) return Blocks.AMETHYST_BLOCK.defaultBlockState();
        if (y == -1500) return Blocks.LAPIS_BLOCK.defaultBlockState();
        if (y == 1500) return Blocks.GOLD_BLOCK.defaultBlockState();
        return Blocks.STONE.defaultBlockState();
    }

    private record Line(int seam, Item item, int count) {
        BlockPos lamp() { return new BlockPos(4,seam < 0 ? seam : seam-1,4); }
        BlockPos power() { return new BlockPos(4,seam < 0 ? seam-1 : seam,4); }
        BlockPos in() { return new BlockPos(15,seam+1,8); }
        BlockPos down() { return new BlockPos(15,seam,8); }
        BlockPos east() { return new BlockPos(15,seam-1,8); }
        BlockPos out() { return new BlockPos(16,seam-1,8); }
    }
}
