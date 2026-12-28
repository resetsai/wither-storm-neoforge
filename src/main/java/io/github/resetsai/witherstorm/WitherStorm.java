package io.github.resetsai.witherstorm;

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
import net.minecraft.server.level.ServerLevel;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/** The rig owns no entities. Sable stores real blocks, the save owns only the two IDs and motor targets. */
@Mod("witherstorm")
public final class WitherStorm {
    public WitherStorm(net.neoforged.bus.api.IEventBus modBus) {
        modBus.addListener(RigView::register);
        NeoForge.EVENT_BUS.addListener(WitherStorm::register);
        NeoForge.EVENT_BUS.addListener(WitherStorm::tick);
    }

    private static void tick(LevelTickEvent.Pre e) {
        if (e.getLevel() instanceof ServerLevel level) {
            BlockRig rig = BlockRig.get(level, false);
            if (rig != null) rig.step(level);
        }
    }

    private static void register(RegisterCommandsEvent event) {
        var cmd = literal("blockrig").requires(s -> s.hasPermission(2));
        cmd.then(literal("build").then(argument("root", BlockPosArgument.blockPos()).executes(c ->
            edit(c.getSource(), "build", 0, BlockPosArgument.getLoadedBlockPos(c, "root")))));
        for (String action : new String[]{"bend", "pitch", "shift"}) {
            int cap = action.equals("shift") ? 4 : action.equals("pitch") ? 12 : 18;
            cmd.then(literal(action).then(argument("n", integer(action.equals("shift") ? 0 : -cap, cap))
                .executes(c -> edit(c.getSource(), action, getInteger(c, "n"), null))));
        }
        for (String action : new String[]{"status", "feed"})
            cmd.then(literal(action).executes(c -> edit(c.getSource(), action, 0, null)));
        event.getDispatcher().register(cmd);
    }

    private static int edit(CommandSourceStack src, String action, int n, BlockPos pos) throws CommandSyntaxException {
        var level = src.getLevel();
        var rig = BlockRig.get(level, action.equals("build"));
        try {
            if (rig == null) throw new IllegalStateException("请先在空中创建测试台");
            String result = switch (action) {
                case "build" -> {
                    rig.build(level, pos);
                    yield "已装配真实方块测试台，向东为活动臂，西侧是梯子";
                }
                case "status" -> rig.status(level);
                case "feed" -> "已从箱中消耗一块圆石，附着到平台底面 " + rig.feed(level).toShortString();
                default -> {
                    rig.target(action, n);
                    yield action + " → " + n;
                }
            };
            src.sendSuccess(() -> Component.literal(result), false);
            return 1;
        } catch (IllegalStateException ex) {
            throw new SimpleCommandExceptionType(Component.literal(ex.getMessage())).create();
        }
    }
}
