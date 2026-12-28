package io.github.resetsai.witherstorm.flex.motion;

import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEditsWindow;

/** Validates the exact single removal handled by the unexpanded spatial index. */
public final class StormSpatialOpening {
    final StormEditsWindow view;
    final int x,y,z;
    private final boolean empty;

    public StormSpatialOpening(StormEditsWindow view) {
        var b=view.bounds();
        if (!view.complete() || b.x1()-b.x0()!=5 || b.y1()-b.y0()!=5 || b.z1()-b.z0()!=5)
            throw new IllegalArgumentException("Need a verified 5-cube");
        this.view=view;
        x=b.x0()+2; y=b.y0()+2; z=b.z0()+2;
        var base=new StormEdits(view.volume()).window(b);
        empty=view.stateAt(x,y,z)==0;
        if (base.stateAt(x,y,z)==0) throw new IllegalArgumentException("Not a material site");
        for (int i=b.x0();i<b.x1();i++) for (int j=b.y0();j<b.y1();j++) for (int k=b.z0();k<b.z1();k++) {
            if (empty && i==x && j==y && k==z) continue;
            if (base.stateAt(i,j,k)!=view.stateAt(i,j,k) || base.groupAt(i,j,k)!=view.groupAt(i,j,k))
                throw new IllegalArgumentException("Unexpected change at body opening");
        }
    }

    public boolean empty() { return empty; }
}
