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
import java.util.Arrays;
import java.util.UUID;
import java.util.zip.CRC32C;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;

/** A single writer on the server thread. Never substitute an empty store for unreadable data. */
final class StageSupplyFile {
    /** Thrown only when commit failed strictly before ATOMIC_MOVE reached the target file. */
    static final class PreCommitException extends IllegalStateException {
        PreCommitException(String message,Throwable cause) { super(message,cause); }
    }

    private static final int LIMIT = 4*1024*1024;
    private static final int PAGE_LIMIT = 72*1024;
    private final Path folder,head;
    private byte[] committed;

    StageSupplyFile(ServerLevel world,UUID stage) {
        folder = world.getServer().getWorldPath(LevelResource.ROOT).resolve("data")
                .resolve("witherstorm_stage_supply").resolve(stage.toString());
        head = folder.resolve("current.nbt");
    }

    private void checkPath() {
        require(!Files.isSymbolicLink(folder) && !Files.isSymbolicLink(folder.getParent())
                && !Files.isSymbolicLink(folder.getParent().getParent()),"整模物料目录异常");
    }

    private static byte[] read(Path file,int limit) {
        require(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS),"整模物料文件缺失或异常");
        try (var stream=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)) {
            long length=Files.size(file);
            require(length>4 && length<=limit,"整模物料记录长度异常");
            var bytes=stream.readNBytes((int)length);
            require(bytes.length==length && stream.read()==-1,"整模物料记录截断或正在变化");
            return bytes;
        } catch (IOException e) {
            throw new IllegalStateException("无法读取整模物料记录",e);
        }
    }

    private static CompoundTag decode(byte[] bytes,int limit) {
        var crc=new CRC32C();
        crc.update(bytes,0,bytes.length-4);
        require((int)crc.getValue()==ByteBuffer.wrap(bytes).getInt(bytes.length-4),"整模物料校验失败");
        try (var in=new DataInputStream(new ByteArrayInputStream(bytes,0,bytes.length-4))) {
            var tag=NbtIo.read(in,NbtAccounter.create(8L*limit));
            require(in.available()==0,"整模物料记录含多余数据");
            return tag;
        } catch (IOException e) {
            throw new IllegalStateException("整模物料记录无法解析",e);
        }
    }

    CompoundTag open() {
        checkPath();
        if (Files.notExists(folder,LinkOption.NOFOLLOW_LINKS)) return null;
        committed=read(head,LIMIT);
        return decode(committed,LIMIT);
    }

    void current() {
        checkPath();
        require(committed==null ? Files.notExists(folder,LinkOption.NOFOLLOW_LINKS)
                : Arrays.equals(committed,read(head,LIMIT)),"整模物料账本已变化，禁止覆盖或确认");
    }

    CompoundTag page(UUID id) {
        return decode(read(folder.resolve(id+".ids"),PAGE_LIMIT),PAGE_LIMIT);
    }

    void seal(UUID id,CompoundTag page) {
        try {
            current();
        } catch (RuntimeException ex) {
            throw new PreCommitException(ex.getMessage(),ex);
        }
        write(folder.resolve(id+".ids"),page,PAGE_LIMIT,false);
    }

    /** Remove an unreferenced sealed page file after main-ledger PreCommitException rollback. */
    void unlinkSealed(UUID id) {
        if (id==null) return;
        try {
            if (Files.deleteIfExists(folder.resolve(id+".ids"))) sync(folder);
        } catch (IOException ignored) {
            // Unreferenced page is ignored on reload; best-effort cleanup avoids orphan accumulation.
        }
    }

    void commit(CompoundTag state) {
        try {
            current();
        } catch (RuntimeException ex) {
            throw new PreCommitException(ex.getMessage(),ex);
        }
        committed=write(head,state,LIMIT,true);
    }

    static final class DirSync {
        static void sync(Path directory) throws IOException {
            if (directory!=null && directory.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                try (var dir=FileChannel.open(directory,StandardOpenOption.READ)) { dir.force(true); }
            }
        }
    }

    private static void sync(Path directory) throws IOException {
        DirSync.sync(directory);
    }

    private byte[] write(Path file,CompoundTag tag,int limit,boolean replace) {
        Path tmp=null;
        boolean moved=false;
        try {
            var bytes=new ByteArrayOutputStream();
            var out=new DataOutputStream(bytes);
            NbtIo.write(tag,out);
            var crc=new CRC32C();
            crc.update(bytes.toByteArray());
            out.writeInt((int)crc.getValue());
            require(bytes.size()<=limit,"整模物料记录超出上限");
            byte[] data=bytes.toByteArray();
            require(decode(data,limit).equals(tag),"整模物料编码回读不符");
            Files.createDirectories(folder);
            if (!replace) require(Files.notExists(file,LinkOption.NOFOLLOW_LINKS),"整模凭据分页冲突");
            tmp=folder.resolve(UUID.randomUUID()+".partial");
            try (var channel=FileChannel.open(tmp,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)) {
                var buffer=ByteBuffer.wrap(data);
                while (buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            require(Arrays.equals(read(tmp,limit),data),"整模物料写入不完整");
            Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            moved=true;
            // Directory sync is available on POSIX. The first commit creates two directories.
            sync(folder);
            if (committed==null) {
                sync(folder.getParent());
                sync(folder.getParent().getParent());
            }
            require(Arrays.equals(read(file,limit),data),"整模物料提交后回读不符");
            return data;
        } catch (IOException | RuntimeException e) {
            if (!moved) {
                if (tmp!=null) try { Files.deleteIfExists(tmp); } catch (IOException ignored) {}
                if (e instanceof PreCommitException pre) throw pre;
                throw new PreCommitException("整模物料存盘失败，暂停交付",e);
            }
            if (e instanceof IllegalStateException ise) throw ise;
            throw new IllegalStateException("整模物料提交后校验失败，暂停交付",e);
        }
    }
}
