package io.github.resetsai.witherstorm.flex;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;

/** Extra entry point present only in the flexible build. */
@Mod("witherstorm")
public final class FlexModule {
    public FlexModule(IEventBus modBus) {
        ShellBlocks.register(modBus);
    }
}
