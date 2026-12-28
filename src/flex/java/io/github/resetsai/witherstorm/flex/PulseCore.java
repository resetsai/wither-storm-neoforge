package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

/** Optional motor interlock. Only the requirement is persistent, power follows the live material snapshot. */
final class PulseCore {
    static final BlockPos SOCKET = new BlockPos(16, 4, 4);
    private static final String KEY = "RequirePulseCore";
    private static final String LOCATION = "动力核心（局部 " + SOCKET.toShortString() + "）";
    private boolean required;

    boolean enabled() { return required; }

    void configure(boolean arm, boolean on) {
        if (on && !arm) throw new IllegalStateException("短机房没有动力核心安装位");
        required = on;
    }

    void read(CompoundTag tag, boolean arm) {
        required = arm && tag.getBoolean(KEY);
    }

    void save(CompoundTag tag) {
        if (required) tag.putBoolean(KEY, true);
        else tag.remove(KEY);
    }

    /** Null permits the existing drive checks. Presence cannot bridge a broken structural load path. */
    String denial(CellGrid cells, Connectivity links) {
        if (!required) return null;
        var state = cells.getBlockState(SOCKET);
        if (state.isAir()) return "动力核心缺失";
        if (!state.is(ShellBlocks.NODE.get())) return "动力核心位置需要脉动晶核";
        if (!links.rooted(SOCKET)) return "动力核心与根锚断开";
        return null;
    }

    String status(ProjectedGrid projected, Connectivity links) {
        if (!required) return LOCATION + "要求已关闭";
        if (projected == null || links == null) return LOCATION + "要求已开启，等待工作区";
        var cause = denial(projected.cells, links);
        return LOCATION + (cause == null ? "已接通" : "停机，" + cause);
    }
}
