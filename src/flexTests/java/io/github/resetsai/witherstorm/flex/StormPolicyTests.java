package io.github.resetsai.witherstorm.flex;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.animal.Wolf;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormPolicyTests {
    private static ServerPlayer operator(ServerLevel world) {
        var cookie=CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(),"StormOp"),false);
        var player=new ServerPlayer(world.getServer(),world,cookie.gameProfile(),cookie.clientInformation()) {
            @Override protected int getPermissionLevel() { return 2; }
        };
        new ServerGamePacketListenerImpl(world.getServer(),new Connection(PacketFlow.SERVERBOUND),player,cookie) {
            @Override public void send(Packet<?> packet) {}
            @Override public void send(Packet<?> packet,PacketSendListener listener) {}
        };
        player.setGameMode(GameType.CREATIVE);
        return player;
    }

    private static void run(GameTestHelper h,CommandSourceStack src,boolean expected,String command) {
        var dispatcher=src.getServer().getCommands().getDispatcher();
        try {
            int value=dispatcher.execute(command,src.withSuppressedOutput());
            h.assertTrue(value==(expected?1:0),"Unexpected "+value+" for "+command);
        } catch (CommandSyntaxException ex) {
            if (expected) h.fail("Parsing "+command+" "+ex.getMessage());
        }
    }

    private static CompoundTag data(ServerLevel world) {
        return world.getDataStorage().get(StormStage.FACTORY,StormStage.FILE)
                .save(new CompoundTag(),world.registryAccess());
    }

    private static void restore(ServerLevel world,CompoundTag saved) {
        world.getDataStorage().set(StormStage.FILE,StormStage.read(saved.copy(),world.registryAccess()));
    }

    @GameTest(template="joint",batch="engageSignals")
    public static void priorityNeedsAnActualAttacker(GameTestHelper test) {
        var world=test.getLevel();
        var storage=world.getDataStorage();
        var previous=storage.get(StormStage.FACTORY,StormStage.FILE);
        storage.set(StormStage.FILE,new StormStage());
        try {
            var origin=test.absolutePos(BlockPos.ZERO);
            var admin=operator(world).createCommandSourceStack();
            run(test,admin,true,"flex storm show "+origin.getX()+" "+origin.getY()+" "+origin.getZ()+" 1");
            run(test,admin,true,"stormconfig range 16");
            var a=test.spawn(EntityType.HUSK,1,1,1);
            var b=test.spawn(EntityType.HUSK,2,1,1);
            var passive=test.spawn(EntityType.PIG,1,1,2);
            var signals=new StormSignals(world,origin);
            try {
                long now=world.getGameTime();
                a.gameEvent(net.minecraft.world.level.gameevent.GameEvent.PROJECTILE_SHOOT);
                signals.update(now);
                test.assertTrue(signals.weight(a)>0 && !signals.recentDamageBy(a),
                        "A sound became an attack or no sound was registered");
                test.assertTrue(b.hurt(world.damageSources().mobAttack(a),1f),"No real damage dealt");
                test.assertTrue(signals.recentDamageBy(a) && !signals.recentDamageBy(b),
                        "Threat did not identify the actual attacker");
                test.assertTrue(a.hurt(world.damageSources().mobAttack(passive),1f)
                        && !signals.recentDamageBy(passive),"Ignored animal bypassed the monster list");
                signals.update(now+80);
                test.assertTrue(signals.weight(a)==0 && !signals.recentDamageBy(a),"Expired threat preferred a shot");
            } finally {
                signals.close();
                a.discard();
                b.discard();
                passive.discard();
            }
            run(test,admin,true,"flex storm stop");
        } finally {
            storage.set(StormStage.FILE,previous);
        }
        test.succeed();
    }

    @GameTest(template="joint")
    public static void delegatedConfigNeverGrantsFlex(GameTestHelper h) {
        var world=h.getLevel();
        var storage=world.getDataStorage();
        var previous=storage.get(StormStage.FACTORY,StormStage.FILE);
        // Synchronous commands only. No ticks, observers or disk writes between save and restore.
        storage.set(StormStage.FILE,new StormStage());
        try {
            var admin=operator(world).createCommandSourceStack();
            var a=PlayerFixture.make(world,"Alice");
            var b=PlayerFixture.make(world,"Bob");
            var alice=a.createCommandSourceStack();
            var bob=b.createCommandSourceStack();
            var origin=h.absolutePos(BlockPos.ZERO);
            String at=origin.getX()+" "+origin.getY()+" "+origin.getZ();
            String spawn="flex storm spawn "+at+" @s";
            run(h,alice,false,spawn);
            run(h,admin,false,spawn+" 0");
            run(h,admin,true,spawn+" 2");
            run(h,admin,false,spawn);
            var active=data(world);
            h.assertTrue(active.getInt("Divisor")==2 && active.getCompound("Targeting").getUUID("Manager")
                    .equals(admin.getPlayer().getUUID()),"spawn owner");
            run(h,alice,false,"stormconfig status");
            run(h,admin,true,"stormconfig manager "+a.getUUID());
            run(h,alice,true,"stormconfig status");
            run(h,alice,false,"stormconfig revoke");
            run(h,alice,false,"stormconfig manager "+b.getUUID());
            run(h,alice,false,"flex storm fire 1 "+at);
            run(h,alice,false,"flex storm hunt 1 "+at);
            var dispatch=admin.getServer().getCommands().getDispatcher();
            String pull="flex storm patrol pull -1 "+at;
            h.assertTrue(!dispatch.parse(pull,admin).getReader().canRead()
                    && dispatch.parse(pull,alice).getReader().canRead(),"Patrol pull crossed the permission boundary");
            run(h,alice,false,pull);
            run(h,admin,false,pull); // This stage is a 1:2 display, not a physical test.
            String combined="flex storm patrol engage 1 "+at;
            h.assertTrue(!dispatch.parse(combined,admin).getReader().canRead()
                    && dispatch.parse(combined,alice).getReader().canRead(),"Unexpected combined grant");
            run(h,alice,false,combined);
            run(h,admin,false,combined);
            run(h,alice,false,"flex storm stop");
            run(h,alice,false,"flex build "+at);
            run(h,bob,false,"stormconfig mode all");
            run(h,alice,false,"stormconfig range 7");
            run(h,alice,false,"stormconfig range 97");
            run(h,alice,false,"stormconfig type allow invalid:missing");
            run(h,alice,false,"stormconfig player allow 0-0-0-0-1");
            run(h,alice,true,"stormconfig range 18");
            var live=h.spawn(EntityType.WOLF,1,1,1);
            try {
                live.setOwnerUUID(b.getUUID());
                run(h,alice,true,"stormconfig type allow minecraft:wolf");
                var center=live.blockPosition().east(12);
                h.assertTrue(StormHunt.eligible(world,center,live),"active wolf missing");
                run(h,alice,true,"stormconfig range 8");
                h.assertTrue(!StormHunt.eligible(world,center,live),"live radius ignored");
                run(h,alice,true,"stormconfig range 18");
                run(h,alice,true,"stormconfig type deny minecraft:wolf");
                h.assertTrue(!StormHunt.eligible(world,center,live),"live blacklist ignored");
                run(h,alice,true,"stormconfig type allow minecraft:wolf");
                h.assertTrue(StormHunt.eligible(world,center,live),"revoked blacklist");
                live.setOwnerUUID(a.getUUID());
                h.assertTrue(!StormHunt.eligible(world,center,live),"manager pet followed");
            } finally { live.discard(); }
            run(h,alice,true,"stormconfig mode all");
            run(h,alice,true,"stormconfig player allow "+a.getUUID());
            run(h,alice,true,"stormconfig type allow minecraft:wolf");
            run(h,alice,true,"stormconfig type deny minecraft:zombie");
            var zombie=new Zombie(world);
            var mine=new Wolf(EntityType.WOLF,world);
            var other=new Wolf(EntityType.WOLF,world);
            var horse=new Horse(EntityType.HORSE,world);
            mine.setOwnerUUID(a.getUUID());
            horse.setOwnerUUID(a.getUUID());
            other.setOwnerUUID(b.getUUID());
            h.assertTrue(world.getPlayerByUUID(a.getUUID())==null,"owner must be offline");
            var saved=data(world);
            restore(world,saved);
            h.assertTrue(data(world).equals(saved),"stage NBT roundtrip");
            h.assertTrue(StormStage.huntRange(world)==18 && !StormStage.canTarget(world,a)
                    && StormStage.canTarget(world,b) && !StormStage.canTarget(world,mine)
                    && !StormStage.canTarget(world,horse) && StormStage.canTarget(world,other)
                    && !StormStage.canTarget(world,zombie),"owner, pet or blacklist");
            run(h,PlayerFixture.connect(world,a.getGameProfile()).createCommandSourceStack(),true,"stormconfig status");
            run(h,admin,true,"stormconfig manager "+b.getUUID());
            run(h,alice,false,"stormconfig mode none");
            run(h,bob,true,"stormconfig status");
            h.assertTrue(StormStage.canTarget(world,a) && !StormStage.canTarget(world,b)
                    && StormStage.canTarget(world,mine) && !StormStage.canTarget(world,other),"transfer");
            other.setOwnerUUID(a.getUUID());
            h.assertTrue(StormStage.canTarget(world,other),"pet transfer");
            run(h,bob,true,"stormconfig type remove minecraft:zombie");
            run(h,bob,true,"stormconfig player deny "+a.getUUID());
            run(h,bob,true,"stormconfig type allow minecraft:player");
            h.assertTrue(!StormStage.canTarget(world,a) && StormStage.canTarget(world,zombie),"deny priority");
            run(h,bob,true,"stormconfig player remove "+a.getUUID());
            run(h,bob,true,"stormconfig reset");
            h.assertTrue(StormStage.huntRange(world)==96 && StormStage.canTarget(world,zombie)
                    && !StormStage.canTarget(world,a) && !StormStage.canTarget(world,mine),"defaults");
            run(h,bob,true,"stormconfig mode none");
            h.assertTrue(!StormStage.canTarget(world,zombie),"none");
            run(h,admin,true,"stormconfig revoke");
            run(h,bob,false,"stormconfig status");
            run(h,admin,true,"stormconfig manager "+a.getUUID());
            run(h,admin,true,"flex storm stop");
            run(h,alice,false,"stormconfig status");
            h.assertTrue(StormStage.huntRange(world)==0 && !StormStage.canTarget(world,zombie),"stopped");
            run(h,admin,true,"flex storm show "+at);
            run(h,alice,false,"stormconfig status");
            h.assertTrue(StormStage.canTarget(world,zombie) && !StormStage.canTarget(world,mine),"respawn");
            var legacy=data(world);
            legacy.remove("Targeting");
            restore(world,legacy);
            h.assertTrue(StormStage.canTarget(world,zombie) && !StormStage.canTarget(world,b),"legacy");
            run(h,admin,true,"flex storm stop");
            LogUtils.getLogger().info("STORM_CONFIG commands, delegation, two pets, horse, NBT, reset and restart OK");
        } finally {
            storage.set(StormStage.FILE,previous);
        }
        h.succeed();
    }

    @GameTest(template="joint")
    public static void liveModesAndStageIdentity(GameTestHelper h) {
        var world=h.getLevel();
        var id=UUID.randomUUID();
        var p=PlayerFixture.make(world,"Candidate");
        var animal=new Pig(EntityType.PIG,world);
        var rules=new StormPolicy(id,null);
        h.assertTrue(!rules.allows(id,p) && !rules.allows(id,animal),"ordinary living entities by default");
        rules.mode(StormPolicy.Mode.NONE);
        rules.player(p.getUUID(),true);
        h.assertTrue(rules.allows(id,p) && !rules.allows(id,animal),"whitelist only");
        rules.mode(StormPolicy.Mode.ALL);
        p.setGameMode(GameType.CREATIVE);
        h.assertTrue(!rules.allows(id,p),"creative");
        p.setGameMode(GameType.SPECTATOR);
        h.assertTrue(!rules.allows(id,p),"spectator");
        p.setGameMode(GameType.ADVENTURE);
        h.assertTrue(rules.allows(id,p) && !rules.allows(UUID.randomUUID(),p),"world identity");
        animal.discard();
        h.assertTrue(!rules.allows(id,animal),"removed");
        for (int i=1;i<StormPolicy.LIMIT;i++) rules.player(UUID.randomUUID(),true);
        try {
            rules.player(UUID.randomUUID(),false);
            h.fail("unbounded targeting list");
        } catch (IllegalStateException expected) {}
        rules.player(p.getUUID(),false);
        h.assertTrue(!rules.allows(id,p),"an existing rule must remain editable");
        h.succeed();
    }
}
