package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class LooseItemFlowTests {
    private abstract static class Site extends RigFixture {
        final LooseItemFlow flow = new LooseItemFlow();
        final List<ItemEntity> drops = new ArrayList<>();
        final Vec3 center;
        int elapsed;

        Site(GameTestHelper h,int index) {
            super(h,index);
            center = Vec3.atCenterOf(anchor.offset(4,16,3));
        }

        ItemEntity drop(Vec3 at,ItemStack stack) {
            var item = new ItemEntity(world,at.x,at.y-.125,at.z,stack,0,0,0);
            h.assertTrue(world.addFreshEntity(item),"Cannot add test item");
            drops.add(item);
            return item;
        }

        ServerPlayer fullPlayer(boolean creative) {
            var player = PlayerFixture.make(world,creative ? "FlowCreative" : "FlowSurvival");
            if (creative) player.setGameMode(GameType.CREATIVE);
            var inv = player.getInventory();
            for (int i=0;i<inv.items.size();i++) inv.setItem(i,new ItemStack(Items.DIRT,64));
            return player;
        }

        LooseItemFlow.Report runFlow() {
            return flow.tick(world,List.of(center),i -> true,(from,to,box) -> true);
        }

        @Override void cleanup() {
            flow.clear();
            drops.forEach(i -> { if (i.isAlive()) i.discard(); });
        }
    }

    @GameTest(batch="loose",template="joint",timeoutTicks=500)
    public static void creativeCapacity(GameTestHelper h) {
        new Site(h,261) {
            @Override boolean sample() {
                var player = fullPlayer(true);
                var other = PlayerFixture.make(world,"NotOwner");
                var inv = player.getInventory();
                var stack = new ItemStack(Items.DIAMOND_SWORD);
                stack.setDamageValue(17);
                stack.set(DataComponents.CUSTOM_NAME,Component.literal("Named Sword"));
                var before = stack.copy();
                var sword = drop(center.add(2,0,0),stack);
                sword.setTarget(player.getUUID());
                sword.setThrower(player);
                var gems = drop(center.add(-2,0,0),new ItemStack(Items.DIAMOND,7));
                var unaffected = drop(center.add(0,0,6),new ItemStack(Items.GOLD_INGOT,7));
                h.assertTrue(runFlow().active()==2 && flow.controls(sword) && flow.controls(gems),"Missing equipment");
                h.assertTrue(!EventHooks.fireItemPickupPre(unaffected,player).canPickup().isFalse(),
                        "Unrelated vanilla pickup was intercepted");
                unaffected.playerTouch(player);
                boolean vanillaLoss = !unaffected.isAlive() && inv.countItem(Items.GOLD_INGOT)==0;
                sword.playerTouch(other);
                sword.playerTouch(player);
                gems.playerTouch(player);
                h.assertTrue(sword.isAlive() && gems.isAlive() && ItemStack.matches(before,sword.getItem())
                        && gems.getItem().getCount()==7 && other.getInventory().countItem(Items.DIAMOND_SWORD)==0,
                        "Creative overflow or ownership failure");
                var tag = new CompoundTag();
                sword.addAdditionalSaveData(tag);
                h.assertTrue(player.getUUID().equals(tag.getUUID("Thrower")) && player.getUUID().equals(sword.getTarget()),
                        "Changed owner");
                inv.setItem(1,new ItemStack(Items.DIAMOND,63));
                gems.playerTouch(player);
                h.assertTrue(gems.isAlive() && gems.getItem().getCount()==7 && inv.getItem(1).getCount()==63,
                        "Partial creative insertion destroyed the remainder");
                inv.setItem(40,new ItemStack(Items.DIAMOND,58));
                gems.playerTouch(player);
                inv.setItem(2,ItemStack.EMPTY);
                sword.playerTouch(player);
                h.assertTrue(!gems.isAlive() && inv.getItem(1).getCount()==64 && inv.getItem(40).getCount()==64
                        && !sword.isAlive() && ItemStack.matches(before,inv.getItem(2)),"Complete pickup failed");
                LogUtils.getLogger().info("LOOSE_CREATIVE vanillaLoss={} protected=7 partial=0 full=7 swordDamage=17 owner=ok",vanillaLoss);
                return true;
            }
        }.run(450);
    }

    @GameTest(batch="loose",template="joint",timeoutTicks=500)
    public static void survivalRemainder(GameTestHelper h) {
        new Site(h,262) {
            ItemEntity cargo;
            ServerPlayer player;
            @Override boolean sample() {
                int t = ++elapsed;
                if (t==1) {
                    player = fullPlayer(false);
                    player.getInventory().setItem(1,new ItemStack(Items.CARROT,60));
                    cargo = drop(center.add(2,0,0),new ItemStack(Items.CARROT,7));
                }
                runFlow();
                if (t==1) {
                    h.assertTrue(flow.controls(cargo),"No food in flow");
                    cargo.playerTouch(player);
                }
                h.assertTrue(cargo.isAlive() && cargo.getItem().getCount()==3 && player.getInventory().countItem(Items.CARROT)==64,
                        "Bad partial pickup");
                if (t>1) h.assertTrue(!flow.controls(cargo),"Ignored pickup remainder");
                if (t<6) return false;
                player.getInventory().setItem(2,ItemStack.EMPTY);
                cargo.playerTouch(player);
                h.assertTrue(!cargo.isAlive() && player.getInventory().countItem(Items.CARROT)==67,"Lost remainder");
                LogUtils.getLogger().info("LOOSE_SURVIVAL before=60 pickup=4 remainder=3 after=67");
                return true;
            }
        }.run(450);
    }

    @GameTest(batch="loose",template="joint",timeoutTicks=500)
    public static void reelBack(GameTestHelper h) {
        new Site(h,263) {
            ItemEntity cargo;
            FishingHook hook;
            ServerPlayer player;
            Vec3 impulse;
            double distance;
            int retrieved;

            @Override boolean sample() {
                int t = ++elapsed;
                if (t==1) {
                    cargo = drop(center.add(2.8,0,0),new ItemStack(Items.IRON_HELMET));
                    player = PlayerFixture.make(world,"Angler");
                    player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.FISHING_ROD));
                    PlayerFixture.look(player,center.add(-1,0,0),cargo.position());
                    runFlow();
                    h.assertTrue(flow.controls(cargo),"Failed initial steering");
                    // Set only the initial cast trajectory. Vanilla resolves the hit, line and retrieval.
                    hook = new FishingHook(player,world,0,0);
                    hook.setPos(center.add(1.8,0,0));
                    hook.setDeltaMovement(1.4,0,0);
                    h.assertTrue(world.addFreshEntity(hook),"No line");
                    return false;
                }
                if (retrieved==0) {
                    if (hook.getHookedIn()!=cargo) {
                        h.assertTrue(t<5,"Cast missed actual item");
                        return false;
                    }
                    if (t>=6) {
                        impulse = cargo.getDeltaMovement().add(player.position().subtract(hook.position()).scale(.1));
                        distance = cargo.distanceTo(player);
                        h.assertTrue(hook.retrieve(player.getMainHandItem())==3,"Vanilla retrieval failed");
                        retrieved = t;
                    }
                }
                runFlow();
                h.assertTrue(!flow.controls(cargo) && cargo.isAlive(),"Overrode fishing line");
                if (retrieved==t) h.assertTrue(cargo.getDeltaMovement().distanceTo(impulse)<1e-8,"Overrode pull");
                if (retrieved==0 || t<retrieved+3) return false;
                h.assertTrue(cargo.distanceTo(player)<distance-.4 && cargo.getItem().is(Items.IRON_HELMET)
                        && cargo.getAge()>=6,"No actual retrieval movement");
                LogUtils.getLogger().info("LOOSE_ROD before={} after={} retrievalTick={} itemAge={}",
                        distance,cargo.distanceTo(player),retrieved,cargo.getAge());
                return true;
            }

            @Override void cleanup() {
                if (hook!=null && hook.isAlive()) hook.discard();
                super.cleanup();
            }
        }.run(450);
    }

    @GameTest(batch="loose",template="joint",timeoutTicks=500)
    public static void hopperRemainder(GameTestHelper h) {
        new Site(h,264) {
            final BlockPos hopper = BlockPos.containing(center).east(2).below();
            ItemEntity cargo;
            Container inventory;
            int partial;

            @Override boolean sample() {
                int t = ++elapsed;
                if (t==1) {
                    cargo = drop(center.add(2,0,0),new ItemStack(Items.IRON_INGOT,7));
                    h.assertTrue(runFlow().active()==1,"No initial steering");
                    h.assertTrue(world.isEmptyBlock(hopper) && world.setBlockAndUpdate(hopper,
                            Blocks.HOPPER.defaultBlockState()),"Missing intake fixture");
                    inventory = (Container)world.getBlockEntity(hopper);
                    for (int i=0;i<5;i++) inventory.setItem(i,i==0 ? new ItemStack(Items.IRON_INGOT,62)
                            : new ItemStack(Items.STONE,64));
                    return false;
                }
                runFlow();
                h.assertTrue(!flow.controls(cargo),"Reclaimed intake");
                int got = inventory.countItem(Items.IRON_INGOT);
                if (partial==0 && got==64) {
                    h.assertTrue(cargo.isAlive() && cargo.getItem().getCount()==5,"Lost hopper remainder");
                    partial = t;
                    inventory.setItem(1,ItemStack.EMPTY);
                }
                if (t<10 && cargo.isAlive()) return false;
                h.assertTrue(partial>0 && !cargo.isAlive() && got==69,"Bad hopper count "+got+" partial="+partial);
                LogUtils.getLogger().info("LOOSE_HOPPER partial=2 remaining=5 final=69 tick={}",t);
                return true;
            }

            @Override void cleanup() {
                if (inventory!=null) {
                    inventory.clearContent();
                    world.removeBlock(hopper,false);
                }
                super.cleanup();
            }
        }.run(450);
    }

    @GameTest(batch="loose",template="joint",timeoutTicks=550)
    public static void realOrbit(GameTestHelper h) {
        new Site(h,265) {
            final LooseItemFlow second = new LooseItemFlow();
            final HashSet<Long> sections = new HashSet<>();
            final Vec3 corner = center.add(7.5,6.5,7.5);
            ItemEntity cargo;
            UUID id;
            int release, orbit;

            @Override boolean sample() {
                if (cargo==null && !world.isPositionEntityTicking(BlockPos.containing(corner.add(2,0,2)))) return false;
                int t = ++elapsed;
                var point = corner.add(-2+.07*t,-.5+.024*t,-1.2+.03*t);
                if (t==1) {
                    cargo = drop(point.add(-3.9,-.5,-.2),new ItemStack(Items.COBBLESTONE,7));
                    id = cargo.getUUID();
                }
                var points = List.of(point,center.add(0,-20,0),center.add(0,20,0),center.add(0,36,0));
                var before = cargo.position();
                var result = flow.tick(world,points,i -> true,(from,to,box) -> true);
                var other = second.tick(world,points,i -> true,(from,to,box) -> true);
                h.assertTrue(result.queries()==2 && result.sampled()<=16 && result.blocked()==0
                        && other.active()==0 && before.equals(cargo.position()),"Multiple forces or direct movement");
                h.assertTrue(cargo.isAlive() && world.getEntity(id)==cargo && cargo.getItem().getCount()==7
                        && Math.abs(cargo.getAge()-t)<=2,"Lost stack, age or ID");
                sections.add(SectionPos.asLong(cargo.blockPosition()));
                orbit+=result.orbiting();
                if (result.released()>0) {
                    h.assertTrue(release==0 && !flow.controls(cargo),"Unexpected second release");
                    release = t;
                }
                if (release==0) h.assertTrue(flow.controls(cargo),"Lost moving center "+result);
                else h.assertTrue(flow.active()==0,"No release cooldown");
                if (release==0 || t<release+5) return false;
                h.assertTrue(sections.size()>=4 && orbit==48,"Short orbit");
                LogUtils.getLogger().info("LOOSE_ORBIT centers=4 sections={} release={} stack=7 age={} second=0",
                        sections.size(),release,cargo.getAge());
                return true;
            }
        }.run(500);
    }

    @GameTest(batch="loose",template="joint",timeoutTicks=500)
    public static void reservedAndExpiry(GameTestHelper h) {
        new Site(h,266) {
            final BlockPos wall = BlockPos.containing(center).east();
            boolean built;
            ItemEntity expiring, denied;

            @Override boolean sample() {
                int t = ++elapsed;
                if (t==1) {
                    h.assertTrue(world.isEmptyBlock(wall) && world.setBlockAndUpdate(wall,Blocks.GLASS.defaultBlockState()),
                            "Missing test wall");
                    built = true;
                    drop(center.add(3,0,0),new ItemStack(Items.STONE));
                    drop(center.add(-2,0,0),new ItemStack(Items.GOLD_INGOT)).setNeverPickUp();
                    drop(center.add(0,0,-2),new ItemStack(Items.DIAMOND)).setNoGravity(true);
                    var custom = new ItemEntity(world,center.x,center.y,center.z+2,new ItemStack(Items.DIRT),0,0,0) {};
                    h.assertTrue(world.addFreshEntity(custom),"Cannot add special fixture");
                    drops.add(custom);
                    denied = drop(center.add(0,0,1.5),new ItemStack(Items.PAPER));
                    expiring = drop(center.add(-3,0,0),new ItemStack(Items.CLAY_BALL));
                    var saved = new CompoundTag();
                    expiring.addAdditionalSaveData(saved);
                    saved.putShort("Age",(short)5994);
                    expiring.readAdditionalSaveData(saved);
                }
                var result = flow.tick(world,List.of(center),i -> i!=denied,(from,to,box) -> true);
                if (t==1) {
                    h.assertTrue(result.captured()==1 && flow.controls(expiring) && result.blocked()==1,
                            "Wall, special item or permission bypass "+result);
                    for (var item : drops) if (item!=expiring)
                        h.assertTrue(item.getDeltaMovement().equals(Vec3.ZERO),"Reaccelerated protected drop");
                }
                if (t<9) return false;
                h.assertTrue(!expiring.isAlive() && expiring.getAge()==6000 && flow.active()==0,
                        "Vanilla expiry changed or a reserved item was captured");
                LogUtils.getLogger().info("LOOSE_EXPIRE age=5994..6000 glass=blocked protected=4");
                return true;
            }
            @Override void cleanup() {
                if (built) world.removeBlock(wall,false);
                super.cleanup();
            }
        }.run(450);
    }

    @GameTest(batch="loose",template="joint",timeoutTicks=500)
    public static void shellClearance(GameTestHelper h) {
        new Site(h,267) {
            void probe(double x,boolean open) {
                var scene = rig.projected();
                var surface = new SurfaceMotion(scene);
                var guarded = new LooseItemFlow();
                var source = scene.map.project(x,3.5,-.21);
                var destination = scene.map.project(x,3.5,1.21);
                var cargo = drop(source,new ItemStack(Items.FLINT));
                h.assertTrue((scene.pick(source,destination)==null)==(x>7),"Check the window fixture");
                var report = guarded.tick(world,List.of(destination),item -> item==cargo,
                        (from,to,swept) -> scene.pick(from,to)==null && !surface.intersects(swept));
                h.assertTrue(guarded.controls(cargo)==open && (open ? report.captured()==1 : report.blocked()==1),
                        "Bad projected path "+x+" "+report);
                var velocity = cargo.getDeltaMovement();
                guarded.clear();
                h.assertTrue(!guarded.controls(cargo) && cargo.isAlive() && cargo.getDeltaMovement().equals(velocity),
                        "Clear changed cargo");
            }

            @Override boolean sample() {
                probe(6.5,false);
                probe(7.5,true);
                probe(7.75,false);
                LogUtils.getLogger().info("LOOSE_SHELL wall=blocked window=accepted edge=blocked");
                return true;
            }
        }.run(450);
    }

    @GameTest(batch="loose",template="joint",timeoutTicks=500)
    public static void bounded(GameTestHelper h) {
        new Site(h,268) {
            @Override boolean sample() {
                var away = center.add(20000,0,10000);
                var chunk = BlockPos.containing(away);
                h.assertTrue(!world.hasChunkAt(chunk),"Unloaded control present");
                for (int i=0;i<128;i++) drop(center.add(6.5,0,6.5),new ItemStack(Items.DIRT)).setNeverPickUp();
                var report = flow.tick(world,List.of(center,center.add(1,0,0),away),i -> true,(a,b,box) -> true);
                var idle = new LooseItemFlow().tick(world,List.of(away),i -> true,(a,b,box) -> true);
                h.assertTrue(report.queries()==2 && report.sampled()==16 && report.active()==0
                        && idle.queries()==0 && !world.hasChunkAt(chunk) && runFlow().queries()==0,
                        "Unbounded or unloaded query");
                LogUtils.getLogger().info("LOOSE_BOUND crowd=128 examined=16 duplicate=0 unloaded=0");
                return true;
            }
        }.run(450);
    }
}
