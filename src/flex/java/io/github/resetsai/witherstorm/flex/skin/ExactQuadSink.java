package io.github.resetsai.witherstorm.flex.skin;

import io.github.resetsai.witherstorm.flex.motion.StormRig.Skin;

/** Origin is the first owning voxel, not its positive face. U=(axis+(sign>0?1:2))%3,
 * V=3-axis-U. Vertex order (0,0), (width,0), (width,height), (0,height).
 * Use ExactPage.light(ao,corner) for VolumeSurface-compatible brightness. */
@FunctionalInterface
public interface ExactQuadSink {
    /** Called once per cache miss, including distinct bindings of a shared position.
     * A conservative page bound can include an omitted quad but must include
     * every corner that is emitted. Fixed groups use exact page bounds.
     */
    default void bound(int x,int y,int z,Skin skin) {}

    void quad(int x,int y,int z,int axis,int sign,int width,int height,int state,int ao,
              Skin a,Skin b,Skin c,Skin d);
}
