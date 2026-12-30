package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.StormEyeMask.*;

import io.github.resetsai.witherstorm.flex.StormEyeLayout.Region;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormEyeStorageTests {
    private static CompoundTag fixture(long[] bits,int flags) {
        var tag=new CompoundTag();
        tag.putInt("Format",1);
        tag.putInt("Trip",flags);
        tag.putLongArray("Damage",bits);
        return tag;
    }

    private static Path temporaryFile(Region region) throws IOException {
        var dir=Files.createTempDirectory("eye-record-");
        var file=dir.resolve(region.file()+".dat");
        // NeoForge may still be checking for orphaned temp files asynchronously.
        // Schedule removal of these two specific paths, file first, at JVM exit.
        dir.toFile().deleteOnExit();
        file.toFile().deleteOnExit();
        return file;
    }

    // Actual SavedData read and vanilla save pass. Never touch the test world's
    // own directory or require the body dimension to be generated.
    private static void check(GameTestHelper h,Region r,CompoundTag data,StormEyeMask expected,String label)
            throws IOException {
        var level=h.getLevel();
        var file=temporaryFile(r);
        var dir=file.getParent();
        if (data!=null) {
            var root=new CompoundTag();
            root.putInt("DataVersion",3955);
            root.put("data",data);
            NbtIo.writeCompressed(root,file);
        }
        byte[] original=data==null?null:Files.readAllBytes(file);
        var storage=new DimensionDataStorage(dir.toFile(),level.getServer().getFixerUpper(),level.registryAccess());
        var eye=StormEyeLedger.open(storage,dir,r);
        var mask=eye.mask();
        h.assertTrue(mask.same(expected) && mask.dark()==expected.dark(),"Wrong optical state: "+label);
        for (int i=0;i<200;i++) h.assertTrue(eye.mask()==mask,"Unstable cached summary: "+label);
        if (expected==UNVERIFIED) {
            h.assertTrue(mask.dark() && mask.count()==0 && mask.latches()==0,"Synthetic wounds: "+label);
            boolean rejected=false;
            try {
                eye.save(new CompoundTag(),level.registryAccess());
            } catch (IllegalStateException expectedError) {
                rejected=true;
            }
            h.assertTrue(rejected,"An invalid ledger was serialized: "+label);
        } else if (data!=null) {
            h.assertTrue(data.equals(eye.save(new CompoundTag(),level.registryAccess())),"Bad round trip: "+label);
        }
        h.assertTrue(!eye.isDirty(),"Read dirtied the eye: "+label);
        storage.save();
        h.assertTrue(original==null?Files.notExists(file):Arrays.equals(original,Files.readAllBytes(file)),
                "Reading an eye changed the world file: "+label);
    }

    @GameTest(template="joint")
    public static void unreadableIsNotAbsent(GameTestHelper h) throws IOException {
        var level=h.getLevel();
        var r=StormEyeLayout.REGIONS[HEAD];
        var file=temporaryFile(r);
        var dir=file.getParent();
        var chart=new StormEyeLayout(StormAssets.load().join(),r);
        var storage=new DimensionDataStorage(dir.toFile(),level.getServer().getFixerUpper(),level.registryAccess());
        // Prime vanilla's cached miss. A real file is now present even
        // though the existing storage instance cannot supply it.
        h.assertTrue(StormEyeLedger.open(storage,dir,r).mask()==CLEAR,"Expected legacy compatibility");
        var root=new CompoundTag();
        root.putInt("DataVersion",3955);
        root.put("data",fixture(chart.core[3].toLongArray(),8));
        NbtIo.writeCompressed(root,file);
        var original=Files.readAllBytes(file);
        var offline=StormEyeLedger.open(storage,dir,r);
        h.assertTrue(offline.mask()==UNVERIFIED && !offline.isDirty(),"A failed load cleared a real eye");
        storage.save();
        h.assertTrue(Arrays.equals(original,Files.readAllBytes(file)),"A failed load rewrote the eye");
        var restarted=new DimensionDataStorage(dir.toFile(),level.getServer().getFixerUpper(),level.registryAccess());
        var loaded=StormEyeLedger.open(restarted,dir,r);
        h.assertTrue(loaded.mask().latches()==8,"Healthy reload ignored the bore");
        h.succeed();
    }

    @GameTest(template="joint")
    public static void missingOrDamagedSummary(GameTestHelper h) throws IOException {
        var rig=StormAssets.load().join();
        for (var region:StormEyeLayout.REGIONS) {
            var chart=new StormEyeLayout(rig,region);
            var full=chart.core[3];
            var partial=(java.util.BitSet)full.clone();
            partial.clear(full.nextSetBit(0));
            var dark=chart.resolve(full,0);
            check(h,region,null,CLEAR,"legacy save");
            check(h,region,fixture(new long[0],0),CLEAR,"repaired");
            check(h,region,fixture(full.toLongArray(),dark.latches()),dark,"penetrated");
            // An incomplete shaft can still be dark after an earlier penetration.
            var retained=chart.resolve(partial,dark.latches());
            h.assertTrue(retained.dark(),"Lost latch on partial repair");
            check(h,region,fixture(partial.toLongArray(),retained.latches()),retained,"partial repair");
            var nick=chart.resolve(partial,0);
            check(h,region,fixture(partial.toLongArray(),nick.latches()),nick,"never penetrated");
            check(h,region,fixture(full.toLongArray(),0),UNVERIFIED,"missing penetration latch");
        }
        var r=StormEyeLayout.REGIONS[HEAD];
        var bore=new StormEyeLayout(rig,r).core[3].toLongArray();
        var tag=fixture(bore,8);
        tag.remove("Damage");
        check(h,r,tag,UNVERIFIED,"missing damage");
        tag=fixture(bore,8);
        tag.putString("Trip","8");
        check(h,r,tag,UNVERIFIED,"string latch");
        tag.remove("Trip");
        check(h,r,tag,UNVERIFIED,"missing latch");
        tag=fixture(bore,8);
        tag.putInt("Format",2);
        check(h,r,tag,UNVERIFIED,"other format");
        check(h,r,fixture(new long[]{1L<<8},0),UNVERIFIED,"air at back corner");
        check(h,r,fixture(new long[0],8),UNVERIFIED,"phantom latch");
        check(h,r,fixture(new long[400],0),UNVERIFIED,"too many words");
        check(h,r,fixture(bore,32),UNVERIFIED,"unknown latch");
        h.succeed();
    }

    @GameTest(template="joint")
    public static void respawnedClientGetsFreshEyeMask(GameTestHelper h) throws IOException {
        var level=h.getLevel();
        var r=StormEyeLayout.REGIONS[HEAD];
        var file=temporaryFile(r);
        var dir=file.getParent();
        var storage=new DimensionDataStorage(dir.toFile(),level.getServer().getFixerUpper(),level.registryAccess());
        var ledger=StormEyeLedger.open(storage,dir,r);
        var profile=new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(),"EyeRespawn");
        var old=new net.neoforged.neoforge.common.util.FakePlayer(level,profile);
        var replacement=new net.neoforged.neoforge.common.util.FakePlayer(level,profile);
        replacement.setId(old.getId());
        h.assertTrue(old!=replacement && old.equals(replacement),"Expected equal but distinct players");
        var stormId=java.util.UUID.randomUUID();
        var legacy=new java.util.WeakHashMap<net.minecraft.server.level.ServerPlayer,Long>();
        legacy.put(old,3L);
        h.assertTrue(legacy.containsKey(replacement),"Control WeakHashMap should collide on reused network ID");
        ledger.markSynced(old,stormId,3L);
        h.assertTrue(ledger.synced(old,stormId,3L),"Expected original player to stay marked synced");
        h.assertTrue(!ledger.synced(old,stormId,4L),"Epoch mismatch must resync");
        h.assertTrue(!ledger.synced(old,java.util.UUID.randomUUID(),3L),"Storm ID mismatch must resync");
        h.assertTrue(!ledger.synced(replacement,stormId,3L),"Eye sync stamp leaked across respawn");
        ledger.markSynced(replacement,stormId,3L);
        h.assertTrue(ledger.synced(replacement,stormId,3L) && ledger.synced(old,stormId,3L),
                "Both distinct player instances should track independent stamps");
        h.succeed();
    }
}
