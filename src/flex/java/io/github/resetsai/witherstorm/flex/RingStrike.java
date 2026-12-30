package io.github.resetsai.witherstorm.flex;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ExplosionEvent;

/** Explosion splash against the lightweight ring. Orbit itself stays entity-free. */
@EventBusSubscriber(modid="witherstorm")
public final class RingStrike {
    @SubscribeEvent
    public static void detonate(ExplosionEvent.Detonate event) {
        if (!(event.getLevel() instanceof ServerLevel world) || world.dimension()!=Level.OVERWORLD) return;
        var supply=StormStage.ring(world);
        if (supply==null) return;
        var boom=event.getExplosion();
        var at=boom.center();
        double reach=Math.max(2,boom.radius());
        splash(supply,world,at,reach);
    }

    static int splash(StageSupply supply,ServerLevel world,Vec3 at,double reach) {
        return supply.blast(world,at,reach,null);
    }

    private RingStrike() {}
}
