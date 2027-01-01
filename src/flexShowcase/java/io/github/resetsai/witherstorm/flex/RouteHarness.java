package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.showcase.ShowcaseDirector;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Test-only camera steering and read-only server audit. Input still uses the normal client key mappings. */
@EventBusSubscriber(modid="witherstorm", value=Dist.CLIENT)
public final class RouteHarness {
    private static int checked;
    private static long inspected;

    // Sample at the exact same instant as TRACE, after scheduling on the integrated server.
    // Reading the raw flag and distance separately avoids changing the player's movement.
    private static void contact(net.minecraft.server.level.ServerPlayer player, int tick) {
        var rig = FlexRig.find(player.serverLevel());
        if (rig == null || !rig.active()) return;
        var body = player.getBoundingBox();
        double closest = Double.POSITIVE_INFINITY;
        int age = 0, nearest = -1;
        var here = new SurfaceMotion(rig.projected());
        var foot = here.support(body,.24,.24);
        for (var grid : rig.recent) {
            var anchor = new SurfaceMotion(grid).support(body,.24,.24);
            if (anchor != null && Math.abs(body.minY-anchor.point().y) < closest) {
                closest = Math.abs(body.minY-anchor.point().y);
                nearest = age;
            }
            age++;
        }
        LogUtils.getLogger().info("FLEX_CONTACT tick={} v={} ground={} below={} fall={} dy={} gap={} nearest={} age={} cell={}",
                tick,rig.version(),player.onGround(),player.verticalCollisionBelow,player.fallDistance,
                player.getDeltaMovement().y,foot == null ? Double.NaN : body.minY-foot.point().y,
                closest,nearest,foot == null ? "none" : foot.cell().toShortString());
    }

    @SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.LOWEST)
    public static void verifyGrip(ClientTickEvent.Post event) {
        if (!Boolean.getBoolean("witherstorm.showcase")) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.getSingleplayerServer() == null) return;
        var view = Replica.get(mc.level);
        if (view == null || view.cargo == null || inspected == view.version) return;
        inspected = view.version;
        var cargo = view.cargo;
        var e = mc.level.getEntity(cargo.entity());
        var item = e instanceof net.minecraft.world.entity.item.ItemEntity i ? i : null;
        boolean match = item != null && item.getUUID().equals(cargo.id());
        boolean contact = match && GripSeat.find(view.grid,Connectivity.analyze(view.grid.cells,true),item.getBoundingBox()) != null;
        LogUtils.getLogger().info("FLEX_CLIENT_GRIP id={} v={} item={} match={} count={} gap={} contact={} y={}",
                view.id,view.version,cargo.id(),match,match ? item.getItem().getCount() : -1,
                match ? item.position().distanceTo(cargo.feet()) : -1,contact,cargo.feet().y);
    }

    @SubscribeEvent
    public static void sample(ClientTickEvent.Pre event) {
        var mc = Minecraft.getInstance();
        var server = mc.getSingleplayerServer();
        if (!Boolean.getBoolean("witherstorm.showcase") || server == null || server.isPublished()
                || !server.getWorldData().getLevelName().startsWith("Showcase-") || mc.level == null || mc.player == null) return;
        if (ShowcaseDirector.sampleContact == null) ShowcaseDirector.sampleContact = RouteHarness::contact;
        if (ShowcaseDirector.sampleBeams == null) ShowcaseDirector.sampleBeams = () -> {
            var snap = StormLightView.snapshot();
            return new ShowcaseDirector.BeamSnapshot(snap.count(), snap.headMask(), snap.frame(), snap.gameTick(),
                    String.format(java.util.Locale.ROOT, "h0=%.2f/%.2f h1=%.2f/%.2f h2=%.2f/%.2f",
                            snap.p0(), snap.b0(), snap.p1(), snap.b1(), snap.p2(), snap.b2()));
        };
        var view = Replica.get(mc.level);
        ShowcaseDirector.volumeReady = view != null && !view.grid.cells.occupied().isEmpty();
        if (ShowcaseDirector.tracked != null && view != null && mc.screen == null) {
            var delta = view.grid.map.project(ShowcaseDirector.tracked).subtract(mc.player.getEyePosition());
            mc.player.setYRot((float)Math.toDegrees(Math.atan2(-delta.x,delta.z)));
            mc.player.setYHeadRot(mc.player.getYRot());
            mc.player.setXRot((float)Math.toDegrees(-Math.atan2(delta.y,delta.horizontalDistance())));
        }
        if (checked == ShowcaseDirector.audit) return;
        int n = checked = ShowcaseDirector.audit;
        var id = mc.player.getUUID();
        server.execute(() -> {
            var p = server.getPlayerList().getPlayer(id);
            var rig = FlexRig.find(server.overworld());
            var grid = server.getLevel(Workshop.KEY);
            if (p == null || grid == null || rig == null || !rig.active()) {
                LogUtils.getLogger().warn("FLEX_AUDIT unavailable step={}",n);
                return;
            }
            int cargo = 0, chest = 0, wall = 0;
            for (int i = 3; i <= 8; i++) {
                if (grid.getBlockEntity(rig.origin().offset(i,1,4)) instanceof Container c) {
                    cargo += c.countItem(Items.DIAMOND);
                    if (i == 8) chest = c.countItem(Items.DIAMOND);
                }
            }
            for (int i = 1; i <= 2; i++) {
                if (grid.getBlockState(rig.origin().offset(9,i,2)).is(Blocks.DEEPSLATE_BRICKS)) wall++;
            }
            var hit = Aim.pick(p,rig.projected());
            if (!rig.arm()) {
                var pad = rig.origin().offset(7,1,3);
                var plate = grid.getBlockState(pad);
                var bulb = grid.getBlockState(pad.east());
                if (bulb.is(Blocks.IRON_DOOR) || bulb.is(Blocks.OAK_DOOR)) {
                    var local = new BlockPos(8,1,3);
                    var upper = grid.getBlockState(pad.east().above());
                    var expected = bulb.setValue(net.minecraft.world.level.block.DoorBlock.HALF,
                            net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER);
                    var body = p.getBoundingBox();
                    var surface = new SurfaceMotion(rig.projected());
                    var support = surface.supportAtCentre(body,.06,.06);
                    var point = support == null ? null : support.local();
                    LogUtils.getLogger().info("FLEX_GATE step={} v={} clientV={} pair={} replicated={} feet={} "
                                    +"occupied={} intersect={} blocked={} doors={} survival={} grid={}",
                            n,rig.version(),view == null ? -1 : view.version,upper==expected,
                            view != null && rig.id().equals(view.id) && view.grid.cells.getBlockState(local)==bulb
                                    && view.grid.cells.getBlockState(local.above())==upper,
                            point,DoorSafety.occupied(rig,server.overworld(),local,bulb,false),
                            surface.intersects(body.deflate(.005)),rig.obstacle(),
                            p.getInventory().countItem(bulb.getBlock().asItem()),
                            p.gameMode.getGameModeForPlayer()==net.minecraft.world.level.GameType.SURVIVAL,
                            grid.dimension().location());
                }
                if (plate.is(Blocks.STONE_PRESSURE_PLATE) || bulb.is(Blocks.REDSTONE_LAMP))
                    LogUtils.getLogger().info("FLEX_PAD step={} plate={} next={} base={} strength={} held={}",
                            n,plate,bulb,grid.getBlockState(pad.below()),grid.getBestNeighborSignal(pad.east()),
                            p.getInventory().countItem(Items.STONE_PRESSURE_PLATE));
            }
            LogUtils.getLogger().info("FLEX_AUDIT step={} id={} v={} angle={} player={} feet={} ground={} wall={} "
                            +"cargo={} chest={} diamonds={} bricks={} menu={} aim={}",n,rig.id(),rig.version(),
                    rig.pose().yaw(),p.getGameProfile().getName(),p.position(),p.onGround(),wall,cargo,chest,
                    p.getInventory().countItem(Items.DIAMOND),p.getInventory().countItem(Items.DEEPSLATE_BRICKS),
                    p.containerMenu instanceof ChestMenu,hit == null ? "miss" : hit.pos().toShortString());
            if (p.containerMenu instanceof net.minecraft.world.inventory.FurnaceMenu oven)
                LogUtils.getLogger().info("FLEX_OVEN step={} in={} fuel={} output={} gold={} xp={}",n,
                        oven.getSlot(0).getItem(), oven.getSlot(1).getItem(), oven.getSlot(2).getItem(),
                        p.getInventory().countItem(Items.GOLD_INGOT),p.totalExperience);
            LogUtils.getLogger().info("FLEX_STATE step={} status={} tip={} growth={}",n,rig.status(),
                    rig.projected().map.project(rig.arm() ? 44 : 12,.5,3),rig.growth.status());
        });
    }
}
