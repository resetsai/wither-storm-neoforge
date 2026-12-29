package io.github.resetsai.witherstorm.flex;

import io.github.resetsai.witherstorm.flex.motion.StormRig;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Signed, exposed SVOL face spans at the three stepped apertures. Never sample the world on the render thread. */
final class StormMouth {
    static final int SIDES=24;
    private static final int D=64;
    private static final int[] STEP={1,D,D*D};
    private static final String[] MATERIALS={"crying_obsidian","magenta_concrete","magenta_stained_glass","pink_stained_glass"};
    private static final WeakHashMap<StormRig,StormMouth[]> CACHE=new WeakHashMap<>();

    record Point(float x,float y,float z) {}
    record Patch(int band,Point a,Point b,Point c,Point d) {}
    final float[] radii=new float[4];
    final int[] count=new int[4];
    final List<Patch> patches;
    final Point[][] ray=new Point[5][SIDES];
    final int eye;
    private final int[][] owners;

    static synchronized StormMouth of(StormRig rig,int head) {
        var mouths=CACHE.computeIfAbsent(rig,key->new StormMouth[3]);
        if (mouths[head]==null) mouths[head]=new StormMouth(rig,head);
        return mouths[head];
    }

    private static int band(String name) {
        for (int i=0;i<MATERIALS.length;i++) if (name.equals("minecraft:"+MATERIALS[i])) return i;
        return -1;
    }
    private static Point local(StormRig.Mount h,Vector3dc raw) {
        var p=h.basis().transformInverse(new Vector3d(raw));
        // Reference point must match StormFrame.eye(), including the side heads' stair step.
        return new Point((float)p.x,(float)p.y,(float)(p.z-2/h.forward().z()));
    }

    private static Vector3d face(int axis,int u,int v,int x,int y,int z,int sign) {
        var raw=new Vector3d();
        raw.setComponent(axis,x-D/2+(sign>0 ? 1:0)+sign*.012);
        raw.setComponent(u,y-D/2);
        raw.setComponent(v,z-D/2);
        return raw;
    }

    private StormMouth(StormRig rig,int head) {
        eye=head;
        var h=rig.head(eye);
        var center=h.eye();
        int x0=(int)center.x()-D/2, y0=(int)center.y()-D/2, z0=(int)center.z()-D/2;
        var atlas=rig.design().volume();
        byte[] states=new byte[D*D*D];
        var clip=new StormVolume.Bounds(x0,y0,z0,x0+D,y0+D,z0+D);
        atlas.forEach(clip,(x,y,z,ex,ey,ez,state,group)->{
            byte key=(byte)(group==h.group()?band(atlas.palette().get(state))+2:1);
            for (int k=z;k<ez;k++) for (int j=y;j<ey;j++) {
                int row=((k-z0)*D+(j-y0))*D;
                java.util.Arrays.fill(states,row+x-x0,row+ex-x0,key);
            }
        });

        var spans=new ArrayList<Patch>();
        var addresses=new ArrayList<int[]>();
        var rowOwners=new int[D];
        var units=new ArrayList<Point>();
        var indexes=new ArrayList<Integer>();
        double[] area=new double[4];
        for (int axis=0;axis<3;axis++) {
            double weight=h.forward().get(axis);
            if (Math.abs(weight)<.00001) continue;
            int sign=weight>0 ? 1:-1;
            int u=(axis+1)%3,v=(axis+2)%3;
            for (int k=1;k<D-1;k++) for (int row=0;row<D;row++) {
                int base=k*STEP[axis]+row*STEP[v];
                for (int i=0;i<D;) {
                    int key=states[base+i*STEP[u]];
                    if (key<2 || states[base+i*STEP[u]+sign*STEP[axis]]!=0) { i++; continue; }
                    int first=i;
                    while (i<D && states[base+i*STEP[u]]==key && states[base+i*STEP[u]+sign*STEP[axis]]==0) {
                        var raw=face(axis,u,v,k,i,row,sign);
                        raw.setComponent(u,raw.get(u)+.5).setComponent(v,raw.get(v)+.5);
                        units.add(local(h,raw));
                        // The face can point along X, Y or Z. The pixel belongs
                        // to the real cell centre behind it, not to a screen UV.
                        raw.setComponent(axis,k-D/2+.5);
                        var cell=h.basis().transformInverse(raw);
                        rowOwners[i-first]=StormEyeMask.grid(cell.x,cell.y);
                        indexes.add(key-2);
                        count[key-2]++;
                        area[key-2]+=Math.abs(weight);
                        i++;
                    }
                    addresses.add(java.util.Arrays.copyOf(rowOwners,i-first));
                    spans.add(new Patch(key-2,local(h,face(axis,u,v,k,first,row,sign)),
                            local(h,face(axis,u,v,k,i,row,sign)),local(h,face(axis,u,v,k,i,row+1,sign)),
                            local(h,face(axis,u,v,k,first,row+1,sign))));
                }
            }
        }
        patches=List.copyOf(spans);
        owners=addresses.toArray(int[][]::new);
        double total=0;
        for (int i=3;i>=0;i--) {
            if (count[i]==0) throw new IllegalStateException("Missing authored eye surface "+eye+":"+MATERIALS[i]);
            total+=area[i];
            radii[i]=(float)Math.round(Math.sqrt(total)*.5);
        }

        // Trace a 24-point rail along each actual skin. Corners are anchored
        // inside their owner face. The fifth rail subdivides the inner iris.
        for (int layer=0;layer<ray.length;layer++) for (int i=0;i<SIDES;i++) {
            double theta=i*(Math.PI*2/SIDES);
            double c=Math.cos(theta),s=Math.sin(theta);
            double target=(layer==4?radii[3]*.54:radii[layer]-.48)/Math.max(Math.abs(c),Math.abs(s));
            double best=Double.POSITIVE_INFINITY;
            for (int j=0;j<units.size();j++) {
                if (indexes.get(j)!=Math.min(3,layer)) continue;
                Point p=units.get(j);
                double dx=p.x-c*target,dy=p.y-s*target;
                double score=dx*dx+dy*dy;
                if (score<best) {
                    ray[layer][i]=p;
                    best=score;
                }
            }
        }
    }

    /** Preserve the original stepped rails and their eye plane. Split only
     * the luminous front strips where the verified body lost a real column. */
    StormMouth expose(StormEyeMask mask) {
        return eye==mask.head && mask.count()>0 ? new StormMouth(this,mask):this;
    }

    private StormMouth(StormMouth source,StormEyeMask mask) {
        eye=source.eye;
        System.arraycopy(source.radii,0,radii,0,radii.length);
        for (int i=0;i<source.ray.length;i++)
            System.arraycopy(source.ray[i],0,ray[i],0,SIDES);
        var kept=new ArrayList<Patch>();
        var clipped=new ArrayList<int[]>();
        for (int i=0;i<source.patches.size();i++) {
            var patch=source.patches.get(i);
            int[] row=source.owners[i];
            for (int j=0;j<row.length;) {
                if (mask.cut(row[j])) { j++; continue; }
                int start=j++;
                while (j<row.length && !mask.cut(row[j])) j++;
                count[patch.band]+=j-start;
                if (j-start==row.length) {
                    kept.add(patch);
                    clipped.add(row);
                    continue;
                }
                float lo=(float)start/row.length,hi=(float)j/row.length;
                kept.add(new Patch(patch.band,point(patch.a,patch.b,lo),point(patch.a,patch.b,hi),
                        point(patch.d,patch.c,hi),point(patch.d,patch.c,lo)));
                clipped.add(java.util.Arrays.copyOfRange(row,start,j));
            }
        }
        owners=clipped.toArray(int[][]::new);
        patches=List.copyOf(kept);
    }

    private static Point point(Point a,Point b,float f) {
        return new Point(a.x+(b.x-a.x)*f,a.y+(b.y-a.y)*f,a.z+(b.z-a.z)*f);
    }

    float ratio(int layer) {
        return layer==4?radii[3]*.54f/radii[0]:radii[layer]/radii[0];
    }
}
