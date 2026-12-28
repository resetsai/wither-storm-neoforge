package io.github.resetsai.witherstorm.flex;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Extra entry point present only in the flexible build. */
@Mod("witherstorm")
public final class FlexModule {
    public FlexModule(IEventBus modBus) {
        ShellBlocks.register(modBus);
        StormGenerator.register(modBus);
        modBus.addListener(FlexModule::mining);
    }

    private static void mining(RegisterPayloadHandlersEvent event) {
        event.registrar("flex_mining1").playToClient(MiningPacket.TYPE, MiningPacket.CODEC,
                (packet, ctx) -> MiningPacket.receive(ctx.player().level(), packet));
    }
}
