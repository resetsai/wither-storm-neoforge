package io.github.resetsai.witherstorm.flex;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.height.ColumnProbe;
import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** The integrated lab host publishes only material slices. The renderer never reads a ServerLevel. */
@EventBusSubscriber(modid="witherstorm")
public final class ColumnLink {
    static final int LOW = -1500, HIGH = 1499, LENGTH = HIGH-LOW+1, RADIUS = 64;
    static final ColumnPages LAYOUT = new ColumnPages(LENGTH,-1,1,-1,1);
    private static final int MAX_BYTES = 16_384;
    private static Request request, sent;
    private static ColumnPages.Writer writer;
    private static ColumnProbe.Snapshot latest;
    private static long revision;
    private record Request(UUID player, int y, boolean moving) {}

    // Always transfer a byte stream, even on a local connection which skips the outer network codec.
    record Window(int y, boolean moving, int blocks, byte[] slices) implements CustomPacketPayload {
        static final Type<Window> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm","height_window"));
        static final StreamCodec<RegistryFriendlyByteBuf, Window> CODEC = StreamCodec.ofMember(Window::write, Window::read);

        Window {
            if (y<LOW || y>HIGH || blocks<0 || blocks>24000 || slices.length>MAX_BYTES)
                throw new IllegalArgumentException("Invalid window header");
        }
        @Override public Type<Window> type() { return TYPE; }
        private void write(RegistryFriendlyByteBuf b) {
            b.writeShort(y);
            b.writeBoolean(moving);
            b.writeVarInt(blocks);
            b.writeByteArray(slices);
        }
        private static Window read(RegistryFriendlyByteBuf b) {
            return new Window(b.readShort(),b.readBoolean(),b.readVarInt(),b.readByteArray(MAX_BYTES));
        }
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("height1").playToClient(Window.TYPE,Window.CODEC,(window,ctx) -> {
            var level = ctx.player().level();
            var data = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(window.slices()),level.registryAccess(),
                    ConnectionType.NEOFORGE);
            try {
                var frame = LAYOUT.read(data);
                if (data.isReadable()) throw new IllegalArgumentException("Trailing material bytes");
                ColumnView.receive(level,window,frame);
            } finally { data.release(); }
        });
    }

    @SubscribeEvent
    public static void commands(RegisterCommandsEvent event) {
        if (!Boolean.getBoolean("witherstorm.heightProbe") || !Boolean.getBoolean("witherstorm.showcase")) return;
        var root = Commands.literal("columnview").requires(s -> s.hasPermission(2) && s.isPlayer()
                && s.getServer().isSingleplayer() && !s.getServer().isPublished());
        var height = Commands.argument("y",IntegerArgumentType.integer(LOW,HIGH));
        for (String mode : new String[]{"hold","move"})
            height.then(Commands.literal(mode).executes(c -> {
                var player = c.getSource().getPlayerOrException();
                request = new Request(player.getUUID(),IntegerArgumentType.getInteger(c,"y"),mode.equals("move"));
                return 1;
            }));
        root.then(height).then(Commands.literal("off").executes(c -> { request=null; return 1; }));
        event.getDispatcher().register(root);
    }

    private static BlockState state(int material) {
        return switch (material) {
            case 0 -> Blocks.AIR.defaultBlockState();
            case 1 -> ShellBlocks.PLATE.get().defaultBlockState();
            case 2 -> ShellBlocks.VEIN.get().defaultBlockState();
            case 3 -> ShellBlocks.NODE.get().defaultBlockState();
            case 4 -> Blocks.STONE.defaultBlockState();
            default -> throw new IllegalStateException("Unknown column material");
        };
    }

    private static void send(ServerPlayer player, Request focus, ColumnPages.Frame frame, int reads) {
        var data = new RegistryFriendlyByteBuf(Unpooled.buffer(),player.registryAccess(),ConnectionType.NEOFORGE);
        try {
            LAYOUT.write(data,frame);
            var bytes = new byte[data.readableBytes()];
            data.readBytes(bytes);
            PacketDistributor.sendToPlayer(player,new Window(focus.y,focus.moving,latest.blocks(),bytes));
            LogUtils.getLogger().info("COLUMN_TX seq={} base={} rev={} y={} reads={} slices={} bytes={} resident={}",
                    frame.serial(),frame.base(),frame.revision(),focus.y,reads,frame.count(),bytes.length,writer.resident());
        } finally { data.release(); }
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void tick(ServerTickEvent.Post event) {
        if (request==null && sent==null) return;
        var server = event.getServer();
        var sample = ColumnProbe.current();
        var player = request==null ? null : server.getPlayerList().getPlayer(request.player);
        if (sample==null || player==null || player.level().dimension()!=Level.OVERWORLD
                || !server.isSingleplayer() || server.isPublished() || sent!=null && !sent.player.equals(request.player)) {
            if (sent!=null) {
                var previous = server.getPlayerList().getPlayer(sent.player);
                if (previous!=null) send(previous,sent,writer.leave(),0);
            }
            // Only a missing source may restart a stream automatically, always with a fresh UUID.
            var retry = sample==null && ColumnProbe.recovering() && player!=null && player.level().dimension()==Level.OVERWORLD
                    && server.isSingleplayer() && !server.isPublished() ? request : null;
            clear();
            request = retry;
            return;
        }
        if (sample==latest && request==sent) return;
        if (writer==null) writer = LAYOUT.new Writer();
        if (sample!=latest) revision++;
        int center = request.y-LOW;
        int first = Math.max(0,center-RADIUS), last = Math.min(LENGTH-1,center+RADIUS-1);
        int[] reads = {0};
        var frame = writer.capture(revision,first,last,sent==null,i -> sample.shared(latest,i),p -> {
            reads[0]++;
            return state(sample.material(-p.getY(),p.getX()+LOW,p.getZ()));
        });
        latest = sample;
        send(player,request,frame,reads[0]);
        sent = request;
    }

    @SubscribeEvent
    public static void stop(ServerStoppingEvent event) { clear(); }

    private static void clear() {
        sent = request = null;
        latest = null;
        revision = 0;
        writer = null;
    }
}
