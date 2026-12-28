package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.ArmDirector;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** The server sends only overridden paths, in body space. No material addresses or inventories. */
final class StormPaths {
    static final StormPaths EMPTY=new StormPaths(0,null,null);
    private static final int VALID=0x1f03fc;
    private final int mask;
    private final Vector3dc[][] old,next;

    private StormPaths(int mask,Vector3dc[][] old,Vector3dc[][] next) {
        this.mask=mask;
        this.old=old;
        this.next=next;
    }

    static StormPaths capture(ArmDirector source) {
        if (source==null) return EMPTY;
        int mask=0;
        for (int i=0;i<21;i++) if (source.controlled(i)) mask|=1<<i;
        if (mask==0) return EMPTY;
        var old=new Vector3dc[21][];
        var next=new Vector3dc[21][];
        for (int i=0;i<21;i++) if ((mask & (1<<i))!=0) {
            old[i]=source.previous(i);
            next[i]=source.current(i);
        }
        return new StormPaths(mask,old,next);
    }

    boolean moving() { return mask!=0; }
    StormFrame.Control interpolate(double partial) {
        return moving()?ArmDirector.interpolate(old,next,partial):null;
    }

    void write(RegistryFriendlyByteBuf b) {
        b.writeVarInt(mask);
        for (int i=0;i<21;i++) if ((mask & (1<<i))!=0) {
            b.writeByte(next[i].length);
            for (var point:old[i]) put(b,point);
            for (var point:next[i]) put(b,point);
        }
    }

    private static void put(RegistryFriendlyByteBuf b,Vector3dc p) {
        b.writeFloat((float)p.x());
        b.writeFloat((float)p.y());
        b.writeFloat((float)p.z());
    }

    private static Vector3dc[] row(RegistryFriendlyByteBuf b,int n) {
        var row=new Vector3dc[n];
        for (int i=0;i<n;i++) {
            var p=new Vector3d(b.readFloat(),b.readFloat(),b.readFloat());
            if (!(p.lengthSquared()<8192.*8192.)) throw new IllegalArgumentException("Invalid body coordinates");
            row[i]=p;
        }
        return row;
    }

    static StormPaths read(RegistryFriendlyByteBuf b) {
        int mask=b.readVarInt();
        if (mask==0) return EMPTY;
        if ((mask & ~VALID)!=0) throw new IllegalArgumentException("Invalid branch mask");
        var old=new Vector3dc[21][];
        var next=new Vector3dc[21][];
        for (int i=0;i<21;i++) if ((mask & (1<<i))!=0) {
            int n=b.readUnsignedByte();
            if (n<3 || n>StormRig.CAPACITY) throw new IllegalArgumentException("Invalid path size");
            old[i]=row(b,n);
            next[i]=row(b,n);
        }
        return new StormPaths(mask,old,next);
    }
}
