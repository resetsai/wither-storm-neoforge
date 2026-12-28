package io.github.resetsai.witherstorm;

import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** A client only looks up the two IDs in its current dimension. No locally stored material. */
record RigView(UUID base, UUID arm) implements CustomPacketPayload {
    static volatile RigView current;
    static final Type<RigView> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm", "rig_view"));

    @Override public Type<RigView> type() { return TYPE; }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("3").playToClient(TYPE, StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, RigView::base, UUIDUtil.STREAM_CODEC, RigView::arm, RigView::new),
            (view, context) -> current = view);
    }
}
