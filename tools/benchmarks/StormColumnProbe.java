package io.github.resetsai.witherstorm.flex.volume;

import java.nio.file.Path;
import java.util.Arrays;

/** Verify the exact data passed to Minecraft, one 16 x 4064 x 16 column at a time. */
public final class StormColumnProbe {
    public static void main(String[] args) throws Exception {
        var volume=StormVolume.load(Path.of(args.length==0?"models/storm-v1/data":args[0]));
        var box=volume.bounds();
        long[] counts=new long[volume.palette().size()];
        long empty=0,common=0,mixed=0,active=0,columns=0,checks=0;
        int[] high=new int[256];
        long begin=System.nanoTime();
        for (int cx=(box.x0()>>4)-1;cx<=(box.x1()-1>>4)+1;cx++)
            for (int cz=(box.z0()>>4)-1;cz<=(box.z1()-1>>4)+1;cz++) {
                var column=new StormColumn(volume,cx,cz);
                columns++;
                if (column.blockCount()>0) active++;
                Arrays.fill(high,StormColumn.LOW);
                long total=0;
                for (int j=0;j<StormColumn.COUNT;j++) {
                    int state=column.common(j);
                    if (state==0) { empty++;continue; }
                    int y=StormColumn.LOW+16*j;
                    if (state>0) {
                        total+=4096; counts[state]+=4096;
                        Arrays.fill(high,y+16);
                        common++;
                    } else {
                        mixed++;
                        for (int k=0;k<4096;k++) {
                            int index=column.get(j,k);
                            if (index==0) continue;
                            counts[index]++;
                            total++;
                            high[k&255]=y+1+(k>>8);
                            if ((total&8191)==0) {
                                if (index!=volume.stateAt(cx*16+(k&15),y+(k>>8),cz*16+(k>>4&15)))
                                    throw new AssertionError("Mismatched XYZ address");
                                checks++;
                            }
                        }
                    }
                }
                if (total!=column.blockCount()) throw new AssertionError("Wrong block count in "+cx+","+cz);
                for (int p=0;p<256;p++) if (high[p]!=column.firstFree(p&15,p>>4))
                    throw new AssertionError("Incorrect height map");
            }
        for (int i=1;i<counts.length;i++) if (counts[i]!=volume.stateCounts().get(i))
            throw new AssertionError("Mismatched state "+i);
        if (Arrays.stream(counts).sum()!=volume.blockCount()) throw new AssertionError("Incorrect total");
        System.out.println("SVOL_COLUMNS all="+columns+" active="+active+" blocks="+Arrays.stream(counts).sum()
                +" emptySections="+empty+" single="+common+" mixed="+mixed+" xyz="+checks
                +" heightColumns="+columns*256+" ms="+(System.nanoTime()-begin)/1000000);
        System.out.println("SVOL_PALETTE "+Arrays.toString(counts));
    }
}
