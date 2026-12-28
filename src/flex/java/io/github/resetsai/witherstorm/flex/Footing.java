package io.github.resetsai.witherstorm.flex;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Material contact at logout. Valid only for the same assembly and returning player position. */
record Footing(UUID rig, BlockPos cell, String block, Vec3 point, Vec3 offset, Vec3 saved) {
    private static Vec3 vector(CompoundTag t,String key) {
        if (!t.contains(key+"X",Tag.TAG_DOUBLE) || !t.contains(key+"Y",Tag.TAG_DOUBLE)
                || !t.contains(key+"Z",Tag.TAG_DOUBLE)) return null;
        var v = new Vec3(t.getDouble(key+"X"),t.getDouble(key+"Y"),t.getDouble(key+"Z"));
        return Double.isFinite(v.lengthSqr()) ? v : null;
    }
    private static void write(CompoundTag t,String key,Vec3 v) {
        t.putDouble(key+"X",v.x);
        t.putDouble(key+"Y",v.y);
        t.putDouble(key+"Z",v.z);
    }

    CompoundTag save() {
        var t = new CompoundTag();
        t.putUUID("Rig",rig);
        t.putLong("Cell",cell.asLong());
        t.putString("Block",block);
        write(t,"Contact",point);
        write(t,"Delta",offset);
        write(t,"Feet",saved);
        return t;
    }

    static Footing read(CompoundTag tag,UUID id,Vec3 feet) {
        if (!tag.hasUUID("Rig") || !tag.getUUID("Rig").equals(id) || !tag.contains("Cell",Tag.TAG_LONG)
                || tag.getString("Block").isEmpty() || !Double.isFinite(feet.lengthSqr())) return null;
        var cell = BlockPos.of(tag.getLong("Cell"));
        var point = vector(tag,"Contact");
        var d = vector(tag,"Delta");
        var saved = vector(tag,"Feet");
        if (point == null || d == null || saved == null || saved.distanceToSqr(feet) > .3*.3
                || !new AABB(cell).inflate(.001).contains(point) || d.lengthSqr() > .5*.5) return null;
        return new Footing(id,cell,tag.getString("Block"),point,d,saved);
    }

    static Footing capture(UUID id,ProjectedGrid grid,Vec3 feet,AABB body) {
        if (!grid.bounds.intersects(body.inflate(.08))) return null;
        var surface = new SurfaceMotion(grid);
        var support = surface.support(body,.07,.07);
        if (support == null || surface.intersects(body.deflate(.075))) return null;
        var middle = surface.support(new AABB(feet.x-.001,feet.y,feet.z-.001,feet.x+.001,feet.y+1,feet.z+.001),.18,.07);
        if (middle != null) support = middle;
        return new Footing(id,support.cell(),blockName(grid,support.cell()),support.local(),
                feet.subtract(support.point()),feet);
    }

    private static String blockName(ProjectedGrid grid,BlockPos cell) {
        var block = grid.cells.getBlockState(cell).getBlock();
        return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block).toString();
    }

    Vec3 landing(ProjectedGrid grid,AABB body) {
        if (grid.cells.getBlockState(cell).isAir() || !block.equals(blockName(grid,cell))) return null;
        var feet = grid.map.project(point).add(offset);
        var moved = body.move(feet.x-body.getCenter().x,feet.y-body.minY,feet.z-body.getCenter().z);
        var surface = new SurfaceMotion(grid);
        var contact = surface.support(moved,.24,.24);
        if (contact == null) return null;
        double adjust = contact.point().y-moved.minY;
        if (surface.intersects(moved.move(0,adjust,0).deflate(1e-5))) return null;
        return feet.add(0,adjust,0);
    }
}
