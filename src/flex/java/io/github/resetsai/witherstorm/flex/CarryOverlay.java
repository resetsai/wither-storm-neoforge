package io.github.resetsai.witherstorm.flex;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.network.PacketDistributor;

/** A read-only reminder. The real cargo never enters the client inventory. */
final class CarryOverlay {
    private static Level level;
    private static CarryNet.View active;
    private static int ttl;
    private static boolean pressed;

    static void receive(Level world,CarryNet.View packet) {
        if (!world.isClientSide || world.dimension()!=Level.OVERWORLD) return;
        if (level!=world) clear();
        level=world;
        if (packet.mode()==CarryNet.Mode.FLOW) return;
        if (active!=null && packet.tick()<active.tick()) return;
        active=packet.mode()==CarryNet.Mode.NONE ? null:packet;
        ttl=packet.mode()==CarryNet.Mode.FLIGHT ? 7:29;
    }

    static void clear() {
        level=null;
        active=null;
        ttl=0;
        pressed=false;
    }

    static void tick(Minecraft mc) {
        if (mc.level!=level) clear();
        if (active!=null && !mc.isPaused() && --ttl<=0) active=null;
        if (!mc.options.keyUse.isDown()) pressed=false;
    }

    private static CarryNet.View selected(Minecraft mc,Replica view) {
        var player=mc.player;
        if (player==null || mc.screen!=null || mc.level!=level || !player.isCreative()
                || player.isUsingItem() || !player.getMainHandItem().isEmpty()) return null;
        if (active!=null && active.mode()!=CarryNet.Mode.FLIGHT) return active;
        double old=active!=null && view!=null && view.id.equals(active.rig())
                ? active.target().distance(player,view.grid):Double.POSITIVE_INFINITY;
        return Double.isFinite(old)?active:null;
    }

    static boolean use(Minecraft mc,Replica view,long sequence) {
        if (pressed) return true;
        var current=selected(mc,view);
        if (current==null) return false;
        pressed=true;
        if (current.mode()==CarryNet.Mode.PENDING) return true;
        if (current.mode()==CarryNet.Mode.FLIGHT) {
            PacketDistributor.sendToServer(new CarryNet.Intent(current.rig(),current.tick(),current.token(),sequence,null,null));
        } else {
            if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType()!=HitResult.Type.BLOCK) return true;
            PacketDistributor.sendToServer(new CarryNet.Intent(current.rig(),current.tick(),current.token(),sequence,
                    hit.getBlockPos(),hit.getDirection()));
        }
        mc.player.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
        return true;
    }

    static void draw(Minecraft mc,Replica view,net.minecraft.client.gui.GuiGraphics graphics) {
        var current=selected(mc,view);
        if (current==null) return;
        var mode=current.mode();
        int center=graphics.guiWidth()/2,y=graphics.guiHeight()/2+21;
        if (mode==CarryNet.Mode.FLIGHT) {
            graphics.drawCenteredString(mc.font,Component.translatable("hud.witherstorm.carry.catch"),center,y,0xFFC7F9FD);
            return;
        }
        boolean locked=mode==CarryNet.Mode.PENDING;
        var icon=new ItemStack(current.held().getBlock());
        var message=Component.translatable(locked ? "hud.witherstorm.carry.pending" : "hud.witherstorm.carry.place",
                icon.getHoverName());
        int length=mc.font.width(message);
        y=graphics.guiHeight()-68;
        int left=center-length/2-9;
        graphics.fill(left-5,y-5,left+length+26,y+16,0xCF14101E);
        graphics.renderItem(icon,left,y-3);
        graphics.drawString(mc.font,message,left+19,y+1,locked ? 0xFFFFB480 : 0xFFE1D5FD,true);
    }
}
