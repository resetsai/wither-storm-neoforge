package io.github.resetsai.witherstorm.flex;

import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** No inventory, BE, eye or placement address comes from the client. */
@EventBusSubscriber(modid="witherstorm")
public record StormNativePress(UUID id,long epoch,long tick,long revision,BlockPos site,BlockPos cell,
                               Direction face,int hand,long sequence) implements CustomPacketPayload {
    static final int BREAK = -1;
    static final int USE = -2;
    static final int IGNORE = Integer.MIN_VALUE;
    private static final Type<StormNativePress> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(
            "witherstorm","native_press"));
    private static final StreamCodec<RegistryFriendlyByteBuf,StormNativePress> CODEC=
            StreamCodec.ofMember(StormNativePress::write,StormNativePress::read);
    private record Gate(long tick,long sequence) {}
    private static final Map<ServerPlayer,Gate> previous=StormSupport.actorMap();

    @Override public Type<StormNativePress> type() { return TYPE; }

    static int held(ItemStack stack) {
        if (stack.isEmpty()) return 0;
        if (!stack.isComponentsPatchEmpty() || !(stack.getItem() instanceof BlockItem blockItem)) return -1;
        return StormFixtures.allowedBlock(blockItem.getBlock())
                ? BuiltInRegistries.ITEM.getId(blockItem) : -1;
    }

    static int resolveHand(StormSupport s,BlockPos cell,ItemStack mainHand,boolean attack,boolean sneaking) {
        if (attack) return BREAK;
        int value=held(mainHand);
        if (value>=0) return value;
        return !sneaking && s!=null && s.state(cell)>=256 && StormFixtures.supported(s.realState(cell))
                ? USE : IGNORE;
    }

    private void write(RegistryFriendlyByteBuf b) {
        b.writeUUID(id);
        b.writeVarLong(epoch);
        b.writeVarLong(tick);
        b.writeVarLong(revision);
        b.writeBlockPos(site);
        b.writeBlockPos(cell);
        b.writeEnum(face);
        b.writeVarInt(hand);
        b.writeVarLong(sequence);
    }

    private static StormNativePress read(RegistryFriendlyByteBuf b) {
        return new StormNativePress(b.readUUID(),b.readVarLong(),b.readVarLong(),b.readVarLong(),
                b.readBlockPos(),b.readBlockPos(),b.readEnum(Direction.class),b.readVarInt(),b.readVarLong());
    }

    boolean matches(StormSupport s) {
        return s!=null && s.id().equals(id) && s.epoch()==epoch && revision==s.revision()
                && tick>=s.tick()-3 && tick<=s.tick() && site.equals(s.cells().site)
                && s.includes(cell);
    }

    static boolean admit(ServerPlayer player,StormNativePress packet) {
        long time=player.serverLevel().getGameTime();
        var old=previous.get(player);
        if (packet.sequence<1 || old!=null && (packet.sequence<=old.sequence || time-old.tick<3)) return false;
        previous.put(player,new Gate(time,packet.sequence));
        return true;
    }

    @SubscribeEvent public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("storm_native1").playToServer(TYPE,CODEC,(packet,ctx)->{
            if (!(ctx.player() instanceof ServerPlayer player)) return;
            if (admit(player,packet)) StormNativeAction.handle(player,packet);
        });
    }
}
