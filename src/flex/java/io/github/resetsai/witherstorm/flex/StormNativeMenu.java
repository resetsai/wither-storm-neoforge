package io.github.resetsai.witherstorm.flex;

import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;

/** Scoped, respawn-safe session proxy for cross-dimension vanilla and mod menus.
 * Never relaxes global reach checks; every check re-runs the caller's full visible() predicate. */
public final class StormNativeMenu {
    private record Session(int containerId,ServerLevel body,BlockPos at,BlockEntity entity,Predicate<Player> valid) {}
    private static final Map<ServerPlayer,Session> sessions=StormSupport.actorMap();

    private StormNativeMenu() {}

    static void bind(ServerPlayer player,int containerId,ServerLevel body,BlockPos at,
                     BlockEntity entity,Predicate<Player> valid) {
        sessions.put(player,new Session(containerId,body,at.immutable(),entity,valid));
    }

    static void clear(ServerPlayer player) {
        sessions.remove(player);
    }

    private static Session activeSession(ServerPlayer sp) {
        var s=sessions.get(sp);
        if (s==null) return null;
        if (sp.containerMenu==sp.inventoryMenu || sp.containerMenu.containerId!=s.containerId) {
            sessions.remove(sp);
            return null;
        }
        return s;
    }

    public static Boolean checkBlock(Player player,Level level,BlockPos pos,Block targetBlock) {
        if (!(player instanceof ServerPlayer sp)) return null;
        var s=activeSession(sp);
        if (s==null || level!=s.body || !pos.equals(s.at)) return null;
        var chunk=s.body.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        boolean ok=chunk!=null && chunk.getBlockState(pos).is(targetBlock) && s.valid.test(sp);
        if (!ok) sessions.remove(sp);
        return ok;
    }

    public static Boolean checkBlockPos(Player player,BlockPos pos) {
        if (!(player instanceof ServerPlayer sp)) return null;
        var s=activeSession(sp);
        if (s==null || !pos.equals(s.at)) return null;
        var chunk=s.body.getChunkSource().getChunkNow(s.at.getX()>>4,s.at.getZ()>>4);
        if (chunk==null || s.entity!=null && (s.entity.isRemoved() || chunk.getBlockEntities().get(s.at)!=s.entity)) {
            sessions.remove(sp);
            return false;
        }
        boolean ok=s.valid.test(sp);
        if (!ok) sessions.remove(sp);
        return ok;
    }
}
