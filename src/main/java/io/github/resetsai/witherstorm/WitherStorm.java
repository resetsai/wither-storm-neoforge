package io.github.resetsai.witherstorm;

import com.mojang.logging.LogUtils;
import net.neoforged.fml.common.Mod;

@Mod(WitherStorm.MOD_ID)
public final class WitherStorm {
    public static final String MOD_ID = "witherstorm";

    public WitherStorm() {
        LogUtils.getLogger().info("Wither Storm initialized");
    }
}
