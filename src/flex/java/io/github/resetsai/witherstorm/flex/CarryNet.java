package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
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
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** The public marker and a player's own hand are different views. Neither contains private NBT. */
@EventBusSubscriber(modid="witherstorm")
public final class CarryNet {
    enum Mode { NONE, FLIGHT, HAND, PENDING, FLOW }
    record View(UUID rig,long tick,Mode mode,UUID token,BlockState held,FlightTarget target) implements CustomPacketPayload {
        static final Type<View> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm","hand_view"));
        static final StreamCodec<RegistryFriendlyByteBuf,View> CODEC=StreamCodec.ofMember(View::write,View::read);
        @Override public Type<View> type() { return TYPE; }

        void write(RegistryFriendlyByteBuf buf) {
            buf.writeUUID(rig).writeVarLong(tick).writeEnum(mode);
            if (mode==Mode.NONE || mode==Mode.FLOW) return;
            buf.writeUUID(token);
            if (mode==Mode.FLIGHT) buf.writeVec3(target.center());
            else buf.writeVarInt(Block.getId(held));
        }
        static View read(RegistryFriendlyByteBuf buf) {
            var id=buf.readUUID();
            long time=buf.readVarLong();
            var mode=buf.readEnum(Mode.class);
            if (mode==Mode.NONE || mode==Mode.FLOW) return new View(id,time,mode,null,null,null);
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

    private boolean busy,failed;
    private final Map<ServerPlayer,Long> flow=new IdentityHashMap<>();
    private final Map<ServerPlayer,View> previous=new IdentityHashMap<>();
    private final Map<ServerPlayer,Long> sequence=new IdentityHashMap<>();
    private final Map<ServerPlayer,Long> last=new IdentityHashMap<>();

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("hand2")
                .playToClient(View.TYPE,View.CODEC,(p,ctx) -> CarryOverlay.receive(ctx.player().level(),p))
                .playToServer(Intent.TYPE,Intent.CODEC,(p,ctx) -> {
                    var player=(ServerPlayer)ctx.player();
                    var world=player.getServer().overworld();
                    if (world!=player.serverLevel()) return;
                    try {
                        var rig=FlexRig.find(world);
                        var stage=StormStage.hand(world);
                        var net=network(rig,stage);
                        if (net==null || !net.act(player,p,rig==null?null:new Route(
                                new VolumeAccess(rig,world,world.getServer().getLevel(Workshop.KEY),player)),stage))
                            player.displayClientMessage(Component.translatable("hud.witherstorm.carry.denied"),true);
                    } catch (IllegalStateException ex) {
                        player.displayClientMessage(Component.literal(ex.getMessage()),true);
                    }
                });
    }

    private static CarryNet network(FlexRig rig,StageHand stage) {
        return stage!=null ? stage.net():rig!=null ? rig.hands:null;
    }

    private static boolean gone(ServerPlayer player,ServerLevel world) {
        return player.isRemoved() || player.hasDisconnected() || player.serverLevel()!=world;
    }

    static void publish(ServerLevel world,FlexRig rig) {
        var stage=StormStage.hand(world);
        var net=network(rig,stage);
        if (net==null) return;
        if (rig!=null && rig.hands!=net) rig.hands.clear();
        try {
            if (stage!=null) stage.supply().load(world);
            net.publish(world,rig,stage);
            net.failed=false;
        } catch (IllegalStateException error) {
            // A corrupt or inaccessible hand must not look like permission for a second claim.
            if (!net.failed) LogUtils.getLogger().error("Cannot read creative hand ownership",error);
            net.failed=true;
        }
    }

    private void clear() {
        previous.clear();
        flow.clear();
        last.clear();
        sequence.clear();
    }

    // Clients already receive the real flight roster. Send only an owner/tick for aiming, never
    // thousands of server-side ray tests per player per tick, or copies of the private cargo.
    private void publish(ServerLevel world,FlexRig rig,StageHand stage) {
        var target=rig!=null && rig.active()?rig.intake.target():null;
        long tick=world.getGameTime();
        previous.keySet().removeIf(p->gone(p,world));
        last.keySet().removeIf(p->gone(p,world));
        sequence.keySet().removeIf(p->gone(p,world));
        flow.keySet().removeIf(p->gone(p,world));
        boolean online=stage!=null && stage.live() && !stage.supply().units().isEmpty();
        for (var player:world.players()) {
            var held=stage==null?null:stage.supply().carrying(player.getUUID());
            UUID owner=held!=null?stage.id():rig==null?null:rig.id();
            if (held==null && rig!=null) held=rig.growth.carrying(player.getUUID());
            var old=previous.get(player);
            View view;
            if (held!=null) {
                var mode=held.intent()==null ? Mode.HAND : Mode.PENDING;
                if (old!=null && owner.equals(old.rig) && old.mode==mode && held.id().equals(old.token)
                        && tick>=old.tick && tick-old.tick<10) continue;
                view=new View(owner,tick,mode,held.id(),held.cargo().state(),null);
            } else if (target!=null && player.distanceToSqr(target.center())<24*24) {
                view=new View(rig.id(),tick,Mode.FLIGHT,target.id(),null,target);
            } else view=old==null?null:new View(old.rig,tick,Mode.NONE,null,null,null);
            if (view!=null) {
                if (view.mode==Mode.NONE) previous.remove(player);
                else previous.put(player,view);
                PacketDistributor.sendToPlayer(player,view);
            }
            if (online && held==null && player.isCreative() && tick-flow.getOrDefault(player,-100L)>=3) {
                PacketDistributor.sendToPlayer(player,new View(stage.id(),tick,Mode.FLOW,null,null,null));
                flow.put(player,tick);
            }
        }
    }

    /** Bind the projected volume to its own persistent ledger and disposable preview. */
    record Route(VolumeAccess ctx,GrowthLedger ledger,StormIntake intake) {
        Route(VolumeAccess ctx) { this(ctx,ctx.rig().growth,ctx.rig().intake); }
    }

    // FlightTarget reports squared distance; FlowPath.Hit reports actual distance to the entry face.
    // On a geometric tie, retain the existing preview on both sides.
    static boolean nearer(FlowPath.Hit flow,double legacySquared) {
        return flow!=null && flow.distance()*flow.distance()<legacySquared;
    }

    boolean act(ServerPlayer player,Intent request,Route route,StageHand stage) {
        var world=player.serverLevel();
        long tick=world.getGameTime();
        if (busy || !world.getServer().isSameThread() || world.noSave || !CarryRack.available(player)
                || request.tick>tick || request.tick<tick-(request.block==null?5:20)
                || request.sequence<=sequence.getOrDefault(player,0L) || tick-last.getOrDefault(player,-100L)<3
                || (request.block==null)!=(request.face==null)) return false;
        var ctx=route==null?null:route.ctx();
        var rig=ctx==null?null:ctx.rig();
        if (ctx!=null && (ctx.world()!=world || ctx.player()!=player)) return false;
        boolean volume=rig!=null && rig.id().equals(request.rig);
        boolean model=stage!=null && stage.id().equals(request.rig);
        if (volume==model) return false;
        sequence.put(player,request.sequence);
        last.put(player,tick);
        busy=true;
        try {
            if (stage!=null) stage.supply().load(world);
            var held=route==null?null:route.ledger().carrying(player.getUUID());
            var cargo=stage==null?null:stage.supply().carrying(player.getUUID());
            if (held!=null && cargo!=null) return false;
            var grid=rig==null?null:rig.projected();
            if (request.block!=null) {
                var parcel=model?cargo:held;
                if (parcel==null || !parcel.id().equals(request.token) || parcel.intent()!=null) return false;
                var hit=CarryRack.aimed(player,grid);
                if (hit==null || !request.block.equals(hit.getBlockPos()) || hit.getDirection()!=request.face) return false;
                var target=request.block.relative(request.face);
                if (stage!=null && (!stage.visible().test(player.getEyePosition(),hit.getLocation())
                        || !stage.clear().test(target))) return false;
                if (volume) return route.ledger().placeCarried(ctx,request.token,request.block,request.face);
                return stage.supply().place(player,request.token,hit,p->stage.clear().test(p)
                        && stage.visible().test(player.getEyePosition(),hit.getLocation())
                        && (grid==null || CargoPlacement.clearProjection(grid,player.getEyePosition(),
                                hit.getLocation(),new AABB(p).deflate(1.e-6))));
            }
            if (held!=null || cargo!=null) return false;
            var legacy=rig!=null && rig.active()?route.intake().target():null;
            double distance=legacy==null?Double.POSITIVE_INFINITY:legacy.distance(player,grid);
            var flight=stage!=null && stage.live()?stage.supply().pick(player):null;
            var eye=player.getEyePosition();
            if (nearer(flight,distance)) {
                if (!model || !flight.id().equals(request.token)) return false;
                return stage.supply().intercept(player,request.token,now->now.equals(flight)
                        && (grid==null || grid.pick(eye,now.point())==null)
                        && stage.visible().test(eye,now.point()));
            }
            if (!volume || !Double.isFinite(distance) || !legacy.id().equals(request.token)) return false;
            var point=eye.add(player.getViewVector(1).normalize().scale(Math.sqrt(distance)));
            return (stage==null || stage.visible().test(eye,point)) && route.intake().intercept(ctx,request.token);
        } finally { busy=false; }
    }
}
