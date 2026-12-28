package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.logistics.vault.ItemVaultBlockEntity;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/** Isolated integrated-server fixture. All lever clicks must travel through normal player input. */
@EventBusSubscriber(modid="witherstorm")
public final class CreateDemo {
    private static final Logger LOG = LogUtils.getLogger();
    private static final BlockPos SWITCH = new BlockPos(20,2,2);
    private static final BlockPos SUPPORT = SWITCH.west();
    private static final int FIRST = 2, LAST = 40, GEAR = 19;
    private static final AtomicReferenceArray<Sample> HISTORY = new AtomicReferenceArray<>(16);
    private static CreateDemo active;

    /** Immutable server observation for the matching client frame, never a world or block entity. */
    static final class Sample {
        private final UUID id;
        private final long version, revision;
        private final float[] rpm = new float[LAST+1];
        private final double[] angle = new double[LAST+1];

        private Sample(CreateDemo test) {
            var rig = test.rig;
            id = rig.id();
            version = rig.version();
            revision = rig.revision();
            var before = HISTORY.get((int)(version-1) & 15);
            for (int x = FIRST; x <= LAST; x++) {
                if (test.grid.getBlockEntity(test.shaft(x)) instanceof KineticBlockEntity be)
                    rpm[x] = be.getSpeed();
                if (before != null && id.equals(before.id) && before.version == version-1)
                    angle[x] = Math.IEEEremainder(before.angle[x] + before.rpm[x]*Math.PI/600,2*Math.PI);
            }
        }

        float rpm(int x) { return x < FIRST || x > LAST ? 0 : rpm[x]; }
        float phase(int x, float partial) {
            return x < FIRST || x > LAST ? 0 : (float)(angle[x]+rpm[x]*Math.PI/600*partial);
        }
    }

    static Sample sample(Replica view) {
        if (view == null) return null;
        var frame = HISTORY.get((int)view.version & 15);
        return frame != null && frame.id.equals(view.id) && frame.version == view.version
                && frame.revision == view.revision ? frame : null;
    }

    private final ServerLevel grid;
    private final FlexRig rig;
    private final UUID playerId;
    private int uses, audits;
    private boolean stocked;

    private CreateDemo(ServerLevel grid, FlexRig rig, ServerPlayer player) {
        this.grid = grid;
        this.rig = rig;
        playerId = player.getUUID();
    }

    private static boolean isolated(MinecraftServer server) {
        if (!server.isSingleplayer() || server.isPublished()) return false;
        String name = server.getWorldData().getLevelName();
        Path run = Path.of("").toAbsolutePath().normalize();
        return run.endsWith("flex-create") && name.matches("Showcase-[0-9a-f-]{36}")
                && server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()
                        .equals(run.resolve("saves").resolve(name));
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        if (!Boolean.getBoolean("witherstorm.createDemo") || !Boolean.getBoolean("witherstorm.showcase")) return;
        var root = Commands.literal("createdemo").requires(s -> s.hasPermission(2) && isolated(s.getServer()));
        for (String action : new String[]{"install","stock","audit","verify"})
            root.then(Commands.literal(action).executes(c -> run(c.getSource().getPlayerOrException(),action)));
        event.getDispatcher().register(root);
    }

    private static int run(ServerPlayer player, String action) {
        var world = player.serverLevel();
        var server = world.getServer();
        var rig = FlexRig.find(world);
        var grid = server.getLevel(Workshop.KEY);
        try {
            require(isolated(server) && world == server.overworld() && grid != null && rig != null
                    && rig.active() && rig.arm() && (rig.origin().getX() & 15) == 12, "expect a loaded demo arm");
            if ("install".equals(action)) {
                require(active == null && player.isCreative() && System.getProperty("witherstorm.reopen") == null,
                        "install once in a fresh creative world");
                var demo = new CreateDemo(grid,rig,player);
                demo.install();
                active = demo;
            } else if ("verify".equals(action)) {
                require(active == null && System.getProperty("witherstorm.reopen") != null,"verify a reopened world only");
                var demo = new CreateDemo(grid,rig,player);
                demo.checkVault(17);
                var frame = new Sample(demo);
                demo.checkLine(frame,false);
                require(rig.pose().yaw() > 35 && rig.controlCount() >= 5
                        && !grid.getBlockState(rig.origin().offset(SWITCH)).getValue(LeverBlock.POWERED)
                        && !grid.getBlockState(demo.shaft(GEAR)).getValue(BlockStateProperties.POWERED), "bad saved lever or bend");
                active = demo;
                LOG.info("FLEX_CREATE_DEMO_REOPEN id={} v={} yaw={} controls={} shaft=39 output={} vault=3 slots=60 diamonds=17",
                        rig.id(),rig.version(),rig.pose().yaw(),rig.controlCount(),frame.rpm(LAST));
            } else {
                require(active != null && active.rig == rig && active.playerId.equals(player.getUUID()),"wrong session");
                if ("stock".equals(action)) active.stock(player);
                else active.audit(player);
            }
            return 1;
        } catch (RuntimeException error) {
            LOG.error("FLEX_CREATE_DEMO_FAIL action={} reason={}",action,error.getMessage(),error);
            return 0;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void observe(VolumeActionEvent event) {
        var demo = active;
        if (demo != null && event.operation == VolumeActionEvent.Operation.USE
                && event.storage == demo.grid && event.address.equals(demo.rig.origin().offset(SWITCH))
                && event.structure.equals(demo.rig.id()) && event.player.getUUID().equals(demo.playerId)) demo.uses++;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void tick(ServerTickEvent.Post event) {
        var demo = active;
        if (demo == null || demo.grid.getServer() != event.getServer()) return;
        if (event.getServer().isPublished() || !demo.rig.active()) {
            clear();
            return;
        }
        var snapshot = new Sample(demo);
        HISTORY.set((int)snapshot.version & 15,snapshot);
    }

    @SubscribeEvent
    public static void stop(ServerStoppingEvent event) {
        if (active != null && active.grid.getServer() == event.getServer()) clear();
    }

    private static void clear() {
        active = null;
        for (int i = 0; i < HISTORY.length(); i++) HISTORY.set(i,null);
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }

    private BlockPos shaft(int x) { return rig.origin().offset(x,1,2); }
    private BlockPos vault(int x) { return rig.origin().offset(x,1,3); }

    private static BlockState create(String name) {
        var block = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("create",name));
        require(block != Blocks.AIR,"missing " + name);
        return block.defaultBlockState();
    }

    private void install() {
        var plan = new LinkedHashMap<BlockPos,BlockState>();
        for (int x = FIRST+1; x <= LAST; x++)
            plan.put(shaft(x),create(x == GEAR ? "gearshift" : "shaft").setValue(BlockStateProperties.AXIS,Direction.Axis.X));
        plan.put(shaft(FIRST),create("creative_motor").setValue(BlockStateProperties.FACING,Direction.EAST));
        for (int x = 35; x <= 37; x++)
            plan.put(vault(x),create("item_vault").setValue(BlockStateProperties.HORIZONTAL_AXIS,Direction.Axis.X));
        plan.put(rig.origin().offset(SUPPORT),Blocks.IRON_BLOCK.defaultBlockState());
        plan.put(rig.origin().offset(SWITCH),Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE,AttachFace.WALL)
                .setValue(LeverBlock.FACING,Direction.EAST));
        for (var p : plan.keySet()) require(grid.isPositionEntityTicking(p) && grid.isEmptyBlock(p)
                && grid.getBlockEntity(p) == null, "occupied or unloaded " + p);
        plan.forEach((p,state) -> require(grid.isEmptyBlock(p) && grid.setBlockAndUpdate(p,state),"cannot place " + p));
        LOG.info("FLEX_CREATE_DEMO_INSTALL id={} dim={} gear={} lever={} units=39 vault=35..37",
                rig.id(),grid.dimension().location(),shaft(GEAR).toShortString(),rig.origin().offset(SWITCH).toShortString());
    }

    private void stock(ServerPlayer player) {
        require(player.isCreative() && !stocked, "stock once in creative");
        checkVault(0);
        var handler = grid.getCapability(Capabilities.ItemHandler.BLOCK,vault(35),Direction.UP);
        var stack = new ItemStack(Items.DIAMOND,17);
        stack.set(DataComponents.CUSTOM_NAME,Component.literal("demo-"+rig.id()));
        require(handler != null && handler.insertItem(59,stack,false).isEmpty(),"insertion failed");
        stocked = true;
        checkVault(17);
        LOG.info("FLEX_CREATE_DEMO_STOCK id={} slots=60 diamonds=17",rig.id());
    }

    private void checkVault(int expected) {
        int count = 0;
        var controller = ((ItemVaultBlockEntity)grid.getBlockEntity(vault(35))).getControllerBE();
        require(controller != null && controller.getHeight() == 3 && controller.getWidth() == 1,"no vault controller");
        for (int x = 35; x <= 37; x++) {
            var be = (ItemVaultBlockEntity)grid.getBlockEntity(vault(x));
            require(be.getControllerBE() == controller,"vault disconnected");
            var inventory = be.getInventoryOfBlock();
            for (int i = 0; i < inventory.getSlots(); i++) {
                var stack = inventory.getStackInSlot(i);
                if (stack.isEmpty()) continue;
                require(stack.is(Items.DIAMOND) && Component.literal("demo-"+rig.id()).equals(
                        stack.get(DataComponents.CUSTOM_NAME)),"unexpected item");
                count += stack.getCount();
            }
            var shared = grid.getCapability(Capabilities.ItemHandler.BLOCK,vault(x),Direction.UP);
            require(shared != null && shared.getSlots() == 60 && shared.getStackInSlot(59).getCount() == expected,
                    "inconsistent vault capability");
        }
        require(count == expected,"vault total " + count);
    }

    private void checkLine(Sample frame, boolean gear) {
        require((shaft(GEAR).getX() >> 4) + 1 == (rig.origin().offset(SWITCH).getX() >> 4),"same chunk");
        require(rig.projected().cells.current(grid,rig.origin()),"stale projection");
        var motor = (KineticBlockEntity)grid.getBlockEntity(shaft(FIRST));
        for (int x = FIRST; x <= LAST; x++) {
            var be = (KineticBlockEntity)grid.getBlockEntity(shaft(x));
            float expected = gear && x > GEAR ? -16 : 16;
            require(motor.network != null && motor.network.equals(be.network)
                    && be.getSpeed() == expected && frame.rpm(x) == expected, "shaft mismatch at " + x);
        }
    }

    private void audit(ServerPlayer player) {
        require(stocked && audits < 3 && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL,"expected survival");
        var aim = Aim.pick(player,rig.projected());
        boolean lever = grid.getBlockState(rig.origin().offset(SWITCH)).getValue(LeverBlock.POWERED);
        boolean gear = grid.getBlockState(shaft(GEAR)).getValue(BlockStateProperties.POWERED);
        var frame = HISTORY.get((int)rig.version() & 15);
        require(frame != null && frame.version == rig.version(), "no current sample");
        LOG.info("FLEX_CREATE_DEMO_AUDIT id={} step={} v={} yaw={} controls={} aim={} uses={} lever={} gear={} in={} out={}",
                rig.id(),audits+1,rig.version(),rig.pose().yaw(),rig.controlCount(),aim == null ? "miss" : aim.pos().toShortString(),
                uses,lever,gear,frame.rpm(FIRST),frame.rpm(LAST));
        require(aim != null && SWITCH.equals(aim.pos()) && uses == audits && lever == (audits == 1) && gear == lever,
                "unexpected aim, input or power");
        checkLine(frame,gear);
        checkVault(17);
        LOG.info("FLEX_CREATE_DEMO_CHECK id={} step={} shaft=39 vault=3 slots=60 diamonds=17",rig.id(),audits+1);
        if (++audits == 3) {
            require(rig.pose().yaw() > 35 && rig.controlCount() >= 5,"insufficient bend");
            LOG.info("FLEX_CREATE_DEMO_OK id={} switches={} output=16/-16/16 slots=60 diamonds=17",rig.id(),uses);
        }
    }
}
