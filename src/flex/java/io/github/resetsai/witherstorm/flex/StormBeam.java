package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import com.mojang.logging.LogUtils;
import io.github.resetsai.witherstorm.flex.motion.StormAim;
import io.github.resetsai.witherstorm.flex.motion.StormFrame;
import io.github.resetsai.witherstorm.flex.motion.StormScore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Light reaches the first known surface. Terrain warrants are cell-specific, even during a bounded surface peel. */
final class StormBeam {
    static final int HEADS = 3;

    private final BiFunction<ServerLevel, UUID, ServerPlayer> session;
    private final BiPredicate<ServerLevel, Integer> eyeDark;
    private final BiFunction<ServerLevel, Integer, StormEyeMask> eyeMask;
    StormBeam(BiFunction<ServerLevel, UUID, ServerPlayer> session) {
        this(session, StormEyeLedger::sample, true);
    }
    StormBeam(BiFunction<ServerLevel, UUID, ServerPlayer> session, BiPredicate<ServerLevel, Integer> eyeDark) {
        this.session = session;
        this.eyeDark = eyeDark;
        this.eyeMask = (world, head) -> eyeDark.test(world, head) ? StormEyeMask.UNVERIFIED : StormEyeMask.CLEAR;
    }
    static StormBeam withEyeMask(BiFunction<ServerLevel, UUID, ServerPlayer> session,
                                 BiFunction<ServerLevel, Integer, StormEyeMask> eyeMask) {
        return new StormBeam(session, eyeMask, true);
    }
    private StormBeam(BiFunction<ServerLevel, UUID, ServerPlayer> session,
                      BiFunction<ServerLevel, Integer, StormEyeMask> eyeMask, boolean ignored) {
        this.session = session;
        this.eyeMask = eyeMask;
        this.eyeDark = (world, head) -> eyeMask.apply(world, head).dark();
    }

    private record Order(ServerPlayer owner, BlockPos block, BlockState expected, StormScore.Cue cue, StormLift lift) {}
    private final ArrayList<UUID> abortedPeels = new ArrayList<>();
    private final Order[] orders = new Order[HEADS];
    private final StormPacket.Light[] lights = new StormPacket.Light[HEADS];
    private final BeamClaim claims = new BeamClaim();
    private int rrTurn;
    private int primaryHead;

    private static boolean validHead(int head) { return head >= 0 && head < HEADS; }
    static int groupOf(int head) { return 10 + head * 2; }

    StormPacket.Light light(int head) { return validHead(head) ? lights[head] : null; }
    BlockPos target(int head) { return validHead(head) && orders[head] != null ? orders[head].block : null; }
    boolean armed(int head) { return validHead(head) && orders[head] != null; }
    boolean claimedByOther(BlockPos pos, int group, long tick) { return claims.claimedByOther(pos, group, tick); }
    int claimCount() { return claims.size(); }
    int claimCount(long tick) { return claims.size(tick); }

    void reset(int head) {
        if (!validHead(head)) return;
        recordAbortedPeel(orders[head]);
        claims.releaseGroup(groupOf(head));
        orders[head] = null;
        lights[head] = null;
    }

    StormPacket.Light light() {
        StormPacket.Light primary = lights[primaryHead];
        if (primary != null) return primary;
        for (StormPacket.Light l : lights) if (l != null) return l;
        return null;
    }

    BlockPos target() {
        BlockPos primary = target(primaryHead);
        if (primary != null) return primary;
        for (int h = 0; h < HEADS; h++) if (orders[h] != null) return orders[h].block;
        return null;
    }

    boolean armed() {
        for (Order o : orders) if (o != null) return true;
        return false;
    }

    /** Pauses/aborts all active heads while retaining abortedPeels for post-pause release (e.g. world.noSave). */
    void reset() {
        for (int h = 0; h < HEADS; h++) reset(h);
        claims.clear();
        rrTurn = 0;
        primaryHead = 0;
    }

    /** Full reset for stage/work reset: clears active heads, claims, and pending abortedPeels. */
    void resetAll() {
        reset();
        abortedPeels.clear();
    }

    List<UUID> pendingAbortedPeels() {
        return abortedPeels.isEmpty() ? List.of() : List.copyOf(abortedPeels);
    }

    void clearAbortedPeels() {
        abortedPeels.clear();
    }

    private void recordAbortedPeel(Order shot) {
        if (shot != null && shot.lift != null && shot.lift.paid() > 0 && !shot.lift.done()) {
            for (UUID id : shot.lift.debitedIds()) {
                if (!abortedPeels.contains(id)) abortedPeels.add(id);
            }
            if (abortedPeels.size() > 256) {
                LogUtils.getLogger().warn("StormBeam abortedPeels queue reached cap; trimming oldest entries");
                abortedPeels.subList(0, abortedPeels.size() - 256).clear();
            }
        }
    }

    void arm(ServerPlayer owner, BlockPos target, StormScore.Cue cue) {
        arm(owner, target, cue, null);
    }

    void arm(ServerPlayer owner, BlockPos target, StormScore.Cue cue, StormLift lift) {
        var world = owner.serverLevel();
        int head = cue.lead();
        require(validHead(head), "光束头号越界");
        int group = groupOf(head);
        long now = world.getGameTime();
        require(orders[head] == null && cue.start() == now, "上次光束尚未结算或目标时钟不匹配");
        require(cue.beat() == StormScore.Beat.PULL && TendrilTrace.loaded(world, target)
                && owner.distanceToSqr(Vec3.atCenterOf(target)) <= 128. * 128, "目标须在附近的已激活区块");
        var mask = eyeMask.apply(world, head);
        String eyeErr = eyeBudgetFailure(mask, lift, mask.gain(0, 0), true);
        require(eyeErr == null, eyeErr);
        var expected = world.getBlockState(target);
        require((lift == null ? BeamExcavation.natural(expected) : StormLift.material(expected))
                && world.getBlockEntity(target) == null, "光束仅拆取已授权的实心材料");
        var request = new Order(owner, target.immutable(), expected, cue, lift);
        require(valid(world, request), "需要目标附近的主世界创造管理员");
        boolean claimed = lift == null
                ? claims.tryAcquire(request.block, group, now)
                : claims.tryAcquireAll(lift.cells(), group, now);
        require(claimed, "目标格已被其他光束占用");
        orders[head] = request;
        primaryHead = head;
    }

    private boolean valid(ServerLevel world, Order shot) {
        var p = shot.owner;
        double age = world.getGameTime() - shot.cue.start();
        return world.getServer().isSameThread() && world.getServer().overworld() == world
                && !eyeDark.test(world, shot.cue.lead())
                && p.serverLevel() == world && p.isAlive() && !p.isRemoved() && !p.hasDisconnected()
                && session.apply(world, p.getUUID()) == p && p.mayBuild()
                && age >= 0 && age <= 128 && p.isCreative() && p.hasPermissions(2)
                && p.distanceToSqr(Vec3.atCenterOf(shot.block)) <= 128. * 128 && !world.noSave
                && TendrilTrace.loaded(world, shot.block) && world.getBlockState(shot.block) == shot.expected
                && world.getBlockEntity(shot.block) == null && (shot.lift == null || shot.lift.safe(world, p));
    }

    private static String eyeBudgetFailure(StormEyeMask mask, StormLift lift, double gain, boolean arming) {
        if (mask.dark()) return arming ? "该眼已失能，请修复后重新授权" : "该眼已失能，结束拆取";
        if (lift != null) {
            int effBudget = BeamSlab.effectiveBudget(lift.budget, gain);
            if (lift.resistance >= effBudget) {
                return "眼缘缺损导致牵引受力不足 (" + lift.resistance + "/" + effBudget
                        + (arming ? ")，请修复后重新授权" : ")，结束拆取");
            }
        }
        return null;
    }

    private double slabGain(ServerLevel world, StormFrame frame, StormPacket state, int head,
                            StormLift lift, Vec3 source, Vec3 direction, double length) {
        var mask = eyeMask.apply(world, head);
        if (mask.dark()) return 0.0;
        if (lift == null) return mask.gain(0, 0);
        var volume = StormLightShape.sample(frame, head, Math.max(length, 1.0), false,
                state.divisor(), new org.joml.Matrix4f(), 0, 0, 0, true);
        double minGain = 1.0;
        for (var cell : lift.cells()) {
            var line = Vec3.atCenterOf(cell).subtract(source);
            double along = line.dot(direction);
            var radial = line.subtract(direction.scale(along));
            minGain = Math.min(minGain, mask.sectorGain(volume, radial.x, radial.y, radial.z, along));
        }
        return minGain;
    }

    private static Vec3 vec(Vector3dc v) { return new Vec3(v.x(), v.y(), v.z()); }

    static StormRay cast(ServerLevel world, Vec3 source, Vec3 direction, double length,
                         StormFrame frame, int head, int divisor, StormWindow window) {
        var ray = StormRay.cast(world, source, direction, length, frame);
        double epsilon = 1.e-4;
        if (ray.length() * divisor <= epsilon) return StormRay.CLOSED;
        var eye = frame.eye(head);
        var axis = new Vector3d(direction.x, direction.y, direction.z);
        var material = window.beam(frame, new Vector3d(eye).fma(epsilon, axis),
                eye.fma(ray.length() * divisor, axis));
        if (material.clear()) return ray;
        if (material.hit() == null) return StormRay.CLOSED;
        return new StormRay((epsilon + material.hit().distance()) / divisor, null, true);
    }

    List<TendrilCut.Receipt> update(ServerLevel world, StormFrame frame, StormPacket state, TendrilCut cut,
                                    StormWindow window) {
        return update(world, frame, state, cut, window, true);
    }

    List<TendrilCut.Receipt> update(ServerLevel world, StormFrame frame, StormPacket state, TendrilCut cut,
                                    StormWindow window, boolean allowDebit) {
        Arrays.fill(lights, null);
        long now = world.getGameTime();
        var cue = state.current(state.serverTime());
        int lead = cue.lead();
        if (validHead(lead) && (orders[lead] != null || !armed())) primaryHead = lead;

        for (int h = 0; h < HEADS; h++) {
            Order shot = orders[h];
            if (shot == null) continue;
            boolean primaryMismatch = h == state.cue().lead()
                    && (!shot.cue.equals(state.cue()) || !shot.block.equals(state.focus()));
            if (!valid(world, shot) || primaryMismatch) {
                report(shot, "已取消，目标、授权或原方块变化");
                reset(h);
            }
        }
        if (frame.action() == null || cue.discharge()
                || (cue.beat() != StormScore.Beat.PULL && cue.beat() != StormScore.Beat.SWEEP)) {
            return List.of();
        }
        for (int h = 0; h < HEADS; h++) {
            if (orders[h] != null) claims.renewGroup(groupOf(h), now);
        }

        List<TendrilCut.Receipt> receipts = List.of();
        boolean debitClaimed = !allowDebit || cut.debitUsed(now);
        int start = rrTurn;
        for (int i = 0; i < HEADS; i++) {
            int head = (start + i) % HEADS;
            if (eyeDark.test(world, head)) continue;
            double power = frame.action().head(head).power();
            if (!(power > 0)) continue;
            Order shot = orders[head];
            if (head != lead && shot == null) continue;

            var source = Vec3.atLowerCornerOf(state.origin()).add(vec(frame.eye(head)).scale(1. / state.divisor()));
            var direction = vec(frame.forward(head));
            double length = 4200. / state.divisor();
            BlockPos focus = shot != null ? shot.block : state.focus();
            if (focus != null) {
                length = Math.min(StormRay.MAX, Math.max(length, source.distanceTo(Vec3.atCenterOf(focus)) + 1));
            }
            var ray = cast(world, source, direction, length, frame, head, state.divisor(), window);
            if (ray.length() > 1.e-4) {
                lights[head] = new StormPacket.Light(head, ray.length(), false);
            }
            if (shot == null || power < .95) continue;
            var target = StormPacket.target(shot.block, state.origin(), state.divisor());
            var alignment = StormAim.measure(frame, head, target);
            if (!alignment.within(1.e-4 * state.divisor())) continue;

            if (debitClaimed) {
                if (shot.lift != null) {
                    if (allowDebit) shot.lift.markDeferred(now);
                    else shot.lift.deferThrottle(now);
                }
                continue;
            }
            var headReceipts = strikeHead(world, frame, state, cut, window, head, shot, source, direction, length, ray);
            if (cut.debitUsed(now) || !headReceipts.isEmpty()) {
                debitClaimed = true;
                rrTurn = (head + 1) % HEADS;
                receipts = headReceipts;
            }
        }
        return receipts;
    }

    private List<TendrilCut.Receipt> strikeHead(ServerLevel world, StormFrame frame, StormPacket state,
                                                TendrilCut cut, StormWindow window, int head, Order shot,
                                                Vec3 source, Vec3 direction, double length, StormRay ray) {
        int group = groupOf(head);
        orders[head] = null;
        String eyeErr = eyeBudgetFailure(eyeMask.apply(world, head), shot.lift,
                slabGain(world, frame, state, head, shot.lift, source, direction, length), false);
        if (eyeErr != null) {
            recordAbortedPeel(shot);
            claims.releaseGroup(group);
            report(shot, eyeErr);
            return List.of();
        }
        if (ray.stopped() || !shot.block.equals(ray.block())) {
            if (shot.lift != null && shot.lift.absorbStall()) {
                orders[head] = shot;
                return List.of();
            }
            recordAbortedPeel(shot);
            claims.releaseGroup(group);
            report(shot, "光束被拦截，未取走材料");
            return List.of();
        }
        var cell = shot.lift == null ? shot.block : shot.lift.next();
        if (claims.claimedByOther(cell, group, world.getGameTime())) {
            if (shot.lift != null) shot.lift.markDeferred(world.getGameTime());
            orders[head] = shot;
            return List.of();
        }
        boolean central = cell.equals(shot.block);
        var aim = (shot.lift == null ? Vec3.atCenterOf(cell) : shot.lift.paymentPoint()).subtract(source);
        var axis = central ? direction : aim.normalize();
        double range = length;
        double reach = central ? range : aim.length() + .01;
        if (axis.dot(direction) < .9988 || reach > StormRay.MAX) {
            recordAbortedPeel(shot);
            claims.releaseGroup(group);
            report(shot, "牵引面离开光轴，结束拆取");
            return List.of();
        }
        var edge = central ? ray : cast(world, source, axis, reach, frame, head, state.divisor(), window);
        var sweep = edge.last(source, axis);
        var touch = shot.lift == null ? null : TendrilTrace.first(world, sweep);
        if (edge.stopped() || !cell.equals(edge.block()) || shot.lift != null
                && (touch == null || touch.face() != shot.lift.nextFace())) {
            if (shot.lift != null && shot.lift.absorbStall()) {
                orders[head] = shot;
                return List.of();
            }
            recordAbortedPeel(shot);
            claims.releaseGroup(group);
            report(shot, "牵引面受遮挡或朝向改变，结束拆取");
            return List.of();
        }
        boolean settled = false;
        try {
            cut.aperture(shot.owner, head, cell, () -> valid(world, shot)
                    && eyeBudgetFailure(eyeMask.apply(world, head), shot.lift,
                            slabGain(world, frame, state, head, shot.lift, source, direction, length), false) == null
                    && ray.equals(cast(world, source, direction, range, frame, head, state.divisor(), window))
                    && (central || edge.equals(cast(world, source, axis, reach, frame, head, state.divisor(), window))),
                    shot.lift);
            var receipt = cut.tick(world, group, List.of(sweep));
            if (!receipt.isEmpty()) {
                lights[head] = new StormPacket.Light(head, ray.length(), true);
                claims.release(receipt.getFirst().source(), group);
                if (shot.lift != null) {
                    shot.lift.acknowledge(receipt.getFirst(), world.getGameTime());
                    if (!shot.lift.done()) {
                        orders[head] = shot;
                        settled = true;
                        return receipt;
                    }
                }
                claims.releaseGroup(group);
                settled = true;
            } else {
                recordAbortedPeel(shot);
                claims.releaseGroup(group);
                settled = true;
            }
            report(shot, receipt.isEmpty() ? "已瞄准，方块保护或地形条件不允许拆取" : "命中授权格，材料进入交付记录");
            return receipt;
        } finally {
            cut.stop(group);
            if (!settled) {
                recordAbortedPeel(shot);
                claims.releaseGroup(group);
            }
        }
    }

    private void report(Order shot, String message) {
        if (shot.lift != null) message += " · " + shot.lift.status();
        if (!shot.owner.hasDisconnected()) shot.owner.sendSystemMessage(Component.literal("光束 · " + message));
        LogUtils.getLogger().info("STORM_STRIKE head={} cell={} result={}",
                shot.cue.lead(), shot.block.toShortString(), message);
    }
}
