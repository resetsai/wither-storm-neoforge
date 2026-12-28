package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormSpatial;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Ghast;
import net.minecraft.world.entity.projectile.LargeFireball;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Vector3d;

/** Disposable world only. Never include this fixture in normal game or GameTest profiles. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormProjectileTests {
    private static final BlockPos HUB=new BlockPos(80,620,160);
    private static final BlockPos LOCAL=new BlockPos(-59,-491,873);
    private static final BlockPos FACE=HUB.offset(LOCAL);
    private static final AABB ZONE=new AABB(FACE).inflate(14);
    private enum Shot { FIREBALL, BLACK, BLUE, CREEPER, CHARGED, CRYSTAL }
    private enum Setup { OPEN, BACK, SKIM, SOLID }
    private record Trial(Shot shot,Setup setup,boolean grief) {}
    private record Cell(BlockPos pos,BlockState initial) {}

    @GameTest(template="joint",timeoutTicks=2800)
    public static void projectileProbe(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer,"GameTest only");
        new Lab(h).start();
    }

    public static final class Lab {
        final GameTestHelper h;
        final ServerLevel world;
        final ServerPlayer player;
        final StormVolume volume;
        final BlockState[] palette;
        final ArrayList<Trial> cases=new ArrayList<>();
        final ArrayList<Cell> sample=new ArrayList<>(),target=new ArrayList<>();
        final boolean grief;
        Trial trial;
        int runs,age,explosions,impacts;
        boolean bound,done,hitModel;
        Entity mover;
        Vec3 blast;
        BlockPos impact;
        int ticksToImpact;
        String interaction;
        int skimZ;

        Lab(GameTestHelper h) {
            this.h=h;
            world=h.getLevel();
            volume=StormAssets.load().join().design().volume();
            palette=StormGenerator.states(volume);
            grief=world.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING);
            var cookie=CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(),"Probe"),false);
            player=new ServerPlayer(world.getServer(),world,cookie.gameProfile(),cookie.clientInformation()) {
                @Override protected int getPermissionLevel() { return 2; }
                @Override public boolean hasDisconnected() { return false; }
            };
            new ServerGamePacketListenerImpl(world.getServer(),new Connection(PacketFlow.SERVERBOUND),player,cookie) {
                @Override public void send(Packet<?> p) {}
                @Override public void send(Packet<?> p,PacketSendListener l) {}
            };
            player.setGameMode(GameType.CREATIVE);
            player.setPos(Vec3.atCenterOf(FACE).add(0,0,20));
            for (boolean rule:new boolean[]{true,false}) for (Shot shot:Shot.values()) {
                if (flying(shot)) {
                    cases.add(new Trial(shot,Setup.OPEN,rule));
                    cases.add(new Trial(shot,Setup.SKIM,rule));
                }
                cases.add(new Trial(shot,Setup.BACK,rule));
                cases.add(new Trial(shot,Setup.SOLID,rule));
            }
        }

        static boolean flying(Shot shot) {
            return shot==Shot.BLACK || shot==Shot.BLUE || shot==Shot.FIREBALL;
        }

        void chunks(boolean force) {
            for (int x=0;x<=2;x++) for (int z=63;z<=65;z++) world.setChunkForced(x,z,force);
            world.setChunkForced(HUB.getX()>>4,HUB.getZ()>>4,force);
        }

        void command(String action) {
            String cmd="flex storm "+action;
            world.getServer().getCommands().performPrefixedCommand(player.createCommandSourceStack(),cmd);
        }

        void start() {
            chunks(true);
            NeoForge.EVENT_BUS.register(this);
            for (int tick=1;tick<2760;tick++) h.runAfterDelay(tick,this::step);
            h.runAfterDelay(2760,()->{
                if (!done) { close(); h.fail("Probe timed out"); }
            });
        }

        void close() {
            if (done) return;
            done=true;
            NeoForge.EVENT_BUS.unregister(this);
            world.getGameRules().getRule(GameRules.RULE_MOBGRIEFING).set(grief,world.getServer());
            if (bound) command("stop");
            chunks(false);
        }

        void bind() {
            command("show 80 620 160 1");
            command("bind");
            bound=true;
            int id=state(0,0,0);
            var shot=Vec3.atCenterOf(LOCAL);
            var first=ray(shot.add(0,0,7),shot.add(0,0,-5));
            LogUtils.getLogger().info("BLAST_BIND defaultMobGriefing={} anchor={} local={} block={} first={} bodyDimension={}",
                    grief,FACE,LOCAL,palette[id],first,world.getServer().getLevel(StormGenerator.KEY)!=null);
            h.assertTrue(first.hit()!=null && first.hit().group()==13 && first.hit().z()==LOCAL.getZ()
                    && first.hit().x()==LOCAL.getX() && first.hit().y()==LOCAL.getY() && palette[id].is(Blocks.SEA_LANTERN),
                    "Unverified jaw "+first);
            for (int z=1;z<=5;z++) {
                if (ray(shot.add(7,0,z),shot.add(-5,0,z)).clear()) { skimZ=z; break; }
            }
            h.assertTrue(skimZ>0,"No tangential lane");
        }

        int state(int x,int y,int z) {
            return volume.stateAt(LOCAL.getX()+x,LOCAL.getY()+y,LOCAL.getZ()+z);
        }

        StormSpatial.Result ray(Vec3 a,Vec3 b) {
            return StormSpatial.ray(StormAssets.load().join().rest(),vector(a),vector(b));
        }

        static Vector3d vector(Vec3 p) { return new Vector3d(p.x,p.y,p.z); }

        void put(ArrayList<Cell> entries,BlockPos pos,BlockState value) {
            h.assertTrue(world.isEmptyBlock(pos),"Fixture obstruction "+pos);
            world.setBlock(pos,value,2);
            entries.add(new Cell(pos,value));
        }

        void prepare() {
            trial=cases.get(runs);
            explosions=impacts=age=ticksToImpact=0;
            blast=null;
            impact=null;
            interaction="NONE";
            world.getGameRules().getRule(GameRules.RULE_MOBGRIEFING).set(trial.grief,world.getServer());
            var setup=trial.setup;
            if (setup!=Setup.OPEN) {
                for (int x=-5;x<=5;x++) for (int y=-5;y<=5;y++) {
                    var screen=setup==Setup.SKIM ? FACE.offset(-4,y,x+skimZ) : FACE.offset(x,y,-4);
                    put(target,screen,Blocks.GLASS.defaultBlockState());
                    if (setup==Setup.SOLID) for (int z=-3;z<=0;z++) {
                        int id=state(x,y,z);
                        if (id!=0) put(sample,FACE.offset(x,y,z),palette[id]);
                    }
                }
            }
            var eye=Vec3.atCenterOf(FACE);
            Vec3 from=setup==Setup.SKIM ? eye.add(7,0,skimZ) : eye.add(0,0,7);
            Vec3 to=setup==Setup.SKIM ? eye.add(-5,0,skimZ) : eye.add(0,0,-5);
            var hand=StormStage.hand(world);
            h.assertTrue(hand!=null && hand.live(),"No accepted server stage");
            hitModel=!hand.visible().test(from,to);
            h.assertTrue(hitModel==(setup!=Setup.SKIM),"Unexpected stage visibility "+setup);
            launch(from,to,eye.add(0,0,1.4));
        }

        void launch(Vec3 from,Vec3 to,Vec3 near) {
            var v=to.subtract(from).normalize();
            switch (trial.shot) {
                case FIREBALL -> {
                    var ghast=new Ghast(EntityType.GHAST,world);
                    ghast.setPos(from.subtract(v.scale(4)));
                    mover=new LargeFireball(world,ghast,v,1);
                }
                case BLACK, BLUE -> {
                    var wither=new WitherBoss(EntityType.WITHER,world);
                    wither.setPos(from.subtract(v.scale(4)));
                    var skull=new WitherSkull(world,wither,v);
                    skull.setDangerous(trial.shot==Shot.BLUE);
                    mover=skull;
                }
                case CREEPER, CHARGED -> {
                    var c=new Creeper(EntityType.CREEPER,world);
                    if (trial.shot==Shot.CHARGED) {
                        var data=new CompoundTag();
                        c.addAdditionalSaveData(data);
                        data.putBoolean("powered",true);
                        c.readAdditionalSaveData(data);
                    }
                    h.assertTrue(c.isPowered()==(trial.shot==Shot.CHARGED),"Charge mismatch");
                    c.setNoAi(true);
                    c.setNoGravity(true);
                    c.setPersistenceRequired();
                    c.ignite();
                    mover=c;
                }
                case CRYSTAL -> mover=new EndCrystal(EntityType.END_CRYSTAL,world);
            }
            mover.setPos(flying(trial.shot)?from:near);
            h.assertTrue(world.addFreshEntity(mover),"Spawn rejected");
            if (trial.shot==Shot.CRYSTAL) mover.hurt(world.damageSources().generic(),1);
        }

        @SubscribeEvent public void onImpact(ProjectileImpactEvent event) {
            if (mover==null || event.getProjectile()!=mover) return;
            impacts++;
            ticksToImpact=age;
            if (event.getRayTraceResult() instanceof BlockHitResult block)
                impact=block.getBlockPos().subtract(FACE);
        }

        @SubscribeEvent public void onBurst(ExplosionEvent.Detonate event) {
            var e=event.getExplosion();
            if (event.getLevel()!=world || !ZONE.contains(e.center())) return;
            explosions++;
            blast=e.center().subtract(Vec3.atCenterOf(FACE));
            interaction=e.getBlockInteraction().name();
        }

        int lost(ArrayList<Cell> entries) {
            int n=0;
            for (var c:entries) if (world.getBlockState(c.pos)!=c.initial) n++;
            return n;
        }

        void report() {
            int gone=lost(sample),pitted=lost(target);
            int items=0,count=0;
            for (var drop:world.getEntitiesOfClass(ItemEntity.class,ZONE)) {
                items++;
                count+=drop.getItem().getCount();
                drop.discard();
            }
            var hand=StormStage.hand(world);
            var supply=hand.supply();
            command("status");
            var log=String.format(Locale.ROOT,
                    "BLAST_RESULT mob=%s shot=%s test=%s age=%d hitModel=%s impacts=%d hitAt=%d target=%s blasts=%d point=%s rule=%s sample=%d/%d screen=%d/%d items=%d/%d credit=%d queued=%d",
                    trial.grief,trial.shot,trial.setup,age,hitModel,impacts,ticksToImpact,
                    impact==null?"-":impact.toShortString(),explosions,blast,interaction,gone,sample.size(),
                    pitted,target.size(),items,count,supply.credited(),supply.units().size());
            LogUtils.getLogger().info(log);
            h.assertTrue(hand.live() && supply.credited()==0 && supply.units().isEmpty()
                    && new TendrilCut(hand.id()).pending(world)==null,log);
            h.assertTrue(hitModel==!hand.visible().test(Vec3.atCenterOf(FACE).add(0,0,7),
                    Vec3.atCenterOf(FACE).add(0,0,-5)) || trial.setup==Setup.SKIM,log);
            h.assertTrue(explosions==(trial.setup==Setup.OPEN?0:1),log);
            h.assertTrue(palette[state(0,0,0)].is(Blocks.SEA_LANTERN),log);
            if (trial.setup==Setup.SOLID) h.assertTrue(sample.size()==484,log);

            if (flying(trial.shot)) {
                if (trial.setup==Setup.OPEN) h.assertTrue(impacts==0,log);
                else {
                    h.assertTrue(impacts==1 && impact!=null,log);
                    if (trial.setup==Setup.SOLID) h.assertTrue(impact.equals(BlockPos.ZERO),log);
                    if (trial.setup==Setup.BACK) h.assertTrue(impact.getZ()==-4,log);
                    if (trial.setup==Setup.SKIM) h.assertTrue(impact.getX()==-4,log);
                }
            }
            if (!trial.grief && trial.shot!=Shot.CRYSTAL) h.assertTrue(gone+pitted==0,log);
            for (var c:sample) world.removeBlock(c.pos,false);
            for (var c:target) world.removeBlock(c.pos,false);
            for (var p:BlockPos.betweenClosed(FACE.offset(-6,-6,-5),FACE.offset(6,6,6)))
                if (world.getBlockState(p).is(Blocks.FIRE)) world.removeBlock(p.immutable(),false);
            sample.clear();
            target.clear();
            trial=null;
            mover=null;
            runs++;
        }

        void step() {
            if (done) return;
            try {
                if (!bound) {
                    if (world.hasChunkAt(HUB) && world.isPositionEntityTicking(FACE.north(12))
                            && world.isPositionEntityTicking(FACE.south(12))) bind();
                    return;
                }
                if (runs==cases.size()) {
                    close();
                    LogUtils.getLogger().info("BLAST_DONE {} skimOffset={}",runs,skimZ);
                    h.succeed();
                    return;
                }
                if (trial==null) {
                    var hand=StormStage.hand(world);
                    if (hand!=null && hand.live()) prepare();
                    return;
                }
                age++;
                h.assertTrue(age<90,"Stalled "+trial+" pos "+mover.position());
                if (trial.setup==Setup.OPEN && mover.getZ()<FACE.getZ()-6) mover.discard();
                if (mover.isRemoved()) report();
            } catch (RuntimeException | AssertionError error) {
                close();
                throw error;
            }
        }
    }
}
