package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormRangeTests {
    private enum Site { COTTAGE, HOME, LEDGE, CLIFF, DRY, APRON, STORAGE, BUDGET, PAIR, PROTECTED }
    private static final BlockPos TARGET=new BlockPos(68456,215,136);
    private static final Vec3 CENTER=Vec3.atCenterOf(TARGET), MUZZLE=CENTER.add(0,0,-182);
    private static final Site[] RUNS={Site.DRY,Site.APRON,Site.STORAGE,Site.BUDGET,Site.PAIR,Site.PROTECTED,
            Site.COTTAGE,Site.HOME,Site.LEDGE,Site.CLIFF,Site.COTTAGE,Site.HOME,Site.LEDGE,Site.CLIFF,Site.COTTAGE,Site.HOME,Site.LEDGE,Site.CLIFF};
    private final UUID stage=UUID.randomUUID();
    private final ArrayList<ChunkPos> tickets=new ArrayList<>();
    private final HashMap<BlockPos,Block> placed=new HashMap<>();
    private final HashSet<BlockPos> breakChecks=new HashSet<>();
    private ServerLevel world;
    private GameTestHelper h;
    private ServerPlayer op;
    private StormStage trial;
    private StormShot shot;
    private Site site;
    private int index,starts,detonations,impacts,proposed;
    private Vec3 source;
    private BarrelBlockEntity vault;

    @SubscribeEvent public void impact(ProjectileImpactEvent e) {
        if (e.getProjectile().getOwner()!=op) return;
        impacts++;
        h.assertTrue(e.getProjectile() instanceof WitherSkull && !e.getProjectile().isAddedToLevel()
                && e.getRayTraceResult() instanceof BlockHitResult hit
                && (site==Site.APRON?hit.getBlockPos().getZ()==TARGET.getZ()-12:hit.getBlockPos().equals(TARGET)),"Wrong first face");
    }

    @SubscribeEvent public void opening(ExplosionEvent.Start e) {
        var burst=e.getExplosion();
        if (burst.getIndirectSourceEntity()!=op) return;
        starts++;
        source=burst.center();
        h.assertTrue(burst.getDirectSourceEntity() instanceof WitherSkull skull && skull.getOwner()==op
                && !skull.isAddedToLevel() && source.equals(shot.impact()),"Wrong explosion origin");
    }

    @SubscribeEvent public void detonate(ExplosionEvent.Detonate e) {
        if (e.getExplosion().getIndirectSourceEntity()!=op) return;
        detonations++;
        var affected=e.getAffectedBlocks();
        if (site==Site.BUDGET) {
            affected.clear();
            for (int i=0;i<4097;i++) affected.add(TARGET);
        }
        proposed=affected.size();
    }

    // Some BreakEvents can run before a veto. Only the world-state diff counts as damage.
    @SubscribeEvent public void authorize(BlockEvent.BreakEvent e) {
        if (e.getPlayer()!=op) return;
        var pos=e.getPos();
        h.assertTrue(breakChecks.add(pos.immutable()) && placed.containsKey(pos)
                && pos.distSqr(TARGET)<=144 && StormImpact.ordinary(e.getState()),"Break outside range or duplicate");
    }

    private void place(int x,int y,int z,Block block) {
        var at=TARGET.offset(x,y,z);
        h.assertTrue(world.isEmptyBlock(at) && world.setBlock(at,block.defaultBlockState(),18),"Occupied range "+at);
        placed.put(at,block);
    }

    private void build() {
        if (site==Site.CLIFF) {
            for (int x=-12;x<=12;x++) for (int y=-12;y<=12;y++) for (int z=0;z<16;z++)
                place(x,y,z,Math.abs(x-2*y)<=1?Blocks.GRANITE:Blocks.STONE);
            return;
        }
        int r=site==Site.COTTAGE?3:4;
        for (int x=-r;x<=r;x++) for (int y=-1;y<=3;y++) for (int z=0;z<=2*r;z++) {
            if (y==-1) place(x,y,z,Blocks.STONE);
            else if (y==3) place(x,y,z,Blocks.OAK_PLANKS);
            else if (z==2*r && x==1 && y<=1) continue;
            else if (x==0 && y==0 && z==0 && site==Site.PROTECTED) place(x,y,z,Blocks.OBSIDIAN);
            else if (Math.abs(x)==r || z==0 || z==2*r)
                place(x,y,z,y==0?Blocks.COBBLESTONE:Blocks.OAK_PLANKS);
        }
        if (site==Site.APRON || site==Site.LEDGE) {
            for (int x=-r;x<=r;x++) for (int z=site==Site.APRON?-12:0;z<=2*r;z++) place(x,-2,z,Blocks.DIRT);
        }
        if (site==Site.STORAGE) {
            place(0,0,1,Blocks.BARREL);
            vault=(BarrelBlockEntity)world.getBlockEntity(TARGET.south());
            vault.setItem(0,new ItemStack(Items.IRON_INGOT,7));
        }
    }

    private static int entrance(HashSet<BlockPos> gone) {
        if (!gone.contains(TARGET)) return 0;
        var face=new HashSet<BlockPos>();
        var todo=new ArrayDeque<BlockPos>();
        todo.add(TARGET);
        while (!todo.isEmpty()) {
            var p=todo.removeFirst();
            if (!gone.contains(p) || !face.add(p)) continue;
            todo.add(p.east());
            todo.add(p.west());
            todo.add(p.above());
            todo.add(p.below());
        }
        return face.size();
    }

    private int connectedRoof(HashSet<BlockPos> gone) {
        if (site==Site.CLIFF) return 0;
        // A geometric path to the original floor, not a falling-block simulation.
        var open=new ArrayDeque<BlockPos>();
        var reached=new HashSet<BlockPos>();
        for (var p:placed.keySet()) if (p.getY()==TARGET.getY()-1) open.add(p);
        int result=0;
        while (!open.isEmpty()) {
            var p=open.removeFirst();
            if (gone.contains(p) || !placed.containsKey(p) || !reached.add(p)) continue;
            if (p.getY()==TARGET.getY()+3) result++;
            for (var d:net.minecraft.core.Direction.values()) open.add(p.relative(d));
        }
        return result;
    }

    private void measure() {
        boolean paid=site==Site.COTTAGE || site==Site.HOME || site==Site.LEDGE || site==Site.CLIFF;
        boolean attemptedExplosion=site!=Site.DRY && site!=Site.APRON && site!=Site.PAIR && site!=Site.PROTECTED;
        h.assertTrue(shot.state()==StormShot.State.HIT && shot.age()==11 && shot.exploded()==paid,
                "Wrong result "+site+" age="+shot.age()+" state="+shot.state());
        h.assertTrue(!shot.tick(world,stage,1) && starts==(attemptedExplosion?1:0) && detonations==starts
                && impacts==(site==Site.DRY || site==Site.PAIR?0:1),"Unexpected callbacks "+site);
        h.assertTrue(shot.impact().z==TARGET.getZ()-(site==Site.APRON?12:0)
                && shot.impact().z-shot.position().z==8,"Wrong face "+site);
        var gone=new HashSet<BlockPos>();
        int stone=0,granite=0,wood=0,cobble=0,dirt=0,roof=0,floor=0,back=0,depth=0,front=0,maxR2=0;
        for (var entry:placed.entrySet()) {
            BlockPos p=entry.getKey();
            var after=world.getBlockState(p);
            if (!after.isAir()) {
                h.assertTrue(after.is(entry.getValue()),"Changed intact material "+p);
                continue;
            }
            h.assertTrue(paid && breakChecks.contains(p),"Unauthorized loss "+p);
            gone.add(p);
            maxR2=Math.max(maxR2,(int)p.distSqr(TARGET));
            if (entry.getValue()==Blocks.STONE) stone++;
            if (entry.getValue()==Blocks.DIRT) dirt++;
            if (entry.getValue()==Blocks.GRANITE) granite++;
            if (entry.getValue()==Blocks.COBBLESTONE) cobble++;
            if (entry.getValue()==Blocks.OAK_PLANKS) wood++;
            int z=p.getZ()-TARGET.getZ();
            if (z==0) front++;
            if (z==(site==Site.CLIFF?15:site==Site.COTTAGE?6:8)) back++;
            if (site!=Site.CLIFF && p.getY()==TARGET.getY()+3) roof++;
            if (site!=Site.CLIFF && p.getY()==TARGET.getY()-1) floor++;
            depth=Math.max(depth,z+1);
        }
        int drops=0;
        for (var item:world.getEntitiesOfClass(ItemEntity.class,new AABB(TARGET).inflate(20)))
            drops+=item.getItem().getCount();
        int aperture=entrance(gone);
        if (site==Site.CLIFF && index==10) {
            for (int y=11;y>=-11;y--) {
                var line=new StringBuilder();
                for (int x=-11;x<=11;x++) {
                    int deep=0;
                    while (gone.contains(TARGET.offset(x,y,deep))) deep++;
                    line.append(deep==0?'.':Character.forDigit(deep,16));
                }
                LogUtils.getLogger().info("STORM_SECTION y={} map={}",y,line);
            }
        }
        LogUtils.getLogger().info("STORM_RANGE site={} run={} age={} point={} burst={} proposed={} breakChecks={} "
                +"removed={}/{} stone={} cobble={} oak={} granite={} dirt={} front={} opening={} rear={} floor={} roof={} roofLinked={} depth={} maxRadiusSquared={} drops={}",
                site,index,shot.age(),shot.impact(),source,proposed,breakChecks.size(),gone.size(),placed.size(),
                stone,cobble,wood,granite,dirt,front,aperture,back,floor,roof,connectedRoof(gone),depth,maxR2,drops);
        h.assertTrue(maxR2<=144 && drops<=gone.size() && stone+granite+cobble+wood+dirt==gone.size(),"Material mismatch "+site);
        if (paid) {
            h.assertTrue(gone.equals(breakChecks) && gone.contains(TARGET),"Approval mismatch");
            if (site==Site.CLIFF)
                h.assertTrue(depth>=4 && aperture>=30 && back==0,"Cliff section");
            else h.assertTrue(roof>=20 && (gone.size()-dirt)*2>(placed.size()-(site==Site.LEDGE?81:0)) && floor>=15,"Home damage");
        } else h.assertTrue(gone.isEmpty() && drops==0,"Damaged protected structure "+site);
        if (site==Site.STORAGE)
            h.assertTrue(world.getBlockEntity(TARGET.south())==vault && vault.getItem(0).is(Items.IRON_INGOT)
                    && vault.getItem(0).getCount()==7,"Inventory changed");
        if (site==Site.BUDGET) h.assertTrue(proposed==4097 && breakChecks.isEmpty(),"Rejected too late");
        if (!attemptedExplosion) h.assertTrue(breakChecks.isEmpty(),"Unexpected block callback "+site);
    }

    private void clear() {
        if (vault!=null) vault.clearContent();
        vault=null;
        for (var p:placed.keySet()) world.setBlock(p,Blocks.AIR.defaultBlockState(),18);
        placed.clear();
        for (var item:world.getEntitiesOfClass(ItemEntity.class,new AABB(TARGET).inflate(20))) item.discard();
    }

    private void setup() {
        var tag=new CompoundTag();
        tag.putInt("Format",1);
        tag.putUUID("Id",stage);
        tag.putLong("Origin",BlockPos.ZERO.asLong());
        tag.putString("Mode","LIVE");
        tag.putInt("Divisor",1);
        tag.putLong("Epoch",1);
        tag.put("Targeting",new StormPolicy(stage,null).save());
        trial=StormStage.read(tag,world.registryAccess());
        op=new FakePlayer(world,new GameProfile(UUID.randomUUID(),"RangeTrial")) {
            @Override protected int getPermissionLevel() { return 2; }
        };
        op.setPos(CENTER.add(35,0,0));
        op.setGameMode(GameType.CREATIVE);
        op.setNoGravity(true);
        world.addNewPlayer(op);
        StormAssets.load().join();
        NeoForge.EVENT_BUS.register(this);
    }

    private StormShot fire(boolean armed) {
        return StormShot.launch(op,stage,1,1,MUZZLE,new Vec3(0,0,1),TARGET,armed,false);
    }

    private void start() {
        starts=detonations=impacts=proposed=0;
        source=null;
        breakChecks.clear();
        site=RUNS[index++];
        build();
        if (site==Site.DRY) {
            op.setPos(CENTER.add(0,-97,0));
            h.assertTrue(fire(true)==null,"Permission beyond 96");
            op.setPos(CENTER.add(0,-96,0));
            var edge=fire(true);
            h.assertTrue(edge!=null,"Permission at 96");
            edge.cancel();
        }
        op.setPos(CENTER.add(site==Site.PAIR?18:35,0,0));
        StormStage.configure(op.createCommandSourceStack(),true,p->p.transfer(site==Site.PAIR?op.getUUID():null));
        shot=fire(site!=Site.DRY);
        h.assertTrue(shot!=null,"No launch "+site);
    }

    private void step() {
        var data=world.getDataStorage();
        var previous=data.get(StormStage.FACTORY,StormStage.FILE);
        boolean pending=false;
        try {
            if (trial==null) setup();
            data.set(StormStage.FILE,trial);
            StormStage.update(world);
            if (shot==null) start();
            else if (!shot.tick(world,stage,1)) {
                measure();
                clear();
                if (index==RUNS.length) {
                    h.succeed();
                    return;
                }
                start();
            }
            h.runAfterDelay(1,this::step);
            pending=true;
        } finally {
            data.set(StormStage.FILE,previous);
            if (!pending) {
                clear();
                NeoForge.EVENT_BUS.unregister(this);
                if (op!=null) world.removePlayerImmediately(op,Entity.RemovalReason.DISCARDED);
                for (var chunk:tickets) world.setChunkForced(chunk.x,chunk.z,false);
            }
        }
    }

    @GameTest(template="joint",batch="shotRange",timeoutTicks=300)
    public static void residentialAndCliff(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer,"GameTest only");
        var test=new StormRangeTests();
        test.h=h;
        test.world=h.getLevel();
        h.assertTrue(test.world.getEntitiesOfClass(ItemEntity.class,new AABB(TARGET).inflate(24)).isEmpty(),"Old drops");
        var home=new ChunkPos(TARGET);
        for (int z=-13;z<=2;z++) for (int x=-2;x<=2;x++) {
            var chunk=new ChunkPos(home.x+x,home.z+z);
            if (test.world.setChunkForced(chunk.x,chunk.z,true)) test.tickets.add(chunk);
        }
        h.runAfterDelay(35,test::step);
    }
}
