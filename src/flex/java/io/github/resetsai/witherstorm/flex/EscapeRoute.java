package io.github.resetsai.witherstorm.flex;

import static net.minecraft.commands.Commands.literal;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** One read-only route request against the current pose. Never load a chunk to look for an exit. */
@EventBusSubscriber(modid = "witherstorm")
public final class EscapeRoute {
    private static final double EPS = 1e-5;
    private static final int RANGE = 12, LIMIT = 80;
    private static final Direction[] DIRECTIONS = {Direction.EAST,Direction.WEST,Direction.NORTH,Direction.SOUTH};
    private static final String[] HEADINGS = {"北","东北","东","东南","南","西南","西","西北"};
    private static final WeakHashMap<ServerPlayer,Integer> LAST = new WeakHashMap<>();
    private static final WeakHashMap<FlexRig,Integer> SERVED = new WeakHashMap<>();

    record Result(String text,List<Vec3> path) {
        Result(String text) { this(text,List.of()); }
        boolean found() { return !path.isEmpty(); }
    }
    private record Node(BlockPos floor,AABB body,Node parent,int depth) {}

    private final ServerPlayer player;
    private final ServerLevel world;
    private final ProjectedGrid view;
    private final SurfaceMotion surface;

    private EscapeRoute(ServerPlayer player,ProjectedGrid view) {
        this.player = player;
        world = player.serverLevel();
        this.view = view;
        surface = new SurfaceMotion(view);
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        // Keep /flex and its editing commands behind their existing operator requirement.
        event.getDispatcher().register(literal("flexescape").requires(s -> s.getEntity() instanceof ServerPlayer)
                .executes(c -> {
                    var src = c.getSource();
                    var p = src.getPlayerOrException();
                    var level = p.serverLevel();
                    if (src.getLevel()!=level || level!=src.getServer().overworld()) {
                        src.sendFailure(Component.literal("请在主世界的活动结构上查询。"));
                        return 0;
                    }
                    var result = request(p,FlexRig.find(level),src.getServer().getLevel(Workshop.KEY));
                    if (!result.found()) {
                        src.sendFailure(Component.literal(result.text()));
                        return 0;
                    }
                    p.displayClientMessage(Component.literal(result.text()),true);
                    for (var point : result.path())
                        level.sendParticles(p,ParticleTypes.HAPPY_VILLAGER,false,point.x,point.y+.18,point.z,1,0,0,0,0);
                    return 1;
                }));
    }

    static Result request(ServerPlayer p,FlexRig rig,ServerLevel grid) {
        var world = p.serverLevel();
        if (world!=world.getServer().overworld() || rig==null || grid==null || !rig.active())
            return new Result("主世界没有可查询的活动结构。");
        var view = rig.projected();
        if (!p.isAlive() || p.isRemoved() || p.hasDisconnected() || p.noPhysics || p.isSpectator() || p.isPassenger()
                || p.getAbilities().flying || p.getPose()!=Pose.STANDING
                || !view.bounds.intersects(p.getBoundingBox().inflate(.06)))
            return new Result("请先在结构地板上站稳。");
        int tick = world.getServer().getTickCount();
        var last = LAST.get(p);
        var served = SERVED.get(rig);
        if (last!=null && tick-last<20 || served!=null && tick-served<4)
            return new Result("请稍后再查询。");
        LAST.put(p,tick);
        var query = new EscapeRoute(p,view);
        var feet = query.surface.support(p.getBoundingBox(),.05,.05);
        if (feet == null) return new Result("脚下没有结构支撑。");
        if (!p.onGround() && !query.lastContact(rig,feet)) return new Result("请先在结构地板上站稳。");
        SERVED.put(rig,tick);
        var low = rig.origin().offset(Workshop.MIN);
        var high = rig.origin().offset(Workshop.max(rig.arm()));
        if (!grid.hasChunksAt(low,high) || !view.cells.current(grid,rig.origin()))
            return new Result("结构正在更新，请稍后再查。");
        return query.search(feet);
    }

    // The vanilla ground flag can drop for a tick between the server's own gravity step and
    // the next movement packet. A read-only hint may use that exact contact, never a jump or
    // a missing floor. No position, movement validation or ground flag is changed.
    private boolean lastContact(FlexRig rig, SurfaceMotion.Support now) {
        double dy = player.getDeltaMovement().y;
        if (dy>0 || dy<-.09 || player.fallDistance!=0 || Math.abs(now.point().y-player.getY())>1./64
                || rig.recent.size()<2) return false;
        var frames = rig.recent.iterator();
        if (frames.next()!=view) return false;
        var previous = frames.next();
        if (previous.cells!=view.cells) return false;
        var surfaceBefore = new SurfaceMotion(previous);
        var body = player.getBoundingBox();
        var then = surfaceBefore.support(body,EPS,EPS);
        return then!=null && then.cell().equals(now.cell()) && !surfaceBefore.intersects(body.deflate(EPS));
    }

    // Only traverse complete floors on one material layer. Walls, thin door panels and
    // overhead parts are resolved using the moving projection's actual collision faces.
    private AABB stand(BlockPos cell) {
        var state = view.cells.getBlockState(cell);
        if (!state.isCollisionShapeFullBlock(view.cells,cell)) return null;
        var target = view.map.project(Vec3.atCenterOf(cell).add(0,.5,0));
        var body = player.getBoundingBox().move(target.subtract(player.position()));
        var contact = surface.support(body,.18,.18);
        if (contact==null || !contact.cell().equals(cell)) return null;
        var adjusted = body.move(0,contact.point().y-body.minY,0);
        return surface.intersects(adjusted.deflate(EPS)) ? null : adjusted;
    }

    private boolean clear(AABB corridor) {
        var from = BlockPos.containing(corridor.minX,corridor.minY,corridor.minZ);
        var to = BlockPos.containing(corridor.maxX,corridor.maxY,corridor.maxZ);
        return world.isInWorldBounds(from) && world.isInWorldBounds(to)
                && world.getWorldBorder().isWithinBounds(corridor) && world.hasChunksAt(from,to)
                && world.noCollision(player,corridor.deflate(EPS));
    }

    private boolean walk(AABB from,AABB to) {
        var delta = to.getCenter().subtract(from.getCenter());
        if (delta.lengthSqr()>1.5*1.5 || !clear(from.minmax(to))) return false;
        int n = Math.max(1,(int)Math.ceil(delta.horizontalDistance()/.22));
        // At most seven short steps, each rising at most .10 plus a temporary .60 step-up.
        var local = view.within(from.minmax(to).inflate(.01,1.5,.01));
        var step = new Vec3(delta.x/n,-.0784,delta.z/n);
        var box = from;
        for (int i=0; i<n; i++) {
            var motion = local.collide(box,step,Math.min(.6,player.maxUpStep()),true);
            if (Math.abs(motion.x-step.x)>EPS || Math.abs(motion.z-step.z)>EPS
                    || motion.y<=step.y+EPS || motion.y>.10) return false;
            box = box.move(motion);
            if (local.intersects(box.deflate(EPS)) || local.support(box,EPS,EPS)==null) return false;
        }
        return Math.abs(box.minY-to.minY)<EPS;
    }

    private boolean open(AABB body) {
        if (surface.ladder(new Vec3(body.getCenter().x,body.minY,body.getCenter().z))) return false;
        if (body.maxY < view.bounds.maxY && surface.intersects(new AABB(body.minX,body.maxY,body.minZ,
                body.maxX,view.bounds.maxY+EPS,body.maxZ))) return false;
        for (int x=Mth.floor(body.minX); x<=Mth.floor(body.maxX); x++)
            for (int z=Mth.floor(body.minZ); z<=Mth.floor(body.maxZ); z++)
                if (world.getHeight(Heightmap.Types.WORLD_SURFACE,x,z)>body.maxY) return false;
        return true;
    }

    private Result search(SurfaceMotion.Support foot) {
        var actual = player.getBoundingBox().move(0,foot.point().y-player.getY(),0);
        var state = view.cells.getBlockState(foot.cell());
        if (!state.isCollisionShapeFullBlock(view.cells,foot.cell()) || !clear(actual)
                || surface.intersects(actual.deflate(EPS)))
            return new Result("请在完整地板中央站稳后再查。");
        // Test the footprint before snapping to a route node. In an open cell, standing
        // off-centre should never send the player backwards to the middle of that cell.
        if (open(actual)) return new Result("脚下已是露天甲板。",
                List.of(new Vec3(actual.getCenter().x,actual.minY,actual.getCenter().z)));
        var start = stand(foot.cell());
        if (start==null || !walk(actual,start))
            return new Result("请在完整地板中央站稳后再查。");
        var seen = new HashSet<BlockPos>();
        var queue = new ArrayDeque<Node>();
        seen.add(foot.cell());
        queue.add(new Node(foot.cell(),start,null,0));
        int attempts = 0;
        while (!queue.isEmpty()) {
            var here = queue.removeFirst();
            if (open(here.body)) return describe(here);
            if (here.depth>=RANGE) continue;
            for (var direction : DIRECTIONS) {
                var cell = here.floor.relative(direction);
                if (seen.contains(cell)) continue;
                if (view.cells.getBlockState(cell).isAir()) {
                    seen.add(cell);
                    continue;
                }
                if (++attempts>LIMIT) return new Result("附近通道复杂，未能确认出口。请换个位置再查。");
                var body = stand(cell);
                if (body!=null && !walk(here.body,body)) continue;
                seen.add(cell);
                if (body!=null) queue.addLast(new Node(cell,body,here,here.depth+1));
            }
        }
        return new Result("十二格内没找到同层步行出口。请检查门、地板和头顶净空。");
    }

    private Result describe(Node end) {
        var steps = new ArrayList<Vec3>();
        for (var node=end; node!=null; node=node.parent) {
            var box = node.body;
            steps.add(new Vec3(box.getCenter().x,box.minY,box.getCenter().z));
        }
        var path = List.copyOf(steps.reversed());
        if (path.size()==1) return new Result("向脚下方块中央移动即可到达露天甲板。",path);
        var delta = path.get(1).subtract(path.getFirst());
        long heading = Math.round(Math.atan2(delta.x,-delta.z)*4/Math.PI);
        var align = path.getFirst().distanceToSqr(player.position()) >= .09 ? "先站到格中央，再向" : "先向";
        return new Result("露天甲板约 "+end.depth+" 格。"+align+HEADINGS[(int)heading & 7]
                +"走，沿绿点前进。移动后可重查。",path);
    }
}
