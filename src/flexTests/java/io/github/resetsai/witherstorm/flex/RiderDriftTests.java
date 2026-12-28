package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayDeque;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Actual arm and solver, deterministic standing-player inputs. No artificial player in the world. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class RiderDriftTests {
    private static final Vec3 HOME = new Vec3(42.5, 1, 3);

    private static AABB standing(ProjectedGrid view) {
        var p = view.map.project(HOME);
        var box = AABB.ofSize(p.add(0, .9, 0), .6, 1.8, .6);
        var contact = new SurfaceMotion(view).support(box, .2, .2);
        if (contact == null) throw new AssertionError("Missing starting surface");
        return box.move(0, contact.point().y - box.minY, 0);
    }

    private static double drift(ProjectedGrid view, AABB body) {
        return view.map.project(HOME).subtract(body.getCenter()).horizontalDistance();
    }

    private static final class Rider {
        final int gap;
        ProjectedGrid previous;
        AABB box;
        double vy = -.08 * .98, peak, wavePeak;
        boolean grounded = true;
        int moves, lost, missed, overlaps, replays, rejected, rawOverlap;

        Rider(int gap, ProjectedGrid start) {
            this.gap = gap;
            previous = start;
            box = standing(start);
        }

        // The player still ticks against its last received deck between pose batches.
        void gravity(SurfaceMotion surface) {
            var motion = surface.collide(box, new Vec3(0, vy, 0), .6, grounded);
            box = box.move(motion);
            grounded = vy < 0 && motion.y > vy;
            vy = ((grounded ? 0 : vy) - .08) * .98;
            if (!grounded) lost++;
            if (surface.intersects(box.deflate(1e-5))) overlaps++;
        }

        void advance(int frame, FlexRig rig) {
            if (frame % gap != 0) {
                gravity(new SurfaceMotion(previous));
                return;
            }
            var next = rig.projected();
            var old = box;
            var surface = new SurfaceMotion(next);
            var expected = next.map.project(HOME).subtract(previous.map.project(HOME));
            var delta = grounded ? SurfaceMotion.carry(previous, next, box) : Vec3.ZERO;
            if (delta.lengthSqr() < 1e-16) {
                if (expected.length() > .001) missed++;
                delta = new Vec3(0, surface.footLift(box), 0);
            }
            if (surface.intersects(old.deflate(.003)) && surface.footLift(old) <= 0) rawOverlap++;
            box = box.move(delta);
            gravity(surface);
            var offset = drift(next, box);
            peak = Math.max(peak, offset);
            if (frame < 240) wavePeak = Math.max(wavePeak, offset);
            if (frame % 30 == 0) {
                replays++;
                if (!rig.rides.matches(old, box.getCenter().subtract(old.getCenter()), .6)) {
                    if (frame <= 240) throw new AssertionError("Rejected wave carry at gap=" + gap + " frame=" + frame);
                    if (rejected < 3) LogUtils.getLogger().info("DRIFT_HISTORY gap={} frame={} move={} support={}",
                            gap, frame, delta, surface.support(box, 1e-5, 1e-5) != null);
                    rejected++;
                }
            }
            moves++;
            previous = next;
        }
    }

    // Isolate the passenger-specific branch of SweepGuard in the otherwise empty test area.
    private static boolean waiting(ProjectedGrid a, ProjectedGrid b, AABB raw) {
        var old = new SurfaceMotion(a);
        var foot = old.support(raw, .045, .045);
        if (foot == null) return false;
        var settled = raw.move(0, foot.point().y - raw.minY, 0);
        var delta = SurfaceMotion.carry(a, b, settled);
        var next = new SurfaceMotion(b);
        return delta.lengthSqr() > 1e-14 && next.intersects(raw.deflate(.003)) && next.footLift(raw) <= 0;
    }

    // Send six actual advances with one extra repeated server pose. Compare a lost horizontal
    // update with a contact replay. This negative control must never become a reason to bypass a wall.
    private static boolean delayed(GameTestHelper h, ArrayDeque<ProjectedGrid> frames, int frame) {
        var all = frames.toArray(ProjectedGrid[]::new);
        var start = all[0];
        var now = all[6];
        var next = all[7];
        var box = standing(start);
        double error = drift(now, box);
        if (error < .55 || error > .7) return false;
        var surface = new SurfaceMotion(now);
        var stale = box.move(0, surface.footLift(box), 0);
        stale = stale.move(surface.collide(stale, new Vec3(0, -.08 * .98, 0), .6, true));
        if (surface.intersects(stale.deflate(1e-5)) || !waiting(now, next, stale)) return false;
        var history = new RideHistory();
        var repeated = new RideHistory();
        var replay = box;
        for (int i = 0; i <= 6; i++) {
            history.accept(all[i]);
            repeated.accept(all[i]);
            if (i == 3) repeated.accept(all[i]);
            if (i == 0) continue;
            var delta = SurfaceMotion.carry(all[i-1], all[i], replay);
            h.assertTrue(!SweepGuard.hits(all[i-1], all[i], replay.deflate(.003), delta),
                    "Blocked replay segment " + i);
            replay = replay.move(delta);
        }
        var delta = replay.getCenter().subtract(box.getCenter());
        var direct = box.move(SurfaceMotion.carry(start, now, box));
        boolean accepted = repeated.matches(box, delta, .6);
        h.assertTrue(accepted && history.matches(box, delta, .6) && !waiting(now, next, replay)
                && drift(now, replay) < .001 && drift(now, direct) < .001,
                "Could not replay six safe material movements");
        LogUtils.getLogger().info("DRIFT_PAUSE from={} to={} advances=6 duplicate=1 lateralLost={} replay={} "
                + "direct={} historyWithPause={} waitIfLost=true waitAfterReplay=false",
                frame - 7, frame - 1, error, drift(now, replay), drift(now, direct), accepted);
        return true;
    }

    @GameTest(template = "joint", timeoutTicks = 1300)
    public static void waveRider(GameTestHelper h) {
        new RigFixture(h, 94, true) {
            int age;
            Rider[] riders;
            double waveTravel, rise, startY;
            final ArrayDeque<ProjectedGrid> recent = new ArrayDeque<>();
            final RideHistory maximum = new RideHistory();
            ProjectedGrid start, arrival;
            boolean pause;

            void boundary(ProjectedGrid view, int frame) {
                if (frame == 50) start = view;
                maximum.accept(view);
                if (frame == 55) for (int repeat = 0; repeat < 6; repeat++) maximum.accept(view);
                if (frame == 60) arrival = view;
                if (frame != 63) return;
                // Ten real moves, six frozen versions, then three more real moves before the report arrives.
                var box = standing(start);
                var delta = SurfaceMotion.carry(start, arrival, box);
                h.assertTrue(delta.length() > .5 && delta.length() <= 1.5 && drift(arrival, box.move(delta)) < .001
                        && drift(view, box.move(delta)) > .1
                        && maximum.matches(box, delta, .6), "Failed full bounded contact replay");
                LogUtils.getLogger().info("DRIFT_WINDOW motions=10 versions=16 lag=3 distance={} accepted=true", delta.length());
            }

            @Override boolean sample() {
                int frame = ++age - 36;
                var view = rig.projected();
                if (frame < 0) return false;
                h.assertTrue(rig.obstacle() == null && view.map.safe(), "Unexpected obstruction at " + frame + " " + rig.status());
                var tip = view.map.project(HOME);
                if (frame == 0) {
                    riders = new Rider[]{new Rider(1, view), new Rider(2, view), new Rider(3, view),
                            new Rider(6, view), new Rider(10, view)};
                    startY = tip.y;
                    rig.setTarget("wave", 16);
                    return false;
                }
                for (var rider : riders) rider.advance(frame, rig);
                if (frame >= 50 && frame <= 63) boundary(view, frame);
                if (frame < 240) waveTravel = Math.max(waveTravel, Math.abs(tip.z - anchor.getZ() - 3));
                rise = Math.max(rise, Math.abs(tip.y - startY));
                if (!pause && frame >= 50 && frame <= 180) {
                    recent.addLast(view);
                    if (recent.size() == 8) {
                        pause = delayed(h, recent, frame);
                        recent.removeFirst();
                    }
                }
                if (frame == 180) h.assertTrue(rig.controlCount() == 9 && rig.waveAmplitude() == 16,
                        "Did not reach the 16-degree travelling wave");
                if (frame == 240) rig.setTarget("wave", 0);
                if (frame == 390) rig.setTarget("shift", 2);
                if (frame == 438) {
                    h.assertTrue(tip.z - anchor.getZ() - 3 > 1.7, "Missing shift");
                    rig.setTarget("shift", 0);
                }
                if (frame == 492) rig.setTarget("bend", 18);
                if (frame == 558) {
                    h.assertTrue(rig.pose().yaw() > 15, "Missing bend");
                    rig.setTarget("pitch", 8);
                }
                if (frame == 630) {
                    h.assertTrue(tip.y - startY > 2, "Missing lift");
                    rig.setTarget("pitch", -8);
                }
                if (frame == 738) {
                    h.assertTrue(tip.y - startY < -2, "Missing descent");
                    rig.setTarget("pitch", 0);
                }
                if (frame == 804) rig.setTarget("bend", 0);
                if (frame < 900) return false;
                for (var rider : riders) {
                    LogUtils.getLogger().info("RIDER_DRIFT gap={} moves={} peak={} wavePeak={} final={} lost={} missed={} overlap={} "
                            + "rejected={}/{} rawOverlap={} waveTravel={} rise={}", rider.gap, rider.moves,
                            rider.peak, rider.wavePeak, drift(view, rider.box), rider.lost, rider.missed, rider.overlaps,
                            rider.rejected, rider.replays, rider.rawOverlap, waveTravel, rise);
                }
                h.assertTrue(waveTravel > 7 && rise > 2 && pause, "Insufficient physical motion or no stale-contact control");
                for (var rider : riders) h.assertTrue(rider.peak < .001 && rider.lost == 0 && rider.overlaps == 0
                        && rider.missed == 0 && rider.replays == 30 && rider.rejected == 0, "Rider drift at gap " + rider.gap);
                return true;
            }
        }.run(1240);
    }
}
