package io.github.resetsai.witherstorm.flex;

import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** Bounded, visual-only rail samples in workshop coordinates. There is no vehicle or inventory NBT. */
record CartPacket(UUID id, long version, List<Car> cars) implements CustomPacketPayload {
    static final int LIMIT = 16;
    static final Type<CartPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("witherstorm", "flex_cart"));
    static final StreamCodec<RegistryFriendlyByteBuf, CartPacket> CODEC =
            StreamCodec.ofMember(CartPacket::write, CartPacket::read);

    CartPacket {
        cars = List.copyOf(cars);
        if (version < 0 || cars.size() > LIMIT) throw new DecoderException("Invalid cart frame");
        var seen = new HashSet<UUID>();
        for (var car : cars)
            if (!car.valid() || !seen.add(car.id())) throw new DecoderException("Invalid or duplicate cart");
    }

    @Override public Type<CartPacket> type() { return TYPE; }

    record Pose(Vec3 center, Vec3 forward, Vec3 up, Vec3 side) {}

    record Car(UUID id, boolean chest, BlockPos rail, Vec3 point, Vec3 front, Vec3 back) {
        boolean valid() {
            return Workshop.contains(rail, true) && near(point) && near(front) && near(back)
                    && front.subtract(back).horizontalDistanceSqr() > 1e-5;
        }

        // Even at the edge the samples fit inside the map's one-cell apron. Also rejects NaN.
        private boolean near(Vec3 p) {
            return Math.abs(p.x - (rail.getX() + .5)) <= 1.5 && Math.abs(p.z - (rail.getZ() + .5)) <= 1.5
                    && Math.abs(p.y - (rail.getY() + .5)) <= 1.5;
        }

        /** Follow the track and local roll while keeping the vehicle model orthonormal. */
        Pose project(Lattice map) {
            var center = map.project(point);
            var forward = map.project(front).subtract(map.project(back)).normalize();
            var vertical = map.project(point.add(0, .5, 0)).subtract(center);
            var side = forward.cross(vertical).normalize();
            if (side.lengthSqr() < .9) return null;
            return new Pose(center, forward, side.cross(forward).normalize(), side);
        }
    }

    private void write(RegistryFriendlyByteBuf b) {
        b.writeUUID(id);
        b.writeVarLong(version);
        b.writeByte(cars.size());
        for (var car : cars) {
            b.writeUUID(car.id);
            b.writeBoolean(car.chest);
            b.writeBlockPos(car.rail);
            writeVec(b, car.point);
            writeVec(b, car.front);
            writeVec(b, car.back);
        }
    }

    private static CartPacket read(RegistryFriendlyByteBuf b) {
        var id = b.readUUID();
        long version = b.readVarLong();
        int n = b.readUnsignedByte();
        if (n > LIMIT) throw new DecoderException("Excessive cart count");
        var carts = new ArrayList<Car>(n);
        for (int i = 0; i < n; i++) carts.add(new Car(b.readUUID(), b.readBoolean(), b.readBlockPos(),
                readVec(b), readVec(b), readVec(b)));
        return new CartPacket(id, version, carts);
    }

    private static void writeVec(RegistryFriendlyByteBuf b, Vec3 p) {
        b.writeFloat((float)p.x);
        b.writeFloat((float)p.y);
        b.writeFloat((float)p.z);
    }

    private static Vec3 readVec(RegistryFriendlyByteBuf b) {
        return new Vec3(b.readFloat(), b.readFloat(), b.readFloat());
    }
}
