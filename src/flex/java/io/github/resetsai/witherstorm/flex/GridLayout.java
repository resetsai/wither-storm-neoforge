package io.github.resetsai.witherstorm.flex;

import net.minecraft.core.BlockPos;

/** Material addresses and the matching projection. X is the fastest-changing packet index. */
enum GridLayout {
    ROOM(Workshop.MIN,Workshop.MAX),
    ARM(Workshop.MIN,Workshop.ARM_MAX),
    TWIN(new BlockPos(-36,-2,0),new BlockPos(47,8,5)),
    BODY(new BlockPos(-36,-2,-7),new BlockPos(47,23,9));

    // Two outward spans share the plane x=6. The nine rotations are ordered by increasing X.
    static final int ROOT = 6, REACH = 38;
    private final BlockPos min, max;
    private final int width,height,size;

    GridLayout(BlockPos min,BlockPos max) {
        this.min = min;
        this.max = max;
        width=max.getX()-min.getX()+1;
        height=max.getY()-min.getY()+1;
        size=width*height*(max.getZ()-min.getZ()+1);
    }

    static GridLayout of(boolean arm) { return arm ? ARM : ROOM; }
    BlockPos min() { return min; }
    BlockPos max() { return max; }
    int size() { return size; }

    /** Material coordinates. The full storage rectangle also includes deliberate gaps. */
    boolean contains(BlockPos p) {
        if (this==BODY) return BodyLattice.domain(p);
        return p.getX()>=min.getX() && p.getX()<=max.getX()
                && p.getY()>=min.getY() && p.getY()<=max.getY()
                && p.getZ()>=min.getZ() && p.getZ()<=max.getZ();
    }

    boolean containsIndex(int i) {
        return i>=0 && i<size && (this!=BODY || contains(min.offset(i%width,i/width%height,i/(width*height))));
    }

    boolean validMaterials(CellGrid cells) {
        if (!cells.matches(this)) return false;
        if (this==BODY) for (var cell : cells.occupied()) if (!contains(cell.pos())) return false;
        return true;
    }

    boolean accepts(PoseSample pose,double leftStretch) {
        int n = pose.controls().size();
        if (this==BODY) return n==9 && leftStretch==1 && pose.stretch()==1;
        if (!BodyAngles.REST.equals(pose.angles())) return false;
        if (this==TWIN) return n==9 && leftStretch>=1 && leftStretch<=1.12
                && pose.stretch()>=1 && pose.stretch()<=1.12;
        return (this==ARM || n==3) && leftStretch==pose.stretch();
    }

    Lattice map(PoseSample pose,double leftStretch) {
        if (!accepts(pose,leftStretch)) throw new IllegalArgumentException("Invalid volume pose");
        if (this==BODY) return Lattice.accept(null,new BodyLattice(pose,pose.angles()));
        var result = this==TWIN
                ? new Lattice(pose,2*REACH,.5,3,min,max,ROOT-REACH,ROOT,leftStretch)
                : Lattice.workshop(pose,this==ARM);
        return Lattice.accept(null,result);
    }
}
