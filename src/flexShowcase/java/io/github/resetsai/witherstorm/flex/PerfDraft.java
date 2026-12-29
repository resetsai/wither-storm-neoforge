package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Read-only probe of the tagged entities in flex-draft-replay.txt. Integrated showcase only. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class PerfDraft {
    private static final AABB RANGE=new AABB(18,210,1190,119,294,1310);
    private static long last=-1,client=-1;

    @SubscribeEvent public static void server(ServerTickEvent.Post event) {
        if (!Boolean.getBoolean("witherstorm.draftAudit")) return;
        var world=event.getServer().overworld();
        long t=world.getGameTime();
        if (t==last) return;
        last=t;
        for (var ent:world.getEntities((Entity)null,RANGE,e->e instanceof ServerPlayer || !e.getTags().isEmpty())) {
            var v=ent.getDeltaMovement();
            var p=ent.position();
            var item=ent instanceof ItemEntity drop?drop:null;
            LogUtils.getLogger().info("DRAFT_ACTOR t={} tag={} id={} pos={},{},{} speed={},{},{} fly={} onGround={} item={} age={} HP={} vehicle={} kind={}",
                    t,ent instanceof ServerPlayer?"pilot":ent.getTags().iterator().next(),ent.getUUID(),
                    p.x,p.y,p.z,v.x,v.y,v.z,ent instanceof ServerPlayer u && u.getAbilities().flying,ent.onGround(),
                    item==null?0:item.getItem().getCount(),item==null?ent.tickCount:item.getAge(),
                    ent instanceof LivingEntity b?b.getHealth():0,ent.getRootVehicle().getUUID(),
                    item==null?ent.getType().getDescriptionId():item.getItem().getDescriptionId());
        }
    }

    @SubscribeEvent public static void client(ClientTickEvent.Post event) {
        if (!Boolean.getBoolean("witherstorm.draftAudit")) return;
        var mc=Minecraft.getInstance();
        if (mc.level==null || mc.player==null) return;
        long t=mc.level.getGameTime();
        if (t==client) return;
        client=t;
        var p=mc.player.position();
        LogUtils.getLogger().info("DRAFT_VIEW t={} id={} pos={},{},{} fly={} walk={} hand={}",
                t,mc.player.getUUID(),p.x,p.y,p.z,mc.player.getAbilities().flying,
                mc.options.keyUp.isDown(),mc.player.getInventory().selected);
    }
}
