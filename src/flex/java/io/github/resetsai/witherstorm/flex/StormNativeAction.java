package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.mixin.FurnaceData;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.BlastFurnaceMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.DispenserMenu;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.inventory.HopperMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.SmokerMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.BlastFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.entity.SmokerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.level.BlockEvent;

/** Main-world reach and mutation authority are rechecked on the actual native cell.
 * A menu holds the actual BE instance only. No global range overrides, stored inventories or shell drops. */
final class StormNativeAction {
    private final ServerPlayer p;
    private final ServerLevel world,body;
    private final StormSupport s;
    private final StormSupport candidate;
    private final StormSupport.Source source;
    private final StormNativePress request;
    private final ItemStack stack;
    private final int count;
    private final BlockPos at;
    private final BlockState placedState;
    private final LevelChunk chunk;
    private final LevelChunk[] snapshot;
    private final Vec3 center;
    private final AABB footprint;

    private StormNativeAction(ServerPlayer p,StormNativePress request,StormSupport s,StormSupport.Source source,boolean placing) {
        this.p=p;
        this.request=request;
        this.s=s;
        this.source=source;
        world=p.serverLevel();
        body=source.body;
        stack=p.getMainHandItem();
        count=stack.getCount();
        at=placing?request.cell().relative(request.face()):request.cell();
        require(s.includes(at),"越过已验证的原稿边界");
        snapshot=source.chunks.clone();
        chunk=body.getChunkSource().getChunkNow(at.getX()>>4,at.getZ()>>4);
        require(chunk!=null,"真实材料未驻留");
        placedState=placing?resolvePlacement():null;
        candidate=placing?extended():s;
        center=mid(candidate,at);
        var bounds=new AABB(center,center);
        for(int i=0;i<8;i++) bounds=bounds.minmax(new AABB(candidate.corner(at,i),candidate.corner(at,i)));
        footprint=bounds;
    }

    private static Vec3 mid(StormSupport s,BlockPos at) {
        return s.corner(at,0).lerp(s.corner(at,7),.5);
    }

    private BlockState resolvePlacement() {
        require(stack.getItem() instanceof BlockItem,"非方块物品无法放置");
        var blockItem=(BlockItem)stack.getItem();
        var cell=request.cell();
        var origin=s.corner(cell,0);
        var x=s.corner(cell,1).subtract(origin);
        var y=s.corner(cell,2).subtract(origin);
        var z=s.corner(cell,4).subtract(origin);
        var hit=new BlockHitResult(Vec3.atCenterOf(cell),request.face(),cell,false);
        var ctx=new LocalPlacement(p,body,InteractionHand.MAIN_HAND,hit,x,y,z);
        var state=blockItem.getBlock().getStateForPlacement(ctx);
        require(state!=null && StormFixtures.supported(state),"目标放置状态不受支持或在黑名单中");
        return state;
    }

    static final int MAX_MULTI_CELLS=8;

    private static AABB cellFootprint(StormSupport sup,BlockPos pos) {
        var mid=mid(sup,pos);
        var bounds=new AABB(mid,mid);
        for(int i=0;i<8;i++) bounds=bounds.minmax(new AABB(sup.corner(pos,i),sup.corner(pos,i)));
        return bounds;
    }

    private static boolean chestPairUpgrade(BlockState before,BlockState after) {
        return before!=null && after!=null && before.is(Blocks.CHEST) && after.is(Blocks.CHEST)
                && before.getValue(ChestBlock.TYPE)==ChestType.SINGLE
                && after.getValue(ChestBlock.TYPE)!=ChestType.SINGLE
                && before.getValue(ChestBlock.FACING)==after.getValue(ChestBlock.FACING)
                && after.getFluidState().isEmpty();
    }

    static StormSupport extendAll(StormSupport baseSupport,Map<BlockPos,BlockState> additions) {
        require(additions!=null && !additions.isEmpty() && additions.size()<=MAX_MULTI_CELLS,"放置格数量超限");
        var old=baseSupport.cells();
        int mergedSize=old.parts.size();
        for (var e:additions.entrySet()) {
            var pos=e.getKey();
            var st=e.getValue();
            var existing=old.parts.get(pos);
            if (existing!=null) {
                require(baseSupport.includes(pos) && chestPairUpgrade(existing.state(),st)
                        && StormFixtures.supported(st),"只允许升级现有单箱为配对双箱");
            } else {
                mergedSize++;
                require(baseSupport.includes(pos) && baseSupport.state(pos)==0 && baseSupport.realState(pos).is(Blocks.AIR)
                        && old.base.volume().stateAt(pos.getX(),pos.getY(),pos.getZ())==0
                        && StormFixtures.supported(st),"只允许在原稿外侧的空格中放置");
            }
        }
        require(mergedSize<=StormFixtures.LIMIT,"原格附着物数量超限");
        long[] entries=new long[mergedSize];
        int i=0;
        for (var e:old.parts.entrySet()) {
            if (additions.containsKey(e.getKey())) continue;
            entries[i++]=StormFixtures.encode(e.getKey(),e.getValue().state(),old.grid);
        }
        for (var e:additions.entrySet()) entries[i++]=StormFixtures.encode(e.getKey(),e.getValue(),old.grid);
        var expanded=StormFixtures.read(old.base,entries,old.site);
        require(expanded!=null,"放置格的运动分组不明确或双箱未配对");
        var next=new StormSupport(baseSupport.id(),baseSupport.tick(),baseSupport.revision(),
                baseSupport.origin(),baseSupport.frame(),expanded,baseSupport.epoch(),baseSupport.mode());
        var cells=StormFloor.material(next);
        require(cells!=null,"放置后跨运动分组或含超格碰撞箱");
        var chart=new StormChart(next,cells);
        require(chart.positive(cells,chart),"放置后原格形状倒置");
        return next;
    }

    private StormSupport extended() {
        if (placedState.is(Blocks.CHEST) && placedState.getValue(ChestBlock.TYPE)!=ChestType.SINGLE) {
            var mate=StormStorage.partner(at,placedState);
            require(mate!=null && s.includes(mate),"双箱伴生格越界");
            var mateOld=s.realState(mate);
            var mateNew=mateOld.is(Blocks.CHEST)
                    ? mateOld.setValue(ChestBlock.TYPE,placedState.getValue(ChestBlock.TYPE).getOpposite()) : null;
            require(chestPairUpgrade(mateOld,mateNew),"双箱伴生格状态无效");
            return extendAll(s,Map.of(at,placedState,mate,mateNew));
        }
        return extendAll(s,Map.of(at,placedState));
    }

    static boolean shouldTryUse(StormSupport s,BlockPos cell,int hand,boolean sneaking) {
        if (hand==StormNativePress.BREAK) return false;
        if (hand==0 || hand==StormNativePress.USE) return true;
        return hand>0 && !sneaking && s.state(cell)>=256 && StormFixtures.supported(s.realState(cell));
    }

    static void handle(ServerPlayer player,StormNativePress request) {
        var world=player.serverLevel();
        if (!world.getServer().isSameThread() || player.isPassenger() || player.isSpectator()
                || player.containerMenu!=player.inventoryMenu || !player.isCreative() || !player.hasPermissions(2)
                || request.hand()<StormNativePress.USE
                || request.hand()>=0 && StormNativePress.held(player.getMainHandItem())!=request.hand()) return;
        var s=StormSupport.at(player);
        if (!request.matches(s)) return;
        var source=StormSupport.nativeSource(world,s);
        if (source==null) return;
        try {
            if (request.hand()==StormNativePress.BREAK) {
                new StormNativeAction(player,request,s,source,false).destroy();
            } else if (request.hand()==0 || request.hand()==StormNativePress.USE) {
                new StormNativeAction(player,request,s,source,false).open();
            } else {
                if (shouldTryUse(s,request.cell(),request.hand(),player.isSecondaryUseActive())
                        && new StormNativeAction(player,request,s,source,false).open()) return;
                new StormNativeAction(player,request,s,source,true).place();
            }
        } catch (IllegalArgumentException | IllegalStateException denied) {
            LogUtils.getLogger().debug("STORM_NATIVE_DENY cell={} reason={}",request.cell(),denied.getMessage());
        }
    }

    private boolean authorizedAt(BlockPos target,LevelChunk targetChunk,Vec3 point) {
        var contact=BlockPos.containing(point);
        return p.serverLevel()==world && world==world.getServer().overworld() && !p.hasDisconnected()
                && world.getServer().getPlayerList().getPlayer(p.getUUID())==p
                && body==world.getServer().getLevel(StormGenerator.KEY) && !p.isRemoved() && p.isAlive()
                && p.isCreative() && p.hasPermissions(2) && p.mayBuild() && !p.isPassenger()
                && !world.noSave && !body.noSave && !body.captureBlockSnapshots && !body.restoringBlockSnapshots
                && body.capturedBlockSnapshots.isEmpty() && body.getWorldBorder().isWithinBounds(target)
                && world.isInWorldBounds(contact) && world.getWorldBorder().isWithinBounds(contact)
                && world.getChunkSource().getChunkNow(contact.getX()>>4,contact.getZ()>>4)!=null
                && body.getChunkSource().getChunkNow(target.getX()>>4,target.getZ()>>4)==targetChunk
                && world.mayInteract(p,contact) && body.mayInteract(p,target)
                && !p.blockActionRestricted(body,target,p.gameMode.getGameModeForPlayer());
    }

    private boolean authorized(Vec3 point) {
        return authorizedAt(at,chunk,point);
    }

    private boolean allowsAt(VolumeActionEvent.Operation operation,BlockPos target,Vec3 point) {
        return !NeoForge.EVENT_BUS.post(new VolumeActionEvent(operation,s.id(),p,body,target,point)).isCanceled();
    }

    private boolean allows(VolumeActionEvent.Operation operation,Vec3 point) {
        return allowsAt(operation,at,point);
    }

    private boolean valid(boolean placed) {
        if (!authorized(center) || p.getMainHandItem()!=stack || stack.getCount()!=count
                || request.hand()>=0 && StormNativePress.held(stack)!=request.hand() || p.containerMenu!=p.inventoryMenu
                || StormSupport.nativeSource(world,s)!=source || !placed && StormSupport.at(p)!=s)
            return false;
        var hit=StormNativeAim.pick(p,s);
        return hit!=null && hit.pos().equals(request.cell()) && hit.face()==request.face()
                && world.mayInteract(p,BlockPos.containing(hit.world()));
    }

    private static boolean free(ServerLevel world,AABB region) {
        return world.getEntities((Entity)null,region,e->!e.isSpectator() && e.blocksBuilding).isEmpty();
    }

    private boolean availableAt(BlockPos target,BlockState st,AABB box) {
        return availableAt(target,st,box,false);
    }

    private boolean availableAt(BlockPos target,BlockState st,AABB box,boolean preMerge) {
        if (!(preMerge ? StormStorage.canPlace(body,target,st) : StormStorage.isolated(body,target,st))) return false;
        var path=box.inflate(1);
        if (!world.hasChunksAt(BlockPos.containing(path.minX,path.minY,path.minZ),
                BlockPos.containing(path.maxX,path.maxY,path.maxZ))
                || !world.getWorldBorder().isWithinBounds(box) || !free(body,new AABB(target))
                || !free(world,box) || !world.noCollision(box)) return false;
        var rig=FlexRig.find(world);
        if (rig!=null && (rig.projected()==null || rig.projected().bounds.intersects(box))) return false;
        var local=box.deflate(1.e-6).move(Vec3.atLowerCornerOf(s.origin()).scale(-1));
        return io.github.resetsai.witherstorm.flex.motion.StormSpatial.box(s.frame(),
                new org.joml.Vector3d(local.minX,local.minY,local.minZ),
                new org.joml.Vector3d(local.maxX,local.maxY,local.maxZ)).clear();
    }

    private boolean available() {
        return availableAt(at,placedState,footprint,true);
    }

    private boolean unchangedAll(Map<BlockPos,BlockState> expected) {
        var chunks=snapshot;
        for (var c:chunks) if (c==null || body.getChunkSource().getChunkNow(c.getPos().x,c.getPos().z)!=c) return false;
        var halo=source.halo;
        for(var pos:BlockPos.betweenClosed(s.min(),s.max())) {
            int x=pos.getX()>>4,z=pos.getZ()>>4;
            int index=x-(halo.x0()>>4)+source.countX*(z-(halo.z0()>>4));
            var c=chunks[index];
            var want=expected.get(pos);
            if (c==null || c.getBlockState(pos)!=(want!=null?want:s.realState(pos))) return false;
        }
        return true;
    }

    private boolean unchanged(BlockState requested) {
        return unchangedAll(Map.of(at,requested));
    }

    static boolean breakable(Level body,BlockPos at,BlockState state,Player player,ItemStack tool) {
        return !state.isAir() && state.getFluidState().isEmpty() && state.getDestroySpeed(body,at)>=0
                && (tool.isEmpty() || tool.getItem().canAttackBlock(state,body,at,player));
    }

    private BlockState[] snapshotNeighbors() {
        var dirs=Direction.values();
        var before=new BlockState[dirs.length];
        for (int i=0;i<dirs.length;i++) {
            var np=at.relative(dirs[i]);
            var nc=body.getChunkSource().getChunkNow(np.getX()>>4,np.getZ()>>4);
            if (nc!=null) before[i]=nc.getBlockState(np);
        }
        return before;
    }

    private void invalidateChangedNeighbors(BlockState[] before) {
        var dirs=Direction.values();
        for (int i=0;i<dirs.length;i++) {
            if (before[i]==null) continue;
            var np=at.relative(dirs[i]);
            var nc=body.getChunkSource().getChunkNow(np.getX()>>4,np.getZ()>>4);
            if (nc!=null && nc.getBlockState(np)!=before[i]) StormSupport.invalidate(body,np);
        }
    }

    private void destroy() {
        var state=s.realState(at);
        require(breakable(body,at,state,p,stack) && valid(false)
                && allows(VolumeActionEvent.Operation.BREAK,center) && valid(false)
                && chunk.getBlockState(at)==state,"无法验证原格破坏权限");
        if (NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(body,at,state,p)).isCanceled()
                || !valid(false) || chunk.getBlockState(at)!=state)
            throw new IllegalStateException("原格破坏被取消或目标已改变");
        var neighborBefore=snapshotNeighbors();
        var nearby=new AABB(at).inflate(2);
        var existing=body.getEntities((Entity)null,nearby,e->e instanceof ItemEntity || e instanceof ExperienceOrb);
        var scars=StormScars.get(body);
        var assimilatedCargo=scars.damageStore().assimilated(at);
        var block=state.getBlock();
        var removed=block.playerWillDestroy(body,at,state,p);
        require(removed.onDestroyedByPlayer(body,at,p,false,chunk.getFluidState(at)),"真实原格破坏被拒绝");
        block.destroy(body,at,removed);
        for (var drop:body.getEntities((Entity)null,nearby,e->e instanceof ItemEntity || e instanceof ExperienceOrb)) {
            if (existing.contains(drop)) continue;
            drop.changeDimension(new DimensionTransition(world,center,drop.getDeltaMovement().scale(.5),
                    drop.getYRot(),drop.getXRot(),DimensionTransition.DO_NOTHING));
        }
        require(chunk.getBlockState(at).isAir(),"真实原格未清空");
        if (assimilatedCargo!=null) {
            scars.damageStore().removeAssimilated(at);
            BodyTissueHarvest.emitOverworldDrop(world,body,at,center,p,stack,assimilatedCargo);
        }
        StormSupport.invalidate(body,at);
        invalidateChangedNeighbors(neighborBefore);
        LogUtils.getLogger().info("STORM_NATIVE_BREAK t={} pos={} state={}",s.tick(),at.toShortString(),state);
    }

    private void place() {
        var state=placedState;
        require(valid(false) && available() && allows(VolumeActionEvent.Operation.PLACE,center)
                && valid(false) && available() && unchanged(Blocks.AIR.defaultBlockState())
                && !chunk.getBlockEntities().containsKey(at) && state.canSurvive(body,at),
                "无法验证原格或落格权限");
        var changes=new ArrayList<BlockSnapshot>(2);
        var byPos=new LinkedHashMap<BlockPos,BlockSnapshot>();
        var liveStates=new LinkedHashMap<BlockPos,BlockState>();
        var chunksByPos=new LinkedHashMap<BlockPos,LevelChunk>();
        var createdBEs=new LinkedHashMap<BlockPos,BlockEntity>();
        var emptyTags=new LinkedHashMap<BlockPos,CompoundTag>();
        var upgradedPartner=new LinkedHashMap<BlockPos,BlockState>();
        var preExistingPartnerBEs=new LinkedHashMap<BlockPos,BlockEntity>();
        boolean accepted=false;
        try {
            body.captureBlockSnapshots=true;
            try {
                require(body.setBlock(at,state,Block.UPDATE_ALL),"真实原格写入被拒绝");
                if (state.is(Blocks.CHEST) && state.getValue(ChestBlock.TYPE)!=ChestType.SINGLE) {
                    var mate=StormStorage.partner(at,state);
                    if (mate!=null) {
                        var mateChunk=body.getChunkSource().getChunkNow(mate.getX()>>4,mate.getZ()>>4);
                        require(mateChunk!=null,"双箱伴生格未驻留");
                        var mateOld=mateChunk.getBlockState(mate);
                        var mateNew=mateOld.is(Blocks.CHEST)
                                ? mateOld.setValue(ChestBlock.TYPE,state.getValue(ChestBlock.TYPE).getOpposite()) : null;
                        if (chestPairUpgrade(mateOld,mateNew)) {
                            var mateBe=mateChunk.getBlockEntities().get(mate);
                            if (mateBe!=null) preExistingPartnerBEs.put(mate.immutable(),mateBe);
                            require(body.setBlock(mate,mateNew,Block.UPDATE_ALL),"双箱伴生格写入被拒绝");
                        }
                    }
                }
                state.getBlock().setPlacedBy(body,at,state,p,stack);
            } finally {
                body.captureBlockSnapshots=false;
                changes.addAll(body.capturedBlockSnapshots);
                body.capturedBlockSnapshots.clear();
                for (var snap:changes) byPos.putIfAbsent(snap.getPos().immutable(),snap);
            }
            require(!byPos.isEmpty() && byPos.size()<=MAX_MULTI_CELLS && byPos.containsKey(at),
                    "放置快照数量超限或缺少主格");
            for (var entry:byPos.entrySet()) {
                var pos=entry.getKey();
                var snap=entry.getValue();
                var c=body.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
                require(c!=null,"伴生格未驻留");
                var live=c.getBlockState(pos);
                var created=c.getBlockEntities().get(pos);
                if (!pos.equals(at) && chestPairUpgrade(snap.getState(),live)) {
                    require(StormFixtures.supported(live) && live.canSurvive(body,pos),"双箱伴生格状态不受支持");
                    require(created instanceof ChestBlockEntity b && StormStorage.matches(live,b)
                            && (!(b instanceof RandomizableContainerBlockEntity r) || r.getLootTable()==null),
                            "双箱伴生存储块未就绪");
                    upgradedPartner.put(pos,snap.getState());
                } else {
                    require(snap.getState().is(Blocks.AIR) && StormFixtures.supported(live)
                            && live.canSurvive(body,pos),"伴生格状态不受支持或无法存活");
                    if (StormStorage.accepts(live)) {
                        require(created instanceof BaseContainerBlockEntity b && StormStorage.matches(live,b)
                                && (!(b instanceof RandomizableContainerBlockEntity r) || r.getLootTable()==null)
                                && b.isEmpty(),"原格存储块未就绪");
                        emptyTags.put(pos,created.saveWithFullMetadata(body.registryAccess()));
                    } else if (live.hasBlockEntity()) {
                        require(created!=null && !created.isRemoved() && created.getLevel()==body
                                && created.getBlockPos().equals(pos) && created.getBlockState()==live
                                && (!(created instanceof Container box) || box.isEmpty()),"原格方块实体未就绪");
                        emptyTags.put(pos,created.saveWithFullMetadata(body.registryAccess()));
                    } else require(created==null,"未知方块实体");
                }
                liveStates.put(pos,live);
                chunksByPos.put(pos,c);
                createdBEs.put(pos,created);
            }
            var multiSup=byPos.size()==1 && liveStates.get(at)==placedState ? candidate : extendAll(s,liveStates);
            var boxes=new LinkedHashMap<BlockPos,AABB>();
            for (var pos:byPos.keySet()) boxes.put(pos,cellFootprint(multiSup,pos));
            for (var pos:byPos.keySet()) if (!pos.equals(at)) {
                var pt=mid(multiSup,pos);
                require(authorizedAt(pos,chunksByPos.get(pos),pt)
                        && (upgradedPartner.containsKey(pos) || availableAt(pos,liveStates.get(pos),boxes.get(pos)))
                        && allowsAt(VolumeActionEvent.Operation.PLACE,pos,pt),
                        "伴生格权限、碰撞或空间校验未通过");
            }
            if (byPos.size()==1)
                require(!EventHooks.onBlockPlace(p,byPos.get(at),request.face()),"原格放置被取消");
            else
                require(!EventHooks.onMultiBlockPlace(p,List.copyOf(byPos.values()),request.face()),
                        "原格多格放置被取消");
            require(valid(true) && unchangedAll(liveStates),"回调改变了权限或目标状态");
            for (var pos:byPos.keySet()) {
                var be=createdBEs.get(pos);
                var c=chunksByPos.get(pos);
                if (upgradedPartner.containsKey(pos)) {
                    require(be==c.getBlockEntities().get(pos) && be!=null && !be.isRemoved(),
                            "回调改变了双箱伴生实体");
                } else {
                    require(availableAt(pos,liveStates.get(pos),boxes.get(pos))
                            && be==c.getBlockEntities().get(pos)
                            && (be==null || !be.isRemoved()
                            && emptyTags.get(pos).equals(be.saveWithFullMetadata(body.registryAccess()))),
                            "回调改变了目标内容物或空间");
                }
            }
            accepted=true;
        } finally {
            if (!accepted) {
                rollbackSnapshots(body,byPos,liveStates,chunksByPos,createdBEs,emptyTags,
                        upgradedPartner,preExistingPartnerBEs);
            }
        }
        for (var entry:byPos.entrySet()) {
            var pos=entry.getKey();
            var prev=entry.getValue().getState();
            var live=liveStates.get(pos);
            var c=chunksByPos.get(pos);
            live.onPlace(body,pos,prev,false);
            body.markAndNotifyBlock(pos,c,prev,live,Block.UPDATE_ALL,512);
            require(c.getBlockState(pos)==live && createdBEs.get(pos)==c.getBlockEntities().get(pos),
                    "真实落格未确认");
            StormSupport.invalidate(body,pos);
        }
        LogUtils.getLogger().info("STORM_NATIVE_PLACE t={} pos={} cells={} state={}",
                s.tick(),at.toShortString(),byPos.size(),liveStates.get(at));
    }

    static void rollbackSnapshots(ServerLevel body,
                                  Map<BlockPos,BlockSnapshot> byPos,
                                  Map<BlockPos,BlockState> liveStates,
                                  Map<BlockPos,LevelChunk> chunksByPos,
                                  Map<BlockPos,BlockEntity> createdBEs,
                                  Map<BlockPos,CompoundTag> emptyTags,
                                  Map<BlockPos,BlockState> upgradedPartner,
                                  Map<BlockPos,BlockEntity> preExistingPartnerBEs) {
        var keys=new ArrayList<>(byPos.keySet());
        body.restoringBlockSnapshots=true;
        try {
            for (int i=keys.size()-1;i>=0;i--) {
                var pos=keys.get(i);
                var snap=byPos.get(pos);
                var prevState=snap!=null?snap.getState():null;
                var c=chunksByPos.get(pos);
                if (c==null) c=body.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
                if (c==null) continue;
                var live=liveStates.get(pos);
                var be=createdBEs.get(pos);
                if (live!=null && c.getBlockState(pos)!=live) continue;
                if (upgradedPartner.containsKey(pos)) {
                    if (be!=null && c.getBlockEntities().get(pos)!=be) continue;
                    body.setBlock(pos,upgradedPartner.get(pos),
                            Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE|Block.UPDATE_SUPPRESS_DROPS);
                    continue;
                }
                if (prevState!=null && !prevState.isAir()) {
                    // 绝不对原本非 AIR 的已有方块（例如提前失败尚未登记 upgradedPartner 的伴生单箱）写入 AIR。
                    var expectedBe=be!=null?be:preExistingPartnerBEs.get(pos);
                    if (expectedBe!=null && c.getBlockEntities().get(pos)!=expectedBe) continue;
                    if (c.getBlockState(pos)!=prevState)
                        body.setBlock(pos,prevState,
                                Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE|Block.UPDATE_SUPPRESS_DROPS);
                    continue;
                }
                var empty=emptyTags.get(pos);
                if (be!=null && (c.getBlockEntities().get(pos)!=be || empty==null
                        || !empty.equals(be.saveWithFullMetadata(body.registryAccess())))) continue;
                if (be==null && c.getBlockEntities().get(pos)!=null) {
                    var currentBe=c.getBlockEntities().get(pos);
                    if (currentBe instanceof Container box && !box.isEmpty()) continue;
                }
                body.setBlock(pos,Blocks.AIR.defaultBlockState(),
                        Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE|Block.UPDATE_SUPPRESS_DROPS);
            }
        } finally { body.restoringBlockSnapshots=false; }
    }

    private static boolean bound(ServerLevel body,LevelChunk chunk,BlockPos at,BaseContainerBlockEntity box) {
        return !box.isRemoved() && box.getLevel()==body && box.getBlockPos().equals(at)
                && chunk.getBlockEntities().get(at)==box && StormStorage.matches(chunk.getBlockState(at),box)
                && StormStorage.isolated(body,at,chunk.getBlockState(at))
                && chunk.getBlockState(at)==box.getBlockState()
                && (!(box instanceof RandomizableContainerBlockEntity r) || r.getLootTable()==null);
    }

    private boolean bound(BaseContainerBlockEntity box) {
        return bound(body,chunk,at,box);
    }

    static boolean matchesTarget(StormSupport opened,StormSupport current,StormSupport.Source currentSource,
                                 ServerLevel body,LevelChunk chunk,BlockPos at,
                                 BaseContainerBlockEntity box,boolean flipped) {
        return current!=null && currentSource!=null && currentSource.body==body
                && current.id().equals(opened.id()) && current.epoch()==opened.epoch()
                && current.mode()==opened.mode() && current.origin().equals(opened.origin())
                && current.includes(at) && StormStorage.accepts(current.realState(at))
                && bound(body,chunk,at,box)
                && (flipped || current.realState(at)==box.getBlockState());
    }

    // Opening a vanilla barrel flips OPEN synchronously, invalidating the
    // chart before the next accepted frame. Only bridge that one mutation
    // after rereading the identical loaded chunks and all neighbouring states.
    private boolean justOpened(BaseContainerBlockEntity box) {
        return s.realState(at).is(Blocks.BARREL) && source.accepted==null && source.dirty && StormSupport.nativeSource(world,s)==source
                && world.getGameTime()-s.tick()<=1 && bound(box)
                && box.getBlockState()==s.realState(at).setValue(BarrelBlock.OPEN,true)
                && unchanged(box.getBlockState());
    }

    private boolean visible(Player user,BaseContainerBlockEntity box) {
        if (user!=p) return false;
        var current=StormSupport.at(p);
        boolean flipped=current==null && justOpened(box);
        if (flipped) current=s;
        if (!matchesTarget(s,current,StormSupport.nativeSource(world,current),body,chunk,at,box,flipped)) return false;
        var point=mid(current,at);
        if (!authorized(point) || !allows(VolumeActionEvent.Operation.KEEP_OPEN,point)
                || !authorized(point) || !bound(box) || !box.canOpen(p)
                || (flipped ? !justOpened(box) : StormSupport.at(p)!=current)) return false;
        var hit=StormNativeAim.pick(p,current,point,Math.min(7,p.blockInteractionRange()+1));
        return hit!=null && hit.pos().equals(at);
    }

    private boolean visibleBlock(Player user,BlockState expectedState,BlockEntity expectedEntity) {
        if (user!=p) return false;
        var current=StormSupport.at(p);
        var currentSource=StormSupport.nativeSource(world,current);
        if (current==null || currentSource==null || currentSource.body!=body
                || !current.id().equals(s.id()) || current.epoch()!=s.epoch()
                || current.mode()!=s.mode() || !current.origin().equals(s.origin())
                || !current.includes(at) || !current.realState(at).is(expectedState.getBlock()))
            return false;
        var point=mid(current,at);
        if (!authorized(point)
                || !chunk.getBlockState(at).is(expectedState.getBlock())
                || expectedEntity!=null && (expectedEntity.isRemoved() || chunk.getBlockEntities().get(at)!=expectedEntity)
                || !allows(VolumeActionEvent.Operation.KEEP_OPEN,point)
                || !authorized(point) || !chunk.getBlockState(at).is(expectedState.getBlock())
                || expectedEntity!=null && (expectedEntity.isRemoved() || chunk.getBlockEntities().get(at)!=expectedEntity)
                || StormSupport.at(p)!=current) return false;
        var hit=StormNativeAim.pick(p,current,point,Math.min(7,p.blockInteractionRange()+1));
        return hit!=null && hit.pos().equals(at);
    }

    private boolean visiblePair(Player viewer,ChestBlockEntity first,BlockPos mate,
                                LevelChunk mateChunk,ChestBlockEntity second) {
        if (!visible(viewer,first)) return false;
        var current=StormSupport.at(p);
        if (current==null || !current.includes(mate)) return false;
        var matePoint=mid(current,mate);
        return authorizedAt(mate,mateChunk,matePoint)
                && allowsAt(VolumeActionEvent.Operation.KEEP_OPEN,mate,matePoint)
                && authorizedAt(mate,mateChunk,matePoint)
                && bound(body,mateChunk,mate,second)
                && second.canOpen(p)
                && StormSupport.at(p)==current;
    }

    private boolean stillValidStorage(Player viewer,BaseContainerBlockEntity box) {
        boolean allowed=visible(viewer,box);
        if (!allowed) LogUtils.getLogger().debug("STORM_NATIVE_CLOSE t={} box={} frame={}",
                world.getGameTime(),bound(box),StormSupport.at(p)!=null);
        return allowed;
    }

    private AbstractContainerMenu storageMenu(int id,Inventory inventory,BaseContainerBlockEntity box) {
        if (box instanceof HopperBlockEntity) return new HopperMenu(id,inventory,box) {
            @Override public boolean stillValid(Player viewer) { return stillValidStorage(viewer,box); }
        };
        if (box instanceof DispenserBlockEntity) return new DispenserMenu(id,inventory,box) {
            @Override public boolean stillValid(Player viewer) { return stillValidStorage(viewer,box); }
        };
        if (box instanceof FurnaceBlockEntity)
            return new FurnaceMenu(id,inventory,box,((FurnaceData)box).witherstorm$furnaceData()) {
                @Override public boolean stillValid(Player viewer) { return stillValidStorage(viewer,box); }
            };
        if (box instanceof BlastFurnaceBlockEntity)
            return new BlastFurnaceMenu(id,inventory,box,((FurnaceData)box).witherstorm$furnaceData()) {
                @Override public boolean stillValid(Player viewer) { return stillValidStorage(viewer,box); }
            };
        if (box instanceof SmokerBlockEntity)
            return new SmokerMenu(id,inventory,box,((FurnaceData)box).witherstorm$furnaceData()) {
                @Override public boolean stillValid(Player viewer) { return stillValidStorage(viewer,box); }
            };
        return new ChestMenu(MenuType.GENERIC_9x3,id,inventory,box,3) {
            @Override public boolean stillValid(Player viewer) { return stillValidStorage(viewer,box); }
        };
    }

    private boolean open() {
        var state=s.realState(at);
        if (!StormStorage.accepts(state)) {
            require(StormFixtures.supported(state) && valid(false) && chunk.getBlockState(at)==state
                    && allows(VolumeActionEvent.Operation.USE,center) && valid(false),"不能交互目标原格");
            final BlockEntity be=state.hasBlockEntity()?chunk.getBlockEntities().get(at):null;
            if (state.hasBlockEntity())
                require(be!=null && !be.isRemoved() && be.getBlockState()==state,"原格方块实体未就绪");
            var neighborBefore=snapshotNeighbors();
            var hit=new BlockHitResult(Vec3.atCenterOf(at),request.face(),at,false);
            var switched=state.useWithoutItem(body,p,hit);
            if (chunk.getBlockState(at)!=state) StormSupport.invalidate(body,at);
            invalidateChangedNeighbors(neighborBefore);
            if (p.containerMenu!=p.inventoryMenu)
                StormNativeMenu.bind(p,p.containerMenu.containerId,body,at,be,
                        viewer->visibleBlock(viewer,state,be));
            LogUtils.getLogger().info("STORM_NATIVE_USE t={} pos={} result={} menu={}",
                    s.tick(),at.toShortString(),switched,p.containerMenu!=p.inventoryMenu);
            return switched.consumesAction() || p.containerMenu!=p.inventoryMenu;
        }
        require(valid(false),"查看目标已改变");
        var raw=chunk.getBlockEntities().get(at);
        require(StormStorage.matches(state,raw),"真实存储方块不存在");
        var box=(BaseContainerBlockEntity)raw;
        require(bound(box) && box.canOpen(p) && allows(VolumeActionEvent.Operation.USE,center)
                && allows(VolumeActionEvent.Operation.OPEN,center)
                && valid(false) && visible(p,box),"不能打开原格容器");
        if (box instanceof ChestBlockEntity first && state.is(Blocks.CHEST)
                && state.getValue(ChestBlock.TYPE)!=ChestType.SINGLE) {
            var mate=StormStorage.partner(at,state);
            require(mate!=null && s.includes(mate),"双箱伴生格越界");
            var mateChunk=body.getChunkSource().getChunkNow(mate.getX()>>4,mate.getZ()>>4);
            require(mateChunk!=null,"双箱伴生格未驻留");
            var mateRaw=mateChunk.getBlockEntities().get(mate);
            require(mateRaw instanceof ChestBlockEntity,"双箱伴生存储实体无效");
            var second=(ChestBlockEntity)mateRaw;
            require(second!=first && bound(body,mateChunk,mate,second) && second.canOpen(p),"双箱伴生存储实体无效");
            var mateCenter=mid(s,mate);
            require(allowsAt(VolumeActionEvent.Operation.USE,mate,mateCenter)
                    && allowsAt(VolumeActionEvent.Operation.OPEN,mate,mateCenter)
                    && visiblePair(p,first,mate,mateChunk,second),"无权打开双箱伴生格");
            var combined=ChestBlock.getContainer((ChestBlock)Blocks.CHEST,state,body,at,false);
            require(combined instanceof CompoundContainer,"双箱容器合并失败");
            var pair=(CompoundContainer)combined;
            require(pair.contains(first) && pair.contains(second),"双箱容器合并失败");
            var title=first.hasCustomName()?first.getDisplayName()
                    :second.hasCustomName()?second.getDisplayName():Component.translatable("container.chestDouble");
            var result=p.openMenu(new SimpleMenuProvider((id,inventory,user)->
                    !valid(false) || !visiblePair(user,first,mate,mateChunk,second) ? null
                    : new ChestMenu(MenuType.GENERIC_9x6,id,inventory,pair,6) {
                        @Override public boolean stillValid(Player viewer) {
                            return visiblePair(viewer,first,mate,mateChunk,second);
                        }
                    },title));
            LogUtils.getLogger().info("STORM_NATIVE_OPEN t={} pos={} menu={} double=true",
                    s.tick(),at.toShortString(),result);
            return true;
        }
        var result=p.openMenu(new SimpleMenuProvider((id,inventory,user)->
                !valid(false) || !visible(user,box) ? null : storageMenu(id,inventory,box),
                box.getDisplayName()));
        LogUtils.getLogger().info("STORM_NATIVE_OPEN t={} pos={} menu={}",s.tick(),at.toShortString(),result);
        return true;
    }
}
