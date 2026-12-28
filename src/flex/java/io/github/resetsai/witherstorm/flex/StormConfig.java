package io.github.resetsai.witherstorm.flex;

import static com.mojang.brigadier.arguments.IntegerArgumentType.getInteger;
import static com.mojang.brigadier.arguments.IntegerArgumentType.integer;
import static com.mojang.brigadier.arguments.StringArgumentType.getString;
import static com.mojang.brigadier.arguments.StringArgumentType.word;
import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** Separate command tree: a delegation never grants permission to use /flex. */
@EventBusSubscriber(modid="witherstorm")
public final class StormConfig {
    private StormConfig() {}

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(commands());
    }

    static boolean admin(CommandSourceStack src) {
        return src.hasPermission(2) && (src.getPlayer()==null || src.getPlayer().hasPermissions(2));
    }

    private static int apply(CommandContext<CommandSourceStack> c,boolean adminOnly,Consumer<StormPolicy> edit) {
        var src=c.getSource();
        try {
            var status=StormStage.configure(src,adminOnly,edit);
            src.sendSuccess(()->Component.literal(status),false);
            return 1;
        } catch (IllegalStateException|IllegalArgumentException ex) {
            src.sendFailure(Component.literal(ex.getMessage()==null?"当前配置不可用":ex.getMessage()));
            return 0;
        }
    }

    private static UUID player(CommandContext<CommandSourceStack> c) {
        String input=getString(c,"player");
        var p=c.getSource().getServer().getPlayerList().getPlayerByName(input);
        if (p!=null) return p.getUUID();
        try { return StormPolicy.uuid(input); }
        catch (IllegalArgumentException ex) { throw new IllegalArgumentException("请输入在线玩家名或完整 UUID"); }
    }

    private static LiteralArgumentBuilder<CommandSourceStack> commands() {
        var root=literal("stormconfig");
        root.then(literal("status").executes(c->apply(c,false,null)));
        root.then(literal("reset").executes(c->apply(c,false,StormPolicy::reset)));
        root.then(literal("revoke").requires(StormConfig::admin).executes(c->apply(c,true,p->p.transfer(null))));
        root.then(literal("manager").requires(StormConfig::admin).then(argument("player",word())
                .suggests((c,b)->SharedSuggestionProvider.suggest(c.getSource().getOnlinePlayerNames(),b))
                .executes(c->apply(c,true,p->p.transfer(player(c))))));
        root.then(literal("range").then(argument("radius",integer(StormPolicy.LOW,StormPolicy.HIGH))
                .executes(c->apply(c,false,p->p.range(getInteger(c,"radius"))))));
        var mode=literal("mode");
        for (var base:StormPolicy.Mode.values()) {
            mode.then(literal(base.name().toLowerCase(Locale.ROOT)).executes(c->apply(c,false,p->p.mode(base))));
        }
        root.then(mode);
        var types=literal("type");
        var players=literal("player");
        for (String op:new String[]{"allow","deny","remove"}) {
            Boolean allow=op.equals("remove")?null:Boolean.valueOf(op.equals("allow"));
            types.then(literal(op).then(argument("type",ResourceLocationArgument.id())
                    .suggests((c,b)->SharedSuggestionProvider.suggestResource(BuiltInRegistries.ENTITY_TYPE.keySet(),b))
                    .executes(c->apply(c,false,p->p.type(ResourceLocationArgument.getId(c,"type"),allow)))));
            players.then(literal(op).then(argument("player",word())
                    .suggests((c,b)->SharedSuggestionProvider.suggest(c.getSource().getOnlinePlayerNames(),b))
                    .executes(c->apply(c,false,p->p.player(player(c),allow)))));
        }
        return root.then(types).then(players);
    }
}
