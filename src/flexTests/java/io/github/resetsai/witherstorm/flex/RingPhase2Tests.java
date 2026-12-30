package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Ring Phase 2: knock-down, landing, cooldown, five-tier disk, colors and celestial dynamics. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class RingPhase2Tests {
    private abstract static class Test extends RingLifecycleTests.Fixture {
        Test(GameTestHelper helper,int i) { super(helper,i); }

        /** GameTest air has no floor under the fixture column. Give the fall a real landing pad. */
        void pad(BlockPos center) {
            for (var pos : BlockPos.betweenClosed(center.offset(-3,-3,-3),center.offset(3,-3,3)))
                world.setBlockAndUpdate(pos,Blocks.STONE.defaultBlockState());
        }
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringKnockdownLeavesRing(GameTestHelper h) {
        new Test(h,610) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var row=cut();
                var owner=reopen();
                h.assertTrue(owner.receive(world,row,point,50),"Missing credit");
                owner.tick(world,point,50);
                h.assertTrue(owner.strike(world,row.id(),Vec3.ZERO) && owner.units().isEmpty()
                        && owner.falling()==1 && owner.credited()==1
                        && !owner.strike(world,row.id(),Vec3.ZERO),"Knock-down left the block in the ring");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING2 knockdown=1 ring=0 falling=1");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringKnockdownKeepsTangent(GameTestHelper h) {
        new Test(h,611) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var row=cut();
                var owner=reopen();
                h.assertTrue(owner.receive(world,row,point,50),"Missing credit");
                for (int i=0;i<8;i++) owner.tick(world,point,50);
                var unit=owner.units().getFirst();
                var before=FlowPath.position(unit,point,50,owner.time());
                var tangent=RingDisk.tangent(unit,point,50,owner.time());
                h.assertTrue(owner.strike(world,row.id(),Vec3.ZERO),"Strike failed");
                var speed=owner.fallingVelocity(row.id());
                var at=owner.fallingAt(row.id());
                h.assertTrue(speed!=null && at!=null && at.distanceTo(before)<1e-6
                        && speed.distanceTo(tangent)<1e-6 && speed.horizontalDistance()>1e-4,
                        "Falling block lost orbital position or tangent");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING2 tangent={} pos={}",speed,at);
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringBlastLocalPatch(GameTestHelper h) {
        new Test(h,612) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var owner=reopen();
                var first=cut();
                h.assertTrue(owner.receive(world,first,point,50),"First credit");
                owner.tick(world,point,50);
                var second=cut(source.north(2),Blocks.GRANITE);
                h.assertTrue(owner.receive(world,second,point,50),"Second credit");
                owner.tick(world,point,50);
                var unit=owner.units().getFirst();
                var a=FlowPath.position(unit,point,50,owner.time());
                var tangent=RingDisk.tangent(unit,point,50,owner.time());
                int hit=RingStrike.splash(owner,world,a.add(0.4,0,0),1.2);
                var speed=owner.fallingVelocity(unit.id());
                h.assertTrue(hit>=1 && owner.falling()==hit && owner.units().size()==2-hit
                        && speed!=null && speed.distanceTo(tangent)>0.05,
                        "Blast missed the local ring patch or dropped radial impulse");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING2 blast={} ring={} falling={}",hit,owner.units().size(),owner.falling());
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringBlastOutsideMisses(GameTestHelper h) {
        new Test(h,613) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var row=cut();
                var owner=reopen();
                h.assertTrue(owner.receive(world,row,point,50),"Missing credit");
                owner.tick(world,point,50);
                int hit=owner.blast(world,point.add(400,0,0),2,Vec3.ZERO);
                h.assertTrue(hit==0 && owner.units().size()==1 && owner.falling()==0,"Distant blast knocked a ring block");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING2 distantBlast=0 ring=1");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=700)
    public static void ringAttractedLandsOriginal(GameTestHelper h) {
        new Test(h,614) {
            StageSupply owner;
            UUID id;
            int waited;
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t==0) {
                    var row=cut();
                    id=row.id();
                    owner=reopen();
                    h.assertTrue(owner.receive(world,row,point,50),"Missing credit");
                    owner.tick(world,point,50);
                    pad(source);
                    world.setBlockAndUpdate(source.east(2),Blocks.GRANITE.defaultBlockState());
                    h.assertTrue(owner.strike(world,id,new Vec3(0,-.2,0)),"Strike failed");
                    return false;
                }
                owner.tick(world,point,50);
                if (owner.falling()>0) {
                    h.assertTrue(owner.placed()==0,"Nearby granite was mistaken for a landing");
                    if (++waited<80) return false;
                }
                boolean original=false;
                for (var pos : BlockPos.betweenClosed(source.offset(-6,-8,-6),source.offset(8,4,8)))
                    if (world.getBlockState(pos).is(Blocks.GRANITE)) original=true;
                h.assertTrue(owner.falling()==0 && owner.placed()==1 && original,
                        "Attracted block did not land as the original granite");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING2 attractedLand=granite placed=1 falling=0");
                return true;
            }
            @Override void cleanup() {
                world.getEntitiesOfClass(FallingBlockEntity.class,new net.minecraft.world.phys.AABB(source).inflate(16))
                        .forEach(FallingBlockEntity::discard);
                if (source!=null) world.removeBlock(source.east(2),false);
                super.cleanup();
            }
        }.run(620);
    }

    @GameTest(template="joint",timeoutTicks=700)
    public static void ringDebrisLandsStorm(GameTestHelper h) {
        new Test(h,615) {
            StageSupply owner;
            UUID id;
            int waited;
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t==0) {
                    id=UUID.randomUUID();
                    owner=reopen();
                    h.assertTrue(owner.receiveDebris(world,id,source,debrisCargo(),point,50),"Missing debris");
                    owner.tick(world,point,50);
                    pad(source);
                    h.assertTrue(owner.strike(world,id,new Vec3(0,-.2,0)),"Strike failed");
                    return false;
                }
                owner.tick(world,point,50);
                if (owner.falling()>0 && ++waited<80) return false;
                boolean storm=false;
                for (var pos : BlockPos.betweenClosed(source.offset(-6,-8,-6),source.offset(8,4,8)))
                    if (world.getBlockState(pos).is(ShellBlocks.STORM.get())) storm=true;
                h.assertTrue(owner.falling()==0 && owner.placed()==1 && storm,
                        "Debris did not land as a storm block");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING2 debrisLand=storm placed=1 falling=0");
                return true;
            }
        }.run(620);
    }

    @GameTest(template="joint",timeoutTicks=700)
    public static void ringLandingDropFallback(GameTestHelper h) {
        new Test(h,616) {
            StageSupply owner;
            UUID id;
            BlockPos torch;
            int waited;
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t==0) {
                    if (source!=null && world.getBlockState(source.below()).is(Blocks.TORCH))
                        world.removeBlock(source.below(),false);
                    var row=cut();
                    id=row.id();
                    owner=reopen();
                    h.assertTrue(owner.receive(world,row,point,50),"Missing credit");
                    owner.tick(world,point,50);
                    var land=BlockPos.containing(owner.fallingAt(id)==null
                            ? FlowPath.position(owner.units().getFirst(),point,50,owner.time())
                            : owner.fallingAt(id));
                    pad(land);
                    torch=land.below();
                    world.setBlockAndUpdate(torch,Blocks.TORCH.defaultBlockState());
                    h.assertTrue(owner.strike(world,id,new Vec3(0,-.4,0)),"Strike failed");
                    return false;
                }
                owner.tick(world,point,50);
                if (owner.falling()>0 && ++waited<90) return false;
                h.assertTrue(owner.falling()==0 && owner.placed()==1,"Special landing neither placed nor dropped");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING2 dropFallback=1 placed=1 falling=0");
                return true;
            }
            @Override void cleanup() {
                if (torch!=null) world.removeBlock(torch,false);
                if (source!=null && world.getBlockState(source.below()).is(Blocks.TORCH))
                    world.removeBlock(source.below(),false);
                super.cleanup();
            }
        }.run(620);
    }

    @GameTest(template="joint",timeoutTicks=700)
    public static void ringCooldownBlocksIntake(GameTestHelper h) {
        new Test(h,617) {
            StageSupply owner;
            int waited;
            BlockPos landed;
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t==0) {
                    var row=cut();
                    owner=reopen();
                    h.assertTrue(owner.receive(world,row,point,50),"Missing credit");
                    owner.tick(world,point,50);
                    pad(source);
                    h.assertTrue(owner.strike(world,row.id(),new Vec3(0,-.2,0)),"Strike failed");
                    return false;
                }
                owner.tick(world,point,50);
                if (owner.falling()>0 && ++waited<80) return false;
                landed=null;
                for (var pos : BlockPos.betweenClosed(source.offset(-6,-8,-6),source.offset(8,4,8)))
                    if (world.getBlockState(pos).is(Blocks.GRANITE)) landed=pos.immutable();
                h.assertTrue(landed!=null && owner.guarded(landed),"Landed block lacked anti-resuction");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING2 cooldown=1 pos={}",landed.toShortString());
                return true;
            }
        }.run(620);
    }

    @GameTest(template="joint",timeoutTicks=800)
    public static void ringCooldownExpires(GameTestHelper h) {
        new Test(h,618) {
            StageSupply owner;
            int waited;
            BlockPos landed;
            @Override boolean step(VolumeAccess ctx,int t) {
                if (t==0) {
                    var row=cut();
                    owner=reopen();
                    h.assertTrue(owner.receive(world,row,point,50),"Missing credit");
                    owner.tick(world,point,50);
                    pad(source);
                    h.assertTrue(owner.strike(world,row.id(),new Vec3(0,-.2,0)),"Strike failed");
                    return false;
                }
                owner.tick(world,point,50);
                if (owner.falling()>0 && waited<80) {
                    waited++;
                    return false;
                }
                if (landed==null) {
                    for (var pos : BlockPos.betweenClosed(source.offset(-6,-8,-6),source.offset(8,4,8)))
                        if (world.getBlockState(pos).is(Blocks.GRANITE)) landed=pos.immutable();
                    h.assertTrue(landed!=null && owner.guarded(landed),"Cooldown never started");
                    waited=0;
                    return false;
                }
                if (++waited<=RingDisk.COOLDOWN) {
                    h.assertTrue(owner.guarded(landed) || waited==RingDisk.COOLDOWN,"Cooldown ended too early");
                    return waited<RingDisk.COOLDOWN+2;
                }
                RingGuard.expire(world.getGameTime()+RingDisk.COOLDOWN+1);
                h.assertTrue(!RingGuard.blocked(world,stage,landed),"Cooldown did not expire");
                LogUtils.getLogger().info("FLEX_RING2 cooldownExpired=1 window={}",RingDisk.COOLDOWN);
                return true;
            }
        }.run(720);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringFallingConservation(GameTestHelper h) {
        new Test(h,619) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var row=cut();
                var owner=reopen();
                var debris=UUID.randomUUID();
                h.assertTrue(owner.receive(world,row,point,50)
                        && owner.receiveDebris(world,debris,source.south(),debrisCargo(),point,50),
                        "Missing dual-source credit");
                owner.tick(world,point,50);
                h.assertTrue(owner.strike(world,row.id(),Vec3.ZERO) && owner.strike(world,debris,Vec3.ZERO)
                        && owner.falling()==2 && owner.units().isEmpty() && owner.credited()==2,
                        "Falling ownership duplicated or lost");
                conserved(owner);
                LogUtils.getLogger().info("FLEX_RING2 falling=2 ring=0 credited=2");
                return true;
            }
        }.run(420);
    }

    @GameTest(template="joint",timeoutTicks=500)
    public static void ringReloadKeepsFalling(GameTestHelper h) {
        new Test(h,620) {
            @Override boolean step(VolumeAccess ctx,int t) {
                var row=cut();
                var owner=reopen();
                h.assertTrue(owner.receive(world,row,point,50),"Missing credit");
                owner.tick(world,point,50);
                h.assertTrue(owner.strike(world,row.id(),Vec3.ZERO) && owner.fallingEntities(row.id())==1,
                        "Strike failed");
                var again=reopen();
                h.assertTrue(again.falling()==1 && again.units().isEmpty() && again.credited()==1
                        && again.fallingAt(row.id())!=null && again.fallingEntities(row.id())==1,
                        "Reload revived a knocked-down block in the ring or spawned a second entity");
                conserved(again);
                LogUtils.getLogger().info("FLEX_RING2 reloadFalling=1 ring=0");
                return true;
            }
        }.run(420);
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringFiveTierRadii(GameTestHelper h) {
        double previous=0;
        for (int layer=0;layer<RingDisk.LAYERS;layer++) {
            double r=RingDisk.radius(50,layer);
            h.assertTrue(r>previous && RingDisk.height(50,layer)> (layer==0?0:RingDisk.height(50,layer-1)),
                    "Tiers are not stepped");
            previous=r;
        }
        h.assertTrue(RingDisk.LAYERS==5 && RingDisk.radius(50,4)>RingDisk.radius(50,0)+10,"Five-tier disk missing");
        LogUtils.getLogger().info("FLEX_RING2 tiers=5 inner={} outer={}",RingDisk.radius(50,0),RingDisk.radius(50,4));
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringTierGaps(GameTestHelper h) {
        for (int layer=0;layer<RingDisk.LAYERS-1;layer++) {
            double gap=RingDisk.radius(50,layer+1)-RingDisk.radius(50,layer)-2*RingDisk.band(50);
            h.assertTrue(gap>1.5,"Tier gap collapsed");
        }
        LogUtils.getLogger().info("FLEX_RING2 gaps=ok band={}",RingDisk.band(50));
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringDebrisInnerAttractedOuter(GameTestHelper h) {
        var debris=RingDisk.look(RingDisk.LOOK_DEBRIS,RingDisk.PHASE_ORBIT);
        var attracted=RingDisk.look(RingDisk.LOOK_ATTRACTED,RingDisk.PHASE_ORBIT);
        for (int i=0;i<16;i++) {
            var id=new UUID(81173L*i+1,17401L*i+3);
            h.assertTrue(RingDisk.layer(id,debris)<=2 && RingDisk.layer(id,attracted)>=2
                            && RingDisk.layer(id,(byte)0)>=2,
                    "Sources did not prefer inner debris and outer attracted layers");
        }
        LogUtils.getLogger().info("FLEX_RING2 debrisInner=1 attractedOuter=1 samples=16");
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringTiltIndependent(GameTestHelper h) {
        var flat=new Vec3(0,0,10);
        var tilted=RingDisk.tilt(flat,0);
        double angle=Math.toDegrees(Math.acos(Math.clamp(tilted.normalize().dot(flat.normalize()),-1,1)));
        h.assertTrue(Math.abs(angle-15)<1.5 && Math.abs(tilted.y)>1,"Independent 15 degree tilt missing");
        LogUtils.getLogger().info("FLEX_RING2 tiltDeg={} y={}",angle,tilted.y);
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringPrecessionSlow(GameTestHelper h) {
        var a=RingDisk.tilt(new Vec3(10,0,0),0);
        var b=RingDisk.tilt(new Vec3(10,0,0),20);
        var c=RingDisk.tilt(new Vec3(10,0,0),RingDisk.PRECESS_PERIOD);
        h.assertTrue(a.distanceTo(b)<.2 && a.distanceTo(c)<1e-6,"Precession is not slow and periodic");
        LogUtils.getLogger().info("FLEX_RING2 precess20={} period={}",a.distanceTo(b),RingDisk.PRECESS_PERIOD);
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringLayerLag(GameTestHelper h) {
        RingDisk.clear();
        var center=new Vec3(0,80,0);
        RingDisk.follow(center);
        RingDisk.follow(center.add(4,0,0));
        double inner=RingDisk.offset(0).length();
        double outer=RingDisk.offset(4).length();
        h.assertTrue(outer>inner && inner>0,"Outer layers did not lag more than the inner layer");
        RingDisk.clear();
        LogUtils.getLogger().info("FLEX_RING2 lagInner={} lagOuter={}",inner,outer);
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringKeplerInnerFaster(GameTestHelper h) {
        h.assertTrue(RingDisk.omega(50,0)>RingDisk.omega(50,4)*1.3,"Inner layers are not faster");
        LogUtils.getLogger().info("FLEX_RING2 omegaInner={} omegaOuter={}",RingDisk.omega(50,0),RingDisk.omega(50,4));
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringFourStateColors(GameTestHelper h) {
        int attracted=RingDisk.tint(RingDisk.look(0,0),0);
        int aged=RingDisk.tint(RingDisk.look(0,0),240);
        int debris=RingDisk.tint(RingDisk.look(1,0),0);
        int cooled=RingDisk.tint(RingDisk.look(1,0),240);
        int repairing=RingDisk.tint(RingDisk.look(0,RingDisk.PHASE_REPAIRING),10);
        int evicting=RingDisk.tint(RingDisk.look(0,RingDisk.PHASE_EVICTING),10);
        h.assertTrue(attracted!=debris && aged!=attracted && cooled!=debris
                && repairing!=attracted && evicting!=repairing
                && RingDisk.drawScale(RingDisk.look(0,RingDisk.PHASE_EVICTING))<.7f,
                "Four visual states are not distinct");
        LogUtils.getLogger().info("FLEX_RING2 colors attracted={} debris={} repair={} evict={}",
                attracted,debris,repairing,evicting);
        h.succeed();
    }

    @GameTest(batch="flowFlight",template="joint")
    public static void ringNoBottomTornado(GameTestHelper h) {
        var center=new Vec3(96.25,132.75,-160.5);
        int funnel=0;
        for (int i=0;i<32;i++) {
            var unit=new FlowPath.Unit(new UUID(81173L*i+1,17401L*i+3),0,
                    new Vec3(Math.floor(center.x+50)+.5,78.5,Math.floor(center.z)+.5),center);
            int enter=FlowPath.ingress(unit,center,50);
            var at=FlowPath.position(unit,center,50,enter+40);
            if (RingDisk.funnel(center,at)) funnel++;
        }
        h.assertTrue(funnel==0,"Bottom tornado returned");
        LogUtils.getLogger().info("FLEX_RING2 funnel=0 samples=32");
        h.succeed();
    }
}
