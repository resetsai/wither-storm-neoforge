package io.github.resetsai.witherstorm.flex;

import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Vanilla main-hand use on the locally verified full-scale surface. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class StormNativeInput {
    private static long sequence;
    @SubscribeEvent(priority=EventPriority.LOW)
    public static void click(InputEvent.InteractionKeyMappingTriggered event) {
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if ((!event.isUseItem() && !event.isAttack()) || event.getHand()!=InteractionHand.MAIN_HAND || p==null
                || !p.isCreative() || p.isSpectator() || mc.screen!=null || mc.level==null
                || mc.getCameraEntity()!=p || p.isPassenger()) return;
        int value=event.isAttack()?StormNativePress.BREAK:StormNativePress.held(p.getMainHandItem());
        if (!event.isAttack() && value<0) return;
        var s=StormSupport.current(mc.level);
        if (s==null || s.cells().site==null) return;
        var hit=StormNativeAim.pick(p,s);
        if (hit==null) return;
        var target=s.realState(hit.pos());
        if (event.isAttack()) {
            var tool=p.getMainHandItem();
            if (target.isAir() || !target.getFluidState().isEmpty()
                    || target.getDestroySpeed(mc.level,hit.pos())<0
                    || !tool.isEmpty() && !tool.getItem().canAttackBlock(target,mc.level,hit.pos(),p)) return;
        } else if (value==0) {
            if (!StormStorage.accepts(target)
                    && (target.hasBlockEntity() && !StormStorage.redstoneEntity(target) || !StormFixtures.supported(target))) return;
        }
        event.setCanceled(true);
        event.setSwingHand(false);
        PacketDistributor.sendToServer(new StormNativePress(s.id(),s.epoch(),s.tick(),s.revision(),
                s.cells().site,hit.pos(),hit.face(),value,++sequence));
        p.swing(InteractionHand.MAIN_HAND);
    }

    private StormNativeInput() {}
}
