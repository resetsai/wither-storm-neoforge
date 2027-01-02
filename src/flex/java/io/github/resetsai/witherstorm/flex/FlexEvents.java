package io.github.resetsai.witherstorm.flex;

import static com.mojang.brigadier.arguments.IntegerArgumentType.getInteger;
import static com.mojang.brigadier.arguments.IntegerArgumentType.integer;
import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.world.chunk.RegisterTicketControllersEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

@EventBusSubscriber(modid = "witherstorm")
public final class FlexEvents {
    @EventBusSubscriber(modid = "witherstorm")
    public static final class ModEvents {
        @SubscribeEvent
        public static void registerPayloads(RegisterPayloadHandlersEvent event) {
            BeamLink.register(event.registrar("flex10"));
            event.registrar("flow4")
                    .playToClient(FlowPacket.TYPE,FlowPacket.CODEC,
                            (packet,ctx)->FlowReplica.receive(ctx.player().level(),packet))
                    .playToServer(FlowPacket.Resync.TYPE,FlowPacket.Resync.CODEC,
                            (packet,ctx)->StormStage.requestFlowResync(
                                    (net.minecraft.server.level.ServerPlayer)ctx.player(),packet));
            event.registrar("ring_kd3").playToServer(RingKnockdownPacket.TYPE,RingKnockdownPacket.CODEC,
                    (packet,ctx)->StormStage.knockdownMelee((net.minecraft.server.level.ServerPlayer)ctx.player(),packet));
            event.registrar("jaw1").playToClient(StormPacket.TYPE,StormPacket.CODEC,
                    (packet,ctx)->StormView.receive(ctx.player().level(),packet));
            event.registrar("scar1")
                    .playToClient(StormScarPacket.TYPE,StormScarPacket.CODEC,
                            (packet,ctx)->StormView.receiveScars(ctx.player().level(),packet))
                    .playToServer(StormScarPacket.Resync.TYPE,StormScarPacket.Resync.CODEC,
                            (packet,ctx)->StormStage.requestScarResync(
                                    (net.minecraft.server.level.ServerPlayer)ctx.player(),packet));
            event.registrar("flex10")
                    .playToClient(LandingPacket.TYPE, LandingPacket.CODEC,
                            (packet, ctx) -> Replica.landing(ctx.player().level(),packet.waiting()))
                    .playToClient(FramePacket.TYPE, FramePacket.CODEC,
                            (packet, ctx) -> Replica.receive(ctx.player().level(), packet))
                    .playToServer(ActionPacket.TYPE, ActionPacket.CODEC,
                            (packet, ctx) -> Interactions.receive((net.minecraft.server.level.ServerPlayer) ctx.player(), packet));
        }

        @SubscribeEvent
        public static void register(RegisterTicketControllersEvent event) {
            event.register(GridLease.CONTROLLER);
        }
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        var world = event.getServer().overworld();
        StormStage.update(world);
        var rig = FlexRig.find(world);
        if (rig!=null) try {
            rig.tick(world,event.getServer().getLevel(Workshop.KEY));
            rig.landings.update(rig);
        } catch (RuntimeException ex) {
            rig.fail(ex);
        }
        CarryNet.publish(world,rig);
    }

    @SubscribeEvent
    public static void onExplosionDetonate(ExplosionEvent.Detonate event) {
        if (!(event.getLevel() instanceof net.minecraft.server.level.ServerLevel world)) return;
        var explosion = event.getExplosion();
        var interaction = explosion.getBlockInteraction();
        if (interaction == net.minecraft.world.level.Explosion.BlockInteraction.KEEP
                || interaction == net.minecraft.world.level.Explosion.BlockInteraction.TRIGGER_BLOCK) return;
        StormStage.knockdownExplosion(world, explosion.center(), explosion.radius() * 2.0);
    }

    @SubscribeEvent
    public static void shutdown(ServerStoppingEvent event) {
        var rig = FlexRig.find(event.getServer().overworld());
        if (rig != null) rig.release();
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var command = literal("flex").requires(s -> s.hasPermission(2));
        command.then(StormStage.command());
        for (String action : new String[]{"build","arm"})
            command.then(literal(action).then(argument("anchor", BlockPosArgument.blockPos()).executes(c ->
                    edit(c.getSource(), action, BlockPosArgument.getLoadedBlockPos(c,"anchor"), 0))));
        for (String action : new String[]{"absorb","coat"})
            command.then(literal(action).then(argument("source", BlockPosArgument.blockPos()).executes(c ->
                    material(c.getSource(),action,BlockPosArgument.getLoadedBlockPos(c,"source"),null))));
        command.then(literal("swallow").then(argument("from",BlockPosArgument.blockPos()).then(argument("to",BlockPosArgument.blockPos())
                .executes(c -> material(c.getSource(),"swallow",BlockPosArgument.getLoadedBlockPos(c,"from"),
                        BlockPosArgument.getLoadedBlockPos(c,"to"))))));
        command.then(literal("stock").executes(c -> material(c.getSource(),"stock",null,null)));
        command.then(literal("intake")
                .then(literal("stop").executes(c -> material(c.getSource(),"intake-stop",null,null)))
                .then(literal("status").executes(c -> material(c.getSource(),"intake-status",null,null)))
                .then(argument("from",BlockPosArgument.blockPos()).then(argument("to",BlockPosArgument.blockPos())
                        .executes(c -> material(c.getSource(),"intake",BlockPosArgument.getLoadedBlockPos(c,"from"),
                                BlockPosArgument.getLoadedBlockPos(c,"to"))))));
        command.then(literal("reserve").then(argument("from",BlockPosArgument.blockPos())
                .then(argument("to",BlockPosArgument.blockPos()).executes(c -> material(c.getSource(),"reserve",
                        BlockPosArgument.getBlockPos(c,"from"),BlockPosArgument.getBlockPos(c,"to"))))));
        for (String action : new String[]{"recover","refund","coat-preview","growth"})
            command.then(literal(action).executes(c -> material(c.getSource(),action,null,null)));
        command.then(literal("extend").then(argument("value",integer(0,12)).executes(c ->
                edit(c.getSource(),"extend",null,getInteger(c,"value")))));
        for (String action : new String[]{"status", "sleep", "wake", "grip", "drop", "halt"})
            command.then(literal(action).executes(c -> edit(c.getSource(), action, null, 0)));
        for (String action : new String[]{"core","follow"})
            command.then(literal(action)
                    .then(literal("on").executes(c -> edit(c.getSource(),action,null,1)))
                    .then(literal("off").executes(c -> edit(c.getSource(),action,null,0))));
        int limit = TravelPlan.RANGE;
        command.then(literal("travel").then(argument("dx",integer(-limit,limit))
                .then(argument("dy",integer(-limit,limit)).then(argument("dz",integer(-limit,limit))
                        .executes(c -> edit(c.getSource(),"travel",new BlockPos(getInteger(c,"dx"),
                                getInteger(c,"dy"),getInteger(c,"dz")),0))))));
        command.then(literal("wave").then(argument("value",integer(0,22)).executes(c ->
                edit(c.getSource(),"wave",null,getInteger(c,"value")))));
        command.then(literal("twist").then(argument("value",integer(-DriveShape.MAX_TWIST,DriveShape.MAX_TWIST))
                .executes(c -> edit(c.getSource(),"twist",null,getInteger(c,"value")))));
        command.then(literal("sway").then(argument("value",integer(0,120)).executes(c ->
                edit(c.getSource(),"sway",null,getInteger(c,"value")))));
        for (String action : new String[]{"bend", "pitch", "shift"}) {
            int cap = action.equals("bend") ? 120 : action.equals("pitch") ? 42 : 3;
            command.then(literal(action).then(argument("value", integer(-cap, cap)).executes(c ->
                    edit(c.getSource(), action, null, getInteger(c, "value")))));
        }
        command.then(literal("reach")
                .then(literal("demo").executes(c -> reach(c.getSource(),"demo",null,22,5)))
                .then(literal("item").then(argument("item",EntityArgument.entity()).executes(c ->
                        reach(c.getSource(),"item",EntityArgument.getEntity(c,"item"),0,0))))
                .then(argument("yaw",integer(-27,27)).then(argument("pitch",integer(-9,9)).executes(c ->
                        reach(c.getSource(),"point",null,getInteger(c,"yaw"),getInteger(c,"pitch"))))));
        event.getDispatcher().register(command);
    }

    private static int reach(CommandSourceStack src,String kind,Entity entity,int yaw,int pitch) throws CommandSyntaxException {
        var world=src.getLevel();
        var actor=src.getPlayerOrException();
        try {
            var rig=FlexRig.find(world);
            if (rig==null || actor.serverLevel()!=world || !actor.isCreative())
                throw new IllegalStateException("请先在主世界创建长臂，使用创造模式");
            var input=switch (kind) {
                case "item" -> {
                    if (!(entity instanceof ItemEntity item) || item.level()!=world)
                        throw new IllegalStateException("仅支持同维度的真实掉落物");
                    yield ReachAction.track(rig,item);
                }
                case "demo" -> ReachAction.demo(rig,actor);
                default -> ReachAction.point(yaw,pitch);
            };
            rig.begin(input);
            src.sendSuccess(() -> Component.literal("demo".equals(kind)
                    ? "长臂演示已启动，抵达后将生成一个绿宝石块作为自由落体样品" : "长臂已开始定位"),false);
            return 1;
        } catch (IllegalStateException ex) {
            throw new SimpleCommandExceptionType(Component.literal(ex.getMessage())).create();
        }
    }

    private static int material(CommandSourceStack src, String action, BlockPos a, BlockPos b) throws CommandSyntaxException {
        var world = src.getLevel();
        var rig = FlexRig.find(world);
        if (rig == null) throw new SimpleCommandExceptionType(Component.literal("请先在主世界创建结构")).create();
        try {
            var ctx = new VolumeAccess(rig,world,world.getServer().getLevel(Workshop.KEY),src.getPlayerOrException());
            String result = switch (action) {
                case "swallow" -> rig.intake.start(ctx,a,b,true);
                case "stock" -> rig.growth.stock().status();
                case "intake" -> rig.intake.start(ctx,a,b);
                case "intake-stop" -> rig.intake.stop();
                case "intake-status" -> rig.intake.status();
                case "absorb" -> rig.growth.absorb(ctx,a);
                case "coat" -> rig.growth.coat(ctx,a);
                case "reserve" -> rig.growth.reserve(rig,a,b);
                case "recover" -> rig.growth.recover(ctx);
                case "refund" -> rig.growth.refund(ctx);
                case "coat-preview" -> rig.growth.preview(ctx);
                default -> rig.growth.status();
            };
            src.sendSuccess(() -> Component.literal(result),false);
            return 1;
        } catch (IllegalStateException ex) {
            throw new SimpleCommandExceptionType(Component.literal(ex.getMessage())).create();
        }
    }

    private static int edit(CommandSourceStack src, String action, BlockPos anchor, int value) throws CommandSyntaxException {
        try {
            var world = src.getLevel();
            var rig = action.equals("build") || action.equals("arm")
                    ? FlexRig.build(world,anchor,action.equals("arm")) : FlexRig.find(world);
            if (rig == null) throw new IllegalStateException("请在主世界使用 /flex build 创建结构");
            switch (action) {
                case "build", "arm", "status" -> {}
                case "grip" -> rig.grip.take(rig,world);
                case "core" -> rig.setCore(value != 0);
                case "follow" -> rig.follow(value != 0);
                case "drop" -> rig.grip.release();
                case "travel" -> rig.travel(anchor);
                case "halt" -> rig.halt();
                case "sleep" -> rig.sleep();
                case "wake" -> rig.resume();
                default -> rig.setTarget(action, value);
            }
            src.sendSuccess(() -> Component.literal(rig.status()), false);
            return 1;
        } catch (IllegalStateException ex) {
            throw new SimpleCommandExceptionType(Component.literal(ex.getMessage())).create();
        }
    }
}
