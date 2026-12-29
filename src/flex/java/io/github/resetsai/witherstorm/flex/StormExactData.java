package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.motion.StormRig.Skin;
import io.github.resetsai.witherstorm.flex.skin.ExactPage;
import io.github.resetsai.witherstorm.flex.skin.ExactPages;
import io.github.resetsai.witherstorm.flex.skin.ExactQuadSink;
import io.github.resetsai.witherstorm.flex.skin.SurfacePages;
import io.github.resetsai.witherstorm.flex.skin.StormPatch;
import io.github.resetsai.witherstorm.flex.volume.StormVolume.Bounds;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import org.joml.Matrix4fc;

final class StormExactData {
    static final int WORDS=7,LIMIT=32768;
    private static final boolean WIDE=Boolean.getBoolean("witherstorm.exactWide");
    final List<Batch> batches=new ArrayList<>();
    final StormRig rig;
    final StormFrame rest;
    final int units,faces,pages;
    final long bytes,sourceBytes,indexMs,packMs;

    StormExactData(StormRig rig) {
        this.rig=rig;
        rest=rig.rest();
        long t=System.nanoTime();
        var input=ExactPages.build(rig);
        long extracted=System.nanoTime();
        var list=new ArrayList<>(input.pages());
        list.sort(Comparator.comparingInt(ExactPage::group).thenComparingInt(p->p.bounds().z0())
                .thenComparingInt(p->p.bounds().y0()).thenComparingInt(p->p.bounds().x0()));
        units=input.units();
        faces=input.faces();
        pages=list.size();
        int i=0;
        long cost=0;
        while (i<list.size()) {
            int first=i,owner=list.get(i).group(),n=0;
            do n+=list.get(i++).faces();
            while (i<list.size() && list.get(i).group()==owner && n+list.get(i).faces()<=LIMIT);
            var batch=new Batch(List.copyOf(list.subList(first,i)),owner,n);
            batch.pack(null);
            cost+=batch.count*4L*WORDS;
            batches.add(batch);
        }
        bytes=cost;
        long finished=System.nanoTime();
        sourceBytes=input.bytes();
        indexMs=(extracted-t)/1000000;
        packMs=(finished-extracted)/1000000;
    }

    // Ownership has moved away from the old renderer. Discard any split
    // rectangles / removed faces before replaying this observer's current edits.
    int restore() {
        int restored=0;
        for (var batch:batches) if (batch.edited) {
            batch.words=null;
            batch.pack(null);
            restored++;
        }
        return restored;
    }

    /** Retain the source pages so that a single hole never needs a second global bake. */
    final class Batch implements ExactQuadSink {
        final List<ExactPage> source;
        final Span[] spans;
        final int owner,family,capacity;
        private final int[] xyz=new int[3];
        int[] words;
        int count,version;
        private Span active;
        private StormPatch.Owners excluded;
        private boolean edited;

        Batch(List<ExactPage> source,int group,int n) {
            this.source=source;
            owner=group;
            family=StormRig.family(group);
            spans=new Span[source.size()];
            capacity=n;
        }

        void pack(StormPatch.Owners omit) {
            edited=true;
            excluded=omit;
            count=0;
            if (words==null) words=new int[capacity*WORDS];
            for (int i=0;i<spans.length;i++) {
                var page=source.get(i);
                active=spans[i]=new Span(page.bounds(),family,count,rest);
                page.emitFast(this);
                active.end=count;
            }
            excluded=null;
            active=null;
            version++;
            edited=omit!=null;
        }

        private boolean omit(int x,int y,int z) {
            return StormWindows.CORE.owners.contains(x,y,z) || StormWindows.JAW.owners.contains(x,y,z)
                    || excluded!=null && excluded.include(x,y,z);
        }

        @Override public void quad(int x,int y,int z,int axis,int sign,int w,int h,int state,int ao,
                                   Skin a,Skin b,Skin c,Skin d) {
            int u=(axis+(sign>0?1:2))%3;
            if (w*h==1) {
                if (omit(x,y,z)) return;
            } else if (excluded!=null || owner==1 || owner==13) {
                // A merged constant-weight rectangle crossing a live window needs
                // exact exclusions. Split only if some original cell is hidden.
                boolean split=false;
                for (int j=0;j<h && !split;j++) for (int i=0;i<w;i++) {
                    if (omit(x+(axis==0?0:u==0?i:j),y+(axis==1?0:u==1?i:j),z+(axis==2?0:u==2?i:j))) {
                        split=true;
                        break;
                    }
                }
                if (split) {
                    if (!a.equals(b) || !a.equals(c) || !a.equals(d) || ao!=(ao&3)*85)
                        throw new IllegalStateException("Nonuniform edit rectangle");
                    for (int j=0;j<h;j++) for (int i=0;i<w;i++)
                        quad(x+(axis==0?0:u==0?i:j),y+(axis==1?0:u==1?i:j),z+(axis==2?0:u==2?i:j),
                                axis,sign,1,1,state,ao,a,b,c,d);
                    return;
                }
            }
            if (w<1 || w>64 || h<1 || h>64 || x< -4096 || x>=4096 || y< -4096 || y>=4096 || z< -4096 || z>=4096 || state>=32)
                throw new IllegalArgumentException("Unrepresentable exact surface");
            if (!StormAtlas.material(state)) active.opaque=false;
            int s=count++*WORDS;
            if (s==words.length) words=Arrays.copyOf(words,words.length+Math.max(WORDS*256,WORDS*(count/3)));
            words[s]=(x+4096)|((y+4096)<<13)|(state<<26);
            words[s+1]=(z+4096)|((w-1)<<13)|((h-1)<<19)|(axis<<25)|(sign>0?1<<27:0);
            words[s+2]=(ao&255)|(a.first()<<8)|(b.first()<<14)|(c.first()<<20)|(d.first()<<26);
            words[s+3]=Float.floatToRawIntBits((float)a.mix());
            words[s+4]=Float.floatToRawIntBits((float)b.mix());
            words[s+5]=Float.floatToRawIntBits((float)c.mix());
            words[s+6]=Float.floatToRawIntBits((float)d.mix());
            if (family==0) return;
            for (int j=0;j<4;j++) {
                int i=j==1 || j==2?w:0,k=j>=2?h:0,n=sign>0?1:0;
                xyz[0]=x+(axis==0?n:u==0?i:k);
                xyz[1]=y+(axis==1?n:u==1?i:k);
                xyz[2]=z+(axis==2?n:u==2?i:k);
                var sk=j==0?a:j==1?b:j==2?c:d;
                active.reach.include(rest,family,sk,xyz);
                active.tight.include(sk,xyz);
            }
        }
    }

    static final class Span {
        final Bounds bounds;
        final SurfacePages.Reach reach;
        final StormSpanBounds tight;
        final int first,family;
        int end;
        boolean opaque=true;
        Span(Bounds bounds,int family,int first,StormFrame rest) {
            tight=family==0?null:new StormSpanBounds(bounds,family,rest);
            this.bounds=bounds;
            this.family=family;
            this.first=first;
            reach=family==0?null:new SurfacePages.Reach();
        }

        double distance2(StormFrame frame,org.joml.Vector3dc viewer) {
            double dx,dy,dz;
            if (tight==null) {
                dx=Math.max(bounds.x0()-viewer.x(),viewer.x()-bounds.x1());
                dy=Math.max(bounds.y0()-viewer.y(),viewer.y()-bounds.y1());
                dz=Math.max(bounds.z0()-viewer.z(),viewer.z()-bounds.z1());
            } else {
                if (!tight.update(frame)) return Double.POSITIVE_INFINITY;
                dx=Math.abs(viewer.x()-tight.x)-tight.u;
                dy=Math.abs(viewer.y()-tight.y)-tight.v;
                dz=Math.abs(viewer.z()-tight.z)-tight.w;
            }
            return (dx>0?dx*dx:0)+(dy>0?dy*dy:0)+(dz>0?dz*dz:0);
        }

        // X/Y and positive W only. The distant projection split changes Z and
        // the sun and main camera must never share a rejection result.
        boolean visible(StormFrame frame,Matrix4fc m) {
            if (reach!=null) return reach.visible(frame,family,m) && (WIDE || tight.visible(frame,m));
            int common=31;
            for (int j=0;j<8;j++) {
                float x=(j&1)==0?bounds.x0():bounds.x1();
                float y=(j&2)==0?bounds.y0():bounds.y1();
                float z=(j&4)==0?bounds.z0():bounds.z1();
                float X=x*m.m00()+y*m.m10()+z*m.m20()+m.m30();
                float Y=x*m.m01()+y*m.m11()+z*m.m21()+m.m31();
                float W=x*m.m03()+y*m.m13()+z*m.m23()+m.m33()+1;
                common&=(X< -W?1:0)|(X>W?2:0)|(Y< -W?4:0)|(Y>W?8:0)|(W<0?16:0);
                if (common==0) return true;
            }
            return false;
        }
    }
}
