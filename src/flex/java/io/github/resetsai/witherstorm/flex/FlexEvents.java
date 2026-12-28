package io.github.resetsai.witherstorm.flex;

import static com.mojang.brigadier.arguments.IntegerArgumentType.getInteger;
import static com.mojang.brigadier.arguments.IntegerArgumentType.integer;
import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.world.chunk.RegisterTicketControllersEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

@EventBusSubscriber(modid = "witherstorm")
public final class FlexEvents {
    @EventBusSubscriber(modid = "witherstorm")
    public static final class ModEvents {
        @SubscribeEvent
        public static void registerPayloads(RegisterPayloadHandlersEvent event) {
            event.registrar("flex3")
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
        var rig = FlexRig.find(world);
        if (rig == null) return;
        try {
            rig.tick(world, event.getServer().getLevel(Workshop.KEY));
            rig.landings.update(rig);
        } catch (RuntimeException ex) {
            rig.fail(ex);
        }
    }

    @SubscribeEvent
    public static void shutdown(ServerStoppingEvent event) {
        var rig = FlexRig.find(event.getServer().overworld());
        if (rig != null) rig.release();
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var command = literal("flex").requires(s -> s.hasPermission(2));
        command.then(literal("build").then(argument("anchor", BlockPosArgument.blockPos()).executes(c ->
                edit(c.getSource(), "build", BlockPosArgument.getLoadedBlockPos(c, "anchor"), 0))));
        for (String action : new String[]{"status", "sleep", "wake"})
            command.then(literal(action).executes(c -> edit(c.getSource(), action, null, 0)));
        command.then(literal("sway").then(argument("value",integer(0,32)).executes(c ->
                edit(c.getSource(),"sway",null,getInteger(c,"value")))));
        for (String action : new String[]{"bend", "pitch", "shift"}) {
            int cap = action.equals("bend") ? 32 : action.equals("pitch") ? 14 : 3;
            command.then(literal(action).then(argument("value", integer(-cap, cap)).executes(c ->
                    edit(c.getSource(), action, null, getInteger(c, "value")))));
        }
        event.getDispatcher().register(command);
    }

    private static int edit(CommandSourceStack src, String action, BlockPos anchor, int value) throws CommandSyntaxException {
        try {
            var world = src.getLevel();
            var rig = anchor == null ? FlexRig.find(world) : FlexRig.build(world, anchor);
            if (rig == null) throw new IllegalStateException("请在主世界使用 /flex build 创建结构");
            switch (action) {
                case "build", "status" -> {}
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
