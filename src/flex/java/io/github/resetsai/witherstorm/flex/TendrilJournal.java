package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.zip.CRC32C;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;

/** One server-thread outbox per structure, independent of temporary authorizations and client sessions. */
final class TendrilJournal {
    private static final int LIMIT = 4096;
    private final UUID rig;
    private final Path intended,held;

    TendrilJournal(ServerLevel world,UUID rig) {
        this.rig = rig;
        require(world.getServer().isSameThread() && world.getServer().overworld()==world && !world.noSave,
                "触手物料只能在可存盘的主世界服务器线程核对");
        var data = world.getServer().getWorldPath(LevelResource.ROOT).resolve("data");
        var folder = data.resolve("witherstorm_tendril");
        require(!Files.isSymbolicLink(data) && !Files.isSymbolicLink(folder),"触手物料目录异常");
        intended = folder.resolve(rig+".intent");
        held = folder.resolve(rig+".held");
    }

    private CompoundTag encode(TendrilCut.Receipt receipt) {
        var tag = new CompoundTag();
        tag.putInt("Version",1);
        tag.putUUID("Rig",rig);
        tag.putUUID("Id",receipt.id());
        tag.putUUID("Operator",receipt.operator());
        tag.putInt("Group",receipt.group());
        tag.putLong("Source",receipt.source().asLong());
        tag.put("Cargo",receipt.cargo().save());
        if (receipt.peel()!=null) tag.putByte("Peel",receipt.peel().packed());
        return tag;
    }

    private TendrilCut.Receipt read(Path path) throws IOException {
        require(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS),"触手收据不存在或异常");
        byte[] raw;
        try (var stream = Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)) {
            raw = stream.readNBytes(LIMIT+1);
        }
        require(raw.length>4 && raw.length<=LIMIT,"触手收据长度异常");
        var checksum = new CRC32C();
        checksum.update(raw,0,raw.length-4);
        var in = new DataInputStream(new ByteArrayInputStream(raw));
        var tag = NbtIo.read(in,NbtAccounter.create(4L*LIMIT));
        require(in.available()==4 && in.readInt()==(int)checksum.getValue(),"触手收据校验失败");
        var cargo = BlockCargo.read(tag.getCompound("Cargo"));
        var result = new TendrilCut.Receipt(tag.getUUID("Id"),tag.getInt("Group"),tag.getUUID("Operator"),
                BlockPos.of(tag.getLong("Source")),cargo,
                tag.contains("Peel")?FlowPath.Peel.unpack(tag.getByte("Peel")):null);
        require(encode(result).equals(tag) && TendrilCut.source(result.group()) && (TendrilCut.group(result.group())?BeamExcavation.natural(cargo.state()):StormLift.material(cargo.state())),
                "触手收据材料、版本或归属不符");
        return result;
    }

    TendrilCut.Receipt pending() {
        require(Files.notExists(intended,LinkOption.NOFOLLOW_LINKS),"触手拆取存在未确认意图，暂停核账");
        if (Files.notExists(held,LinkOption.NOFOLLOW_LINKS)) return null;
        try {
            return read(held);
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("触手实材收据不可读，暂停核账",e);
        }
    }

    // CREATE_NEW excludes another outstanding debit, even if a callback obtained a second controller.
    void prepare(TendrilCut.Receipt receipt) {
        require(pending()==null,"已有触手实材等待入账");
        var folder = intended.getParent();
        boolean createdIntent = false;
        try {
            boolean created = Files.notExists(folder,LinkOption.NOFOLLOW_LINKS);
            Files.createDirectories(folder);
            var bytes = new ByteArrayOutputStream();
            var out = new DataOutputStream(bytes);
            NbtIo.write(encode(receipt),out);
            var checksum = new CRC32C();
            checksum.update(bytes.toByteArray());
            out.writeInt((int)checksum.getValue());
            require(bytes.size()<=LIMIT,"触手收据超出上限");
            try (var file = FileChannel.open(intended,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)) {
                createdIntent = true;
                ByteBuffer buffer = ByteBuffer.wrap(bytes.toByteArray());
                while (buffer.hasRemaining()) file.write(buffer);
                file.force(true);
            }
            StageSupplyFile.DirSync.sync(folder);
            if (created) StageSupplyFile.DirSync.sync(folder.getParent());
            require(encode(read(intended)).equals(encode(receipt)),"触手拆取意图回读不符");
        } catch (IOException | RuntimeException e) {
            if (createdIntent) {
                // No world block has been removed yet; clean up the exclusively created .intent so
                // a transient fsync/readback failure does not permanently block future debits.
                try {
                    Files.deleteIfExists(intended);
                    StageSupplyFile.DirSync.sync(folder);
                } catch (IOException cleanupEx) {
                    e.addSuppressed(cleanupEx);
                }
            }
            if (e instanceof IllegalStateException ise) throw ise;
            throw new IllegalStateException("无法写入触手拆取意图",e);
        }
    }

    // Only after GrowthChunk has durably observed air. An interrupted intent is never
    // promoted based on a later air block, which may have an entirely unrelated origin.
    void commit(TendrilCut.Receipt receipt) {
        try {
            require(Files.notExists(held,LinkOption.NOFOLLOW_LINKS) && encode(read(intended)).equals(encode(receipt)),
                    "触手拆取意图已变化");
            Files.move(intended,held,StandardCopyOption.ATOMIC_MOVE);
            StageSupplyFile.DirSync.sync(held.getParent());
            require(encode(read(held)).equals(encode(receipt)),"触手收据回读不符");
        } catch (IOException e) {
            throw new IllegalStateException("触手扣款未能确认，暂停核账",e);
        }
    }

    boolean ack(UUID id) {
        var current = pending();
        if (current==null || !current.id().equals(id)) return false;
        try {
            Files.delete(held);
            StageSupplyFile.DirSync.sync(held.getParent());
            return true;
        } catch (IOException e) {
            throw new IllegalStateException("触手收据确认失败，接收方须按原编号去重",e);
        }
    }
}
