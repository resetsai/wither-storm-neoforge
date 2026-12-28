package io.github.resetsai.witherstorm.flex;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/** Destructive experiment only in a newly generated, disposable local Showcase. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class PerfTntProbe {
    private static final Logger LOG=LogUtils.getLogger();
    private static final BlockPos HUB=new BlockPos(80,720,160);
    private static final ArrayList<PerfTntProbe> shots=new ArrayList<>();

    private static void require(boolean valid,String message) {
        if (!valid) throw new IllegalStateException(message);
    }

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        if (!Boolean.getBoolean("witherstorm.showcase") || !Boolean.getBoolean("witherstorm.tntProbe")
                || System.getProperty("witherstorm.reopen")!=null || Boolean.getBoolean("witherstorm.guest")) return;
        e.getDispatcher().register(literal("stormtnt").requires(src->src.hasPermission(2) && src.getPlayer()!=null
                && src.getServer() instanceof IntegratedServer host && src.getLevel()==host.overworld()
                && host.isSingleplayerOwner(src.getPlayer().getGameProfile())
                && host.getWorldData().getLevelName().startsWith("Showcase-"))
                .then(argument("trial",StringArgumentType.word()).executes(c->{
                    try {
                        launch(c.getSource().getLevel(),StringArgumentType.getString(c,"trial"));
                        return 1;
                    } catch (IllegalStateException ex) {
                        LOG.error("TNT_DENIED {}",ex.getMessage());
                        return 0;
                    }
                })));
    }

    private static void launch(ServerLevel world,String trial) {
        require(world.getGameTime()<4000 && shots.isEmpty() && trial.matches("empty0|bind[036]|lamp0|jaw[036]|tooth0|eye0|rock0|coldjaw|coldrock"),trial);
        var body=world.getServer().getLevel(StormGenerator.KEY);
        if (trial.startsWith("cold")) {
            boolean cold=body!=null && (trial.equals("coldjaw")
                    ? !body.hasChunkAt(new BlockPos(-22,-582,998)) && !body.hasChunkAt(new BlockPos(26,-413,1011))
                    : !body.hasChunkAt(new BlockPos(0,313,855)));
            LOG.info("TNT_COLD {} released={}",trial,cold);
            return;
        }
        var hand=StormStage.hand(world);
        boolean active=hand!=null && hand.live();
        require(body!=null && active!=trial.equals("empty0"),"Stage mismatch "+trial);
        boolean eye=trial.startsWith("eye"),rock=trial.startsWith("rock");
        boolean direct=eye || rock || trial.equals("tooth0") || trial.startsWith("jaw");
        int distance=trial.charAt(trial.length()-1)-'0';
        var next=new ArrayList<PerfTntProbe>();
        for (int x:eye?new int[]{10,26,42}:rock?new int[]{-17,0,17}
                :trial.equals("tooth0")?new int[]{2}:trial.equals("jaw3")?new int[]{26,50,74}:new int[]{-22,2,26}) {
            // Group 13 contains five distinct front teeth. Keep all three standoff impacts
            // outside the sampled volume of the flush detonations.
            int y=eye?-413:rock?313:trial.equals("jaw3") && x==26?-592:-582;
            var p=new BlockPos(x,y,eye?1011:rock?855:998);
            next.add(new PerfTntProbe(trial,world,body,p,direct,distance));
        }
        shots.addAll(next);
        for (var shot:shots) shot.ignite();
    }

    private final String label;
    private final ServerLevel world,body,level;
    private final BlockPos original,target,charge;
    private final HashMap<BlockPos,BlockState> before=new HashMap<>();
    private final HashMap<BlockPos,BlockState> backup=new HashMap<>();
    private final ArrayList<BlockPos> pads=new ArrayList<>();
    private final long start;
    private PrimedTnt tnt;
    private Vec3 blast;
    private int affected;
    private String ledger;

    private PerfTntProbe(String trial,ServerLevel world,ServerLevel body,BlockPos p,boolean direct,int d) {
        this.world=world; this.body=body; this.level=direct?body:world;
        label=trial;
        original=p;
        target=direct?p:p.offset(HUB);
        charge=target.south(1+d);
        start=world.getGameTime();
        require(level.hasChunksAt(charge.offset(-7,-8,-8),charge.offset(7,8,8))
                && level.isPositionEntityTicking(charge) && body.hasChunkAt(p),"Cold test "+trial+" "+charge);
        if (!direct) require(body.hasChunksAt(p.offset(-7,-8,-8),p.offset(7,8,8))
                && level.isEmptyBlock(target),"Source not loaded or fixture occupied");
        var expected=trial.startsWith("eye")?p.getX()==26?Blocks.PINK_STAINED_GLASS:Blocks.MAGENTA_STAINED_GLASS
                :trial.startsWith("rock")?Blocks.OBSIDIAN:Blocks.SEA_LANTERN;
        require(body.getBlockState(p).is(expected) && level.isEmptyBlock(charge) && level.isEmptyBlock(charge.above()),
                "Material or charge changed at "+p);
        for (int i=-1;i<=1;i++) for (int k=0;k<=2;k++) {
            var pad=charge.offset(i,-1,k);
            require(level.isEmptyBlock(pad),"Occupied control "+pad);
            pads.add(pad);
        }
    }

    private static void snapshot(ServerLevel l,BlockPos q,Map<BlockPos,BlockState> states) {
        for (var p:BlockPos.betweenClosed(q.offset(-7,-8,-8),q.offset(7,8,8)))
            states.put(p.immutable(),l.getBlockState(p));
    }

    private String status() {
        var hand=StormStage.hand(world);
        return hand==null?"absent":hand.supply().status();
    }

    private void ignite() {
        for (var pad:pads) require(level.setBlockAndUpdate(pad,Blocks.GRANITE.defaultBlockState()),"Pad");
        if (label.equals("lamp0")) require(level.setBlockAndUpdate(target,Blocks.SEA_LANTERN.defaultBlockState()),"Control");
        ledger=status();
        if (level!=body) snapshot(body,original,backup);
        snapshot(level,charge,before);
        var state=Blocks.TNT.defaultBlockState();
        require(level.setBlockAndUpdate(charge,state),"TNT placement");
        state.onCaughtFire(level,charge,Direction.UP,null);
        level.removeBlock(charge,false);
        var list=level.getEntitiesOfClass(PrimedTnt.class,new AABB(charge));
        require(list.size()==1 && list.getFirst().getFuse()==80,"No unique primed TNT");
        tnt=list.getFirst();
        LOG.info("TNT_PRIMED {} at={} dim={} seed={} fuse={} drops={} decay={} original={}",label,charge.toShortString(),
                level.dimension().location(),level.getSeed(),tnt.getFuse(),level.getGameRules().getBoolean(GameRules.RULE_DOBLOCKDROPS),
                level.getGameRules().getBoolean(GameRules.RULE_TNT_EXPLOSION_DROP_DECAY),body.getBlockState(original));
    }

    @SubscribeEvent public static void detonate(ExplosionEvent.Detonate e) {
        for (var p:shots) if (p.level==e.getLevel() && e.getExplosion().getDirectSourceEntity()==p.tnt) {
            p.blast=e.getExplosion().center();
            p.affected=e.getAffectedBlocks().size();
            require(e.getExplosion().radius()==4,"Explosion radius");
        }
    }

    private final Map<String,Integer> drops=new TreeMap<>();

    @SubscribeEvent public static void spawned(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent e) {
        if (e.getLevel().isClientSide() || shots.isEmpty() || !(e.getEntity() instanceof ItemEntity item)) return;
        for (var s:shots) if (s.level==e.getLevel() && s.blast!=null && s.blast.distanceTo(item.position())<7.8)
            s.drops.merge(BuiltInRegistries.ITEM.getKey(item.getItem().getItem()).getPath(),item.getItem().getCount(),Integer::sum);
    }

    private void report() {
        var removed=new TreeMap<String,Integer>();
        int other=0;
        for (var entry:before.entrySet()) {
            var p=entry.getKey();
            var state=entry.getValue();
            if (state!=level.getBlockState(p)) {
                if (level.isEmptyBlock(p)) removed.merge(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath(),1,Integer::sum);
                else other++;
            }
        }
        int changed=0;
        for (var entry:backup.entrySet()) if (body.getBlockState(entry.getKey())!=entry.getValue()) changed++;
        LOG.info("TNT_RESULT {} original={} at={} blast={} distance={} candidates={} removed={} other={} drops={} "
                +"sourceDelta={} targetNow={} ledgerSame={} tntAge={} localNow={}",label,original.toShortString(),target.toShortString(),blast,
                blast==null?-1:Math.sqrt(new AABB(target).distanceToSqr(blast)),affected,removed,other,drops,
                level==body?"direct":changed,body.getBlockState(original),ledger.equals(status()),tnt.tickCount,level.getBlockState(target));
        for (var p:pads) if (level.getBlockState(p).is(Blocks.GRANITE)) level.removeBlock(p,false);
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (shots.isEmpty()) return;
        var first=shots.getFirst();
        if (first.world.getGameTime()-first.start<87) return;
        for (var shot:shots) shot.report();
        shots.clear();
        LOG.info("TNT_COMPLETE {}",first.label);
    }

    @SubscribeEvent public static void stopped(ServerStoppedEvent e) { shots.clear(); }
}
