package io.github.resetsai.witherstorm.flex.motion;

import static io.github.resetsai.witherstorm.flex.motion.StormRhythm.arc;
import static io.github.resetsai.witherstorm.flex.motion.StormRhythm.noise;

/**
 * An ambient intention, indexed directly by the accepted score clock.
 * All observers see the same act after seeking, reloading or changing cue.
 * This only stages a performance. It cannot select a real target or grant a hit.
 */
record StormAttention(Act act,long index,double time,int side,int lead,double energy) {
    enum Act { REST, INVESTIGATE, HORIZON, RECHECK, HANDOFF, SHELTER }
    private static final Act[] ACTS=Act.values();
    private static final int SPAN=371;

    static double start(long index) { return SPAN*(double)index+106*noise(index*67+55); }

    // Six three-bit slots, shuffled without allocating an array per sample.
    private static int deck(long bag) {
        int packed=0;
        for (int k=1;k<ACTS.length;k++) {
            int a=3*(int)(noise(bag*37+k+11)*(k+1));
            int prior=packed>>a&7;
            packed=(packed&~(7<<a)) | (k<<a) | (prior<<(3*k));
        }
        return packed;
    }

    private static Act act(long index) {
        long bag=Math.floorDiv(index,ACTS.length);
        int k=Math.floorMod(index,ACTS.length);
        int packed=deck(bag);
        // Only exchange the first two slots. The previous bag's last slot
        // is known even on a cold join, without simulating earlier acts.
        if (k<2 && (packed&7)==(deck(bag-1)>>(3*(ACTS.length-1))&7)) k=1-k;
        return ACTS[packed>>(3*k)&7];
    }

    static StormAttention at(double clock) {
        long i=(long)Math.floor(clock/SPAN);
        if (clock<start(i)) --i;
        double t=(clock-start(i))/(start(i+1)-start(i));
        int side=noise(i*67+5)<.5 ? -1 : 1;
        int lead=noise(i*67+9)<.33 ? 1 : side+1;
        return new StormAttention(act(i),i,t,side,lead,.73+.27*noise(i*67+2));
    }

    // Each act blends out before the next, including the late confirmation.
    double focus() {
        return energy*switch (act) {
            case REST -> arc(time,.06,.32,.72,.99);
            case INVESTIGATE -> arc(time,.03,.20,.42,.71);
            case HORIZON -> arc(time,.04,.32,.65,.95);
            case RECHECK -> arc(time,.01,.17,.22,.46)+.8*arc(time,.43,.63,.74,.98);
            case HANDOFF -> arc(time,.05,.22,.53,.78);
            case SHELTER -> arc(time,.09,.36,.67,.91);
        };
    }

    double reply() {
        return energy*switch (act) {
            case INVESTIGATE -> arc(time,.54,.73,.77,.96);
            case RECHECK -> arc(time,.26,.38,.43,.57);
            case HANDOFF -> arc(time,.40,.65,.76,.98);
            default -> 0;
        };
    }
}
