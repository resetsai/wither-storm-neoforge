package io.github.resetsai.witherstorm.flex;

import io.netty.handler.codec.DecoderException;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** The public marker and a player's own hand are different views. Neither contains private NBT. */
@EventBusSubscriber(modid="witherstorm")
public final class CarryNet {
    enum Mode { NONE, FLIGHT, HAND, PENDING }
    record View(UUID rig,long tick,Mode mode,UUID token,BlockState held,FlightTarget target) implements CustomPacketPayload {
        static final Type<View> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm","hand_view"));
        static final StreamCodec<RegistryFriendlyByteBuf,View> CODEC=StreamCodec.ofMember(View::write,View::read);
        @Override public Type<View> type() { return TYPE; }

        void write(RegistryFriendlyByteBuf buf) {
            buf.writeUUID(rig).writeVarLong(tick).writeEnum(mode);
            if (mode==Mode.NONE) return;
            buf.writeUUID(token);
            if (mode==Mode.FLIGHT) buf.writeVec3(target.center());
            else buf.writeVarInt(Block.getId(held));
        }
        static View read(RegistryFriendlyByteBuf buf) {
            var id=buf.readUUID();
            long time=buf.readVarLong();
            var mode=buf.readEnum(Mode.class);
            if (mode==Mode.NONE) return new View(id,time,mode,null,null,null);
            var token=buf.readUUID();
            if (mode==Mode.FLIGHT) {
                var point=buf.readVec3();
                if (!Double.isFinite(point.lengthSqr())) throw new DecoderException("Invalid flight center");
                return new View(id,time,mode,token,null,new FlightTarget(token,point,IntakeDisplay.HALF));
            }
            int raw=buf.readVarInt();
            var state=Block.stateById(raw);
            if (raw<0 || raw!=Block.getId(state) || !BlockCargo.supports(state.getBlock()))
                throw new DecoderException("Invalid carried type");
            return new View(id,time,mode,token,state,null);
        }
    }

    record Intent(UUID rig,long tick,UUID token,long sequence,BlockPos block,Direction face) implements CustomPacketPayload {
        static final Type<Intent> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm","hand_use"));
        static final StreamCodec<RegistryFriendlyByteBuf,Intent> CODEC=StreamCodec.ofMember(Intent::write,Intent::read);
        @Override public Type<Intent> type() { return TYPE; }

        void write(RegistryFriendlyByteBuf buf) {
            buf.writeUUID(rig).writeVarLong(tick).writeUUID(token).writeVarLong(sequence).writeBoolean(block!=null);
            if (block!=null) buf.writeBlockPos(block).writeEnum(face);
        }
        static Intent read(RegistryFriendlyByteBuf buf) {
            var id=buf.readUUID();
            long time=buf.readVarLong();
            var token=buf.readUUID();
            long sequence=buf.readVarLong();
            boolean place=buf.readBoolean();
            return new Intent(id,time,token,sequence,place ? buf.readBlockPos():null,place ? buf.readEnum(Direction.class):null);
        }
    }

    private final Map<ServerPlayer,View> previous=new IdentityHashMap<>();
    private final Map<ServerPlayer,Long> sequence=new IdentityHashMap<>();
    private final Map<ServerPlayer,Long> last=new IdentityHashMap<>();

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("hand1")
                .playToClient(View.TYPE,View.CODEC,(p,ctx) -> CarryOverlay.receive(ctx.player().level(),p))
                .playToServer(Intent.TYPE,Intent.CODEC,(p,ctx) -> {
                    var player=(ServerPlayer)ctx.player();
                    var world=player.getServer().overworld();
                    if (world!=player.serverLevel()) return;
                    var rig=FlexRig.find(world);
                    if (rig==null || !rig.id().equals(p.rig)) return;
                    var access=new VolumeAccess(rig,world,world.getServer().getLevel(Workshop.KEY),player);
                    try {
                        if (!rig.hands.act(access,p))
                            player.displayClientMessage(Component.translatable("hud.witherstorm.carry.denied"),true);
                    } catch (IllegalStateException ex) {
                        player.displayClientMessage(Component.literal(ex.getMessage()),true);
                    }
                });
    }

    private static boolean gone(ServerPlayer player,ServerLevel world) {
        return player.isRemoved() || player.hasDisconnected() || player.serverLevel()!=world;
    }

    void publish(FlexRig rig,ServerLevel world) {
        var target=rig.intake.target();
        long tick=world.getGameTime();
        previous.keySet().removeIf(p->gone(p,world));
        last.keySet().removeIf(p->gone(p,world));
        sequence.keySet().removeIf(p->gone(p,world));
        for (var player:world.players()) {
            var held=rig.growth.carrying(player.getUUID());
            var old=previous.get(player);
            View view;
            if (held!=null) {
                var mode=held.intent()==null ? Mode.HAND : Mode.PENDING;
                if (old!=null && old.mode==mode && held.id().equals(old.token) && tick>=old.tick && tick-old.tick<10) continue;
                view=new View(rig.id(),tick,mode,held.id(),held.cargo().state(),null);
            } else if (target!=null && player.distanceToSqr(target.center())<24*24) {
                view=new View(rig.id(),tick,Mode.FLIGHT,target.id(),null,target);
            } else {
                if (old==null) continue;
                view=new View(rig.id(),tick,Mode.NONE,null,null,null);
            }
            if (view.mode==Mode.NONE) previous.remove(player);
            else previous.put(player,view);
            PacketDistributor.sendToPlayer(player,view);
        }
    }

    boolean act(VolumeAccess ctx,Intent request) {
        var player=ctx.player();
        var rig=ctx.rig();
        long tick=ctx.world().getGameTime();
        if (!CarryRack.available(player) || !rig.id().equals(request.rig) || request.tick>tick || request.tick<tick-20
                || request.sequence<=sequence.getOrDefault(player,0L) || tick-last.getOrDefault(player,-100L)<3) return false;
        sequence.put(player,request.sequence);
        last.put(player,tick);
        if (request.block!=null)
            return rig.growth.placeCarried(ctx,request.token,request.block,request.face);
        return request.tick>=tick-5 && rig.active() && rig.intake.intercept(ctx,request.token);
    }
}
