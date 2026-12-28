package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormSpatial;
import io.github.resetsai.witherstorm.flex.motion.StormSpatialOpening;
import java.util.ArrayList;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.joml.Vector3d;

/** One authorized creative edit. Physical identity stays in body_v1, drops are never manufactured. */
final class StormWindowEditor {
    private StormWindowEditor() {}

    private static AABB bounds(StormFrame frame,BlockPos origin,BlockPos at) {
        var min=new Vector3d(Double.POSITIVE_INFINITY);
        var max=new Vector3d(Double.NEGATIVE_INFINITY);
        var rig=frame.rig();
        for (int i=0;i<8;i++) {
            int x=at.getX()+(i&1),y=at.getY()+(i>>1&1),z=at.getZ()+(i>>2);
            var p=frame.project(rig.corner(x,y,z),new Vector3d(x,y,z));
            min.min(p);
            max.max(p);
        }
        return new AABB(min.x,min.y,min.z,max.x,max.y,max.z).move(origin);
    }

    private static boolean free(ServerLevel world,AABB region) {
        return world.getEntities((Entity)null,region,e->!e.isSpectator() && e.blocksBuilding).isEmpty();
    }

    private static Direction check(ServerPlayer player,ServerLevel body,LevelChunk chunk,StormFrame frame,
                                   BlockPos origin,BlockPos at,BlockState expected,StormSpatialOpening opening,
                                   boolean patch,boolean placed,ItemStack held,BooleanSupplier live) {
        var world=player.serverLevel();
        require(live.getAsBoolean() && body.getServer().isSameThread() && body.getServer().overworld()==world
                && body.getServer().getLevel(StormGenerator.KEY)==body && !body.noSave && !world.noSave
                && body.getServer().getPlayerList().getPlayer(player.getUUID())==player && !player.hasDisconnected()
                && player.isCreative() && player.isAlive() && player.hasPermissions(2) && player.mayBuild()
                && body.getChunkSource().getChunkNow(at.getX()>>4,at.getZ()>>4)==chunk
                && body.getWorldBorder().isWithinBounds(at) && body.mayInteract(player,at)
                && !player.blockActionRestricted(body,at,player.gameMode.getGameModeForPlayer())
                && !body.captureBlockSnapshots && !body.restoringBlockSnapshots && body.capturedBlockSnapshots.isEmpty(),
                "原稿维度或权限已改变");
        require((expected.is(Blocks.RED_CONCRETE) || expected.is(Blocks.SEA_LANTERN))
                && player.getMainHandItem()==held && (patch?!held.isEmpty() && held.is(expected.getBlock().asItem())
                        && held.isComponentsPatchEmpty():held.isEmpty()),"挖取需要主手为空，放回需要主手持有相同原版方块");
        var volume=frame.rig().design().volume();
        var palette=StormGenerator.states(volume);
        for (var p:BlockPos.betweenClosed(at.offset(-2,-2,-2),at.offset(2,2,2))) {
            var state=chunk.getBlockState(p);
            var raw=palette[volume.stateAt(p.getX(),p.getY(),p.getZ())];
            boolean empty=p.equals(at) && patch && !placed;
            require(state==(empty?Blocks.AIR.defaultBlockState():raw) && !state.hasBlockEntity()
                    && !chunk.getBlockEntities().containsKey(p),"原稿方块、设备或周边发生变化");
        }
        var offset=Vec3.atLowerCornerOf(origin);
        var eye=player.getEyePosition();
        var end=eye.add(player.getViewVector(1).scale(Math.min(6,player.blockInteractionRange())));
        var result=StormSpatial.ray(frame,new Vector3d(eye.x-offset.x,eye.y-offset.y,eye.z-offset.z),
                new Vector3d(end.x-offset.x,end.y-offset.y,end.z-offset.z),opening);
        var hit=result.hit();
        require(hit!=null && !hit.inside() && hit.axis()>=0,"没有触及原稿表面或姿态不确定");
        var face=Direction.fromAxisAndDirection(Direction.Axis.values()[hit.axis()],
                hit.sign()>0?Direction.AxisDirection.POSITIVE:Direction.AxisDirection.NEGATIVE);
        var selected=new BlockPos(hit.x(),hit.y(),hit.z());
        require((patch?selected.relative(face):selected).equals(at),"请直接瞄准授权格或空洞内壁");
        var point=offset.add(hit.point().x(),hit.point().y(),hit.point().z());
        var path=new AABB(eye,point).inflate(1.01);
        var contact=BlockPos.containing(point);
        require(world.hasChunksAt(BlockPos.containing(path.minX,path.minY,path.minZ),
                        BlockPos.containing(path.maxX,path.maxY,path.maxZ))
                && world.getWorldBorder().isWithinBounds(contact) && world.mayInteract(player,contact)
                && Aim.clear(player,eye,point,true),"世界遮挡或无操作权限");
        if (patch) {
            var projection=bounds(frame,origin,at);
            require(world.hasChunksAt(BlockPos.containing(projection.minX,projection.minY,projection.minZ),
                            BlockPos.containing(projection.maxX,projection.maxY,projection.maxZ))
                    && world.noCollision(projection) && free(world,projection) && free(body,new AABB(at)),
                    "真实格或运动表面被占用");
        }
        return face;
    }

    static void edit(ServerPlayer player,ServerLevel body,LevelChunk chunk,StormFrame frame,BlockPos origin,
                     BlockPos at,BlockState expected,StormSpatialOpening opening,boolean patch,BooleanSupplier live) {
        var held=player.getMainHandItem();
        int count=held.getCount();
        var side=check(player,body,chunk,frame,origin,at,expected,opening,patch,false,held,live);
        if (!patch) {
            require(!NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(body,at,expected,player)).isCanceled(),
                    "原稿挖掘被取消");
            check(player,body,chunk,frame,origin,at,expected,opening,false,false,held,live);
            require(body.setBlock(at,Blocks.AIR.defaultBlockState(),Block.UPDATE_ALL|Block.UPDATE_SUPPRESS_DROPS)
                    && chunk.getBlockState(at).is(Blocks.AIR),"未确认挖取");
            return;
        }

        var changes=new ArrayList<BlockSnapshot>(1);
        boolean accepted=false;
        try {
            body.captureBlockSnapshots=true;
            try {
                require(body.setBlock(at,expected,Block.UPDATE_ALL),"原稿放置失败");
            } finally {
                body.captureBlockSnapshots=false;
                changes.addAll(body.capturedBlockSnapshots);
                body.capturedBlockSnapshots.clear();
            }
            require(changes.size()==1 && changes.getFirst().getPos().equals(at)
                    && !EventHooks.onBlockPlace(player,changes.getFirst(),side),"原稿放置被取消");
            require(check(player,body,chunk,frame,origin,at,expected,opening,true,true,held,live)==side
                    && held.getCount()==count,"放置时手持物或朝向改变");
            accepted=true;
        } finally {
            if (!accepted && body.getChunkSource().getChunkNow(at.getX()>>4,at.getZ()>>4)==chunk
                    && chunk.getBlockState(at)==expected && !chunk.getBlockEntities().containsKey(at)) {
                body.restoringBlockSnapshots=true;
                try {
                    body.setBlock(at,Blocks.AIR.defaultBlockState(),
                            Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE|Block.UPDATE_SUPPRESS_DROPS);
                } finally { body.restoringBlockSnapshots=false; }
            }
        }
        var previous=changes.getFirst().getState();
        expected.getBlock().setPlacedBy(body,at,expected,player,held);
        expected.onPlace(body,at,previous,false);
        body.markAndNotifyBlock(at,chunk,previous,expected,Block.UPDATE_ALL,512);
        require(chunk.getBlockState(at)==expected,"未确认放回");
    }
}
