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
        if (world==level && active!=null && active.rig().equals(packet.rig()) && packet.tick()<active.tick()) return;
        level=world;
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

    private static boolean relevant(Minecraft mc,Replica view) {
        if (mc.player==null || mc.screen!=null || mc.level!=level || active==null || !mc.player.isCreative()
                || !mc.player.getMainHandItem().isEmpty()) return false;
        if (active.mode()!=CarryNet.Mode.FLIGHT) return true;
        return view!=null && view.id.equals(active.rig()) && active.target().reachable(mc.player,view.grid);
    }

    static boolean use(Minecraft mc,Replica view,long sequence) {
        if (pressed) return true;
        if (!relevant(mc,view)) return false;
        pressed=true;
        var current=active;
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
        if (!relevant(mc,view)) return;
        var mode=active.mode();
        int center=graphics.guiWidth()/2,y=graphics.guiHeight()/2+21;
        if (mode==CarryNet.Mode.FLIGHT) {
            graphics.drawCenteredString(mc.font,Component.translatable("hud.witherstorm.carry.catch"),center,y,0xFFC7F9FD);
            return;
        }
        boolean locked=mode==CarryNet.Mode.PENDING;
        var icon=new ItemStack(active.held().getBlock());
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
