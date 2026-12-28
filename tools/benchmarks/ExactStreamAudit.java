package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormDesign;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormRig.Skin;
import io.github.resetsai.witherstorm.flex.skin.ExactQuadSink;
import java.nio.file.Path;
import java.util.Arrays;

/** Compare the input to the production GPU decoder against the audited unit-grid
 * pages, including every float blend weight. Does not require Minecraft or GL. */
public final class ExactStreamAudit implements ExactQuadSink {
    private int[] words;
    private int start,end,segments,corners;
    private long area,windows;
    private int editedX,editedY,editedZ;
    private StormExactData.Batch editable;

    private void corner(int slot,Skin k) {
        if ((words[start+2]>>>(8+slot*6)&63)!=k.first()
                || words[start+3+slot]!=Float.floatToRawIntBits((float)k.mix()))
            throw new AssertionError("Mismatched binding "+slot);
        corners++;
    }

    private void check(int x,int y,int z,int axis,int sign,int w,int h,int state,int ao,
                       Skin a,Skin b,Skin c,Skin d) {
        if (start>=end) throw new AssertionError("Missing surface");
        int xy=words[start],packed=words[start+1];
        if ((xy&8191)-4096!=x || ((xy>>>13)&8191)-4096!=y || (packed&8191)-4096!=z
                || ((packed>>>13)&63)+1!=w || ((packed>>>19)&63)+1!=h
                || ((packed>>>25)&3)!=axis || ((packed>>>27)&1)*2-1!=sign
                || xy>>>26!=state || (words[start+2]&255)!=ao)
            throw new AssertionError("Mismatched visible cell at "+x+","+y+","+z);
        corner(0,a);
        corner(1,b);
        corner(2,c);
        corner(3,d);
        start+=StormExactData.WORDS;
        area+=w*h;
        segments++;
    }

    private static boolean window(int x,int y,int z) {
        return StormWindows.CORE.owners.contains(x,y,z) || StormWindows.JAW.owners.contains(x,y,z);
    }

    @Override public void quad(int x,int y,int z,int axis,int sign,int w,int h,int state,int ao,
                               Skin a,Skin b,Skin c,Skin d) {
        int u=(axis+(sign<0?2:1))%3;
        boolean split=false;
        for (int j=0;j<h && !split;j++) for (int i=0;i<w;i++)
            if (window(x+(axis==0?0:u==0?i:j),y+(axis==1?0:u==1?i:j),z+(axis==2?0:u==2?i:j))) {
                split=true;
                break;
            }
        if (!split) {
            check(x,y,z,axis,sign,w,h,state,ao,a,b,c,d);
            return;
        }
        for (int j=0;j<h;j++) for (int i=0;i<w;i++) {
            int X=x+(axis==0?0:u==0?i:j),Y=y+(axis==1?0:u==1?i:j),Z=z+(axis==2?0:u==2?i:j);
            if (window(X,Y,Z)) windows++;
            else check(X,Y,Z,axis,sign,1,1,state,ao,a,b,c,d);
        }
    }

    private long countFaces() {
        long count=0;
        for (int j=0;j<editable.count*7;j+=7) {
            int p=editable.words[j+1];
            count+=((p>>>13&63)+1)*((p>>>19&63)+1);
        }
        return count;
    }

    private void run(StormExactData data) {
        for (var batch:data.batches) {
            words=batch.words;
            int at=0;
            for (int i=0;i<batch.spans.length;i++) {
                var span=batch.spans[i];
                if (span.first!=at) throw new AssertionError("Bad page boundary");
                start=span.first*7;
                end=span.end*7;
                batch.source.get(i).emitFast(this);
                if (start!=end) throw new AssertionError("Extra surface");
                at=span.end;
            }
            if (at!=batch.count) throw new AssertionError("Bad batch boundary");
            if (editable==null) for (int i=0;i<at*7;i+=7) {
                int p=words[i+1];
                if ((p>>>13&63)<4 || (p>>>19&63)<4) continue;
                int axis=p>>>25&3;
                editable=batch;
                editedX=(words[i]&8191)-4096+(axis==0?0:2);
                editedY=(words[i]>>>13&8191)-4096+(axis==1?0:2);
                editedZ=(p&8191)-4096+(axis==2?0:2);
                break;
            }
        }
        if (data.units!=44_712_048 || area+windows!=data.units || windows==0 || editable==null)
            throw new AssertionError("Wrong area");
        long intact=countFaces();
        int[] old=Arrays.copyOf(editable.words,editable.count*7);
        editable.pack((x,y,z)->x==editedX && y==editedY && z==editedZ);
        long removed=intact-countFaces();
        if (removed<1 || removed>6) throw new AssertionError("Edit invalidation");
        editable.pack(null);
        if (!Arrays.equals(old,0,old.length,editable.words,0,editable.count*7)) throw new AssertionError("Bad restore");
        System.out.printf("EXACT_STREAM pages=%d batches=%d units=%d windows=%d rectangles=%d corners=%d bytes=%d edit=%d%n",
                data.pages,data.batches.size(),area,windows,segments,corners,data.bytes,removed);
    }

    public static void main(String[] args) throws Exception {
        var data=new StormExactData(new StormRig(StormDesign.from(Path.of(args[0]))));
        new ExactStreamAudit().run(data);
    }
}
