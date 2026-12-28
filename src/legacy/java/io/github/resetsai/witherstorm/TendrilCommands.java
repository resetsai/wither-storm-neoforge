package io.github.resetsai.witherstorm;

import static com.mojang.brigadier.arguments.IntegerArgumentType.getInteger;
import static com.mojang.brigadier.arguments.IntegerArgumentType.integer;
import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

final class TendrilCommands {
    static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(literal("tendril").requires(s -> s.hasPermission(2))
            .then(literal("spawn").executes(c -> spawn(c.getSource(), c.getSource().getPosition()))
                .then(argument("pos", Vec3Argument.vec3()).executes(c -> spawn(c.getSource(), Vec3Argument.getVec3(c, "pos")))))
            .then(literal("grow").executes(c -> edit(c.getSource(), "grow", 1))
                .then(argument("amount", integer(1, TendrilEntity.MAX_LENGTH)).executes(c ->
                    edit(c.getSource(), "grow", getInteger(c, "amount")))))
            .then(literal("cut").executes(c -> edit(c.getSource(), "cut", -1))
                .then(argument("cell", integer(0, TendrilMesh.MAX_CELLS - 1)).executes(c ->
                    edit(c.getSource(), "cut", getInteger(c, "cell")))))
            .then(literal("bend").then(argument("degrees", integer(0, 150)).executes(c ->
                edit(c.getSource(), "bend", getInteger(c, "degrees")))))
            .then(literal("stretch").then(argument("percent", integer(80, 140)).executes(c ->
                edit(c.getSource(), "stretch", getInteger(c, "percent")))))
            .then(literal("heal").executes(c -> edit(c.getSource(), "heal", 0)))
            .then(literal("remove").executes(c -> edit(c.getSource(), "remove", 0))));
    }

    private static CommandSyntaxException failure(String message) {
        return new SimpleCommandExceptionType(Component.literal(message)).create();
    }

    private static int spawn(CommandSourceStack source, Vec3 pos) throws CommandSyntaxException {
        var level = source.getLevel();
        var block = BlockPos.containing(pos);
        if (!level.isInWorldBounds(block) || !level.isLoaded(block) || !level.getWorldBorder().isWithinBounds(block)) {
            throw failure("请在已加载的世界范围内生成触手");
        }
        var entity = new TendrilEntity(WitherStorm.TENDRIL.get(), level);
        entity.setPos(pos);
        if (!level.addFreshEntity(entity)) throw failure("生成触手失败");
        source.sendSuccess(() -> Component.literal("已生成触手 #" + entity.getId() + "，共 " + entity.length() + " 节"), true);
        return 1;
    }

    private static TendrilEntity nearest(CommandSourceStack source) throws CommandSyntaxException {
        TendrilEntity nearest = null;
        double distance = Double.POSITIVE_INFINITY;
        for (var entity : source.getLevel().getAllEntities()) {
            if (entity instanceof TendrilEntity tendril && tendril.isAlive()) {
                double d = tendril.position().distanceToSqr(source.getPosition());
                if (d < distance) {
                    nearest = tendril;
                    distance = d;
                }
            }
        }
        if (nearest == null) throw failure("当前维度没有已加载的触手");
        return nearest;
    }

    private static int edit(CommandSourceStack source, String action, int value) throws CommandSyntaxException {
        var target = nearest(source);
        String result = switch (action) {
            case "grow" -> {
                if (target.targetLength() == TendrilEntity.MAX_LENGTH) throw failure("触手长度已达上限");
                target.grow(value);
                yield "将长至 " + target.targetLength() + " 节";
            }
            case "cut" -> {
                int cell = value;
                if (cell < 0) {
                    var player = source.getPlayerOrException();
                    var hit = WitherStorm.visibleHit(player, target, player.getEyePosition().add(player.getLookAngle().scale(128)));
                    if (hit == null) throw failure("没有瞄准最近触手上的方块");
                    cell = hit.cell();
                }
                if (!target.cut(cell)) throw failure("该位置没有可破坏的方块");
                yield "已破坏第 " + cell + " 号方块";
            }
            case "bend" -> {
                target.bend(value);
                yield "最大弯曲角度为 " + value + "°";
            }
            case "stretch" -> {
                target.stretch(value);
                yield "伸展比例为 " + value + "%";
            }
            case "heal" -> {
                target.heal();
                yield "已修复全部方块";
            }
            case "remove" -> {
                target.discard();
                yield "已移除";
            }
            default -> throw new IllegalArgumentException(action);
        };
        source.sendSuccess(() -> Component.literal("触手 #" + target.getId() + " " + result), true);
        return 1;
    }
}
