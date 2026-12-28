package io.github.resetsai.witherstorm.flex.volume;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.zip.GZIPOutputStream;

/** Independent, in-memory negative fixtures. No game files or model are needed. */
public final class StormVolumeMalformed {
    private static final String JSON="""
            {"format":"SVOL1LE","file":"blocks.svol.gz","sha256":"HASH",
             "minecraft_java":"1.21.1","data_version":3955,"axes":["east","up","south"],
             "origin":[0,0,0],"front":[0,0,1],"room_offset":[0,0,0],"core_bounds":[[0,0,0],[1,1,1]],
             "min":[-65,-2,-1],"max_exclusive":[66,2,2],"size":[131,4,3],"allowed_y_offset":[-2030,2030],
             "box_count":3,"block_count":1560,"palette":["minecraft:air","minecraft:stone"],
             "state_counts":[0,1560],"groups":[{"id":"root","name":"Root","parent":null,
             "path":[[-65,-2,-1]],"attachment":null,"min":[-65,-2,-1],"max_exclusive":[66,2,2],
             "box_count":3,"block_count":1560}]}
            """;
    private static final String NODE="""
            ,{"id":"CHILD","name":"Leaf","parent":"PARENT","path":[],
             "attachment":{"parent":[0,0,0],"member":[1,0,0],"faces":1},
             "min":[1,0,0],"max_exclusive":[2,1,1],"box_count":1,"block_count":1}
            """;
    private static int rejected;

    private static byte[] records() {
        var b=ByteBuffer.allocate(50).order(ByteOrder.LITTLE_ENDIAN);
        b.put("SVOL1LE\n".getBytes(StandardCharsets.US_ASCII));
        for (int[] box : new int[][]{{-65,-2,-1,0,0,2},{0,-2,-1,64,0,2},{-65,0,-1,66,2,2}}) {
            for (int n : box) b.putShort((short)n);
            b.put((byte)1).put((byte)0);
        }
        return b.array();
    }

    private static byte[] zip(byte[] raw) throws IOException {
        var out=new ByteArrayOutputStream();
        try (var gzip=new GZIPOutputStream(out)) { gzip.write(raw); }
        return out.toByteArray();
    }

    private static StormVolume decode(String json,byte[] zip) throws Exception {
        String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(zip));
        return StormVolume.load(new ByteArrayInputStream(json.replace("HASH",digest).getBytes(StandardCharsets.UTF_8)),
                new ByteArrayInputStream(zip));
    }

    private static void reject(String name,String json,byte[] zip,String expected) throws Exception {
        try {
            decode(json,zip);
            throw new AssertionError("Accepted "+name);
        } catch (IOException e) {
            if (!e.getMessage().contains(expected)) throw new AssertionError("Unexpected reason for "+name,e);
            rejected++;
        }
    }

    private static void metadata(String key,String replacement,String expected) throws Exception {
        reject(key,JSON.replace(key,replacement),zip(records()),expected);
    }

    public static void main(String[] args) throws Exception {
        byte[] source=records(), compressed=zip(source);
        var v=decode(JSON,compressed);
        if (v.blockCount()!=1560 || v.stateAt(-65,-2,-1)!=1 || v.stateAt(0,-2,-1)!=1
                || v.stateAt(64,-2,-1)!=0 || v.stateAt(65,0,-1)!=1) throw new AssertionError("Bit boundaries");
        // Preserve the aggregate volume, counts and bounds. Slide the second box one
        // voxel left onto bit 64, overlapping the first box by six voxels.
        var raw=ByteBuffer.wrap(records()).order(ByteOrder.LITTLE_ENDIAN);
        raw.putShort(22,(short)-1).putShort(28,(short)63);
        reject("same-layer overlap",JSON,zip(raw.array()),"Overlapping");
        raw=ByteBuffer.wrap(records()).order(ByteOrder.LITTLE_ENDIAN);
        raw.putShort(38,(short)-1);
        reject("active-layer overlap",JSON,zip(raw.array()),"Overlapping");
        raw=ByteBuffer.wrap(records()).order(ByteOrder.LITTLE_ENDIAN);
        raw.putShort(22,(short)-65).putShort(8,(short)0).putShort(14,(short)65);
        reject("order",JSON,zip(raw.array()),"YZX");
        for (int index : new int[]{0,20,21}) {
            byte[] data=records();
            data[index]=(byte)255;
            reject("record "+index,JSON,zip(data),index==0 ? "binary header" : "index");
        }
        reject("too few",JSON,zip(Arrays.copyOf(source,36)),"gzip");
        reject("too many",JSON,zip(Arrays.copyOf(source,64)),"gzip");
        reject("truncated",JSON,Arrays.copyOf(compressed,compressed.length-1),"gzip");
        reject("trailing",JSON,Arrays.copyOf(compressed,compressed.length+1),"gzip");
        byte[] two=Arrays.copyOf(compressed,compressed.length*2);
        System.arraycopy(compressed,0,two,compressed.length,compressed.length);
        reject("multiple members",JSON,two,"gzip");
        byte[] crc=compressed.clone();
        crc[crc.length-8]^=1;
        reject("CRC",JSON,crc,"checksum");
        byte[] bomb=zip(Arrays.copyOf(source,1<<20));
        ByteBuffer.wrap(bomb).order(ByteOrder.LITTLE_ENDIAN).putInt(bomb.length-4,source.length);
        reject("forged ISIZE",JSON,bomb,"gzip");
        metadata("HASH","0".repeat(64),"SHA-256 mismatch");
        metadata("SVOL1LE","SVOL2LE","format");
        metadata("blocks.svol.gz","../other.gz","filename");
        metadata("3955","3955.0","integer");
        metadata("3955","3955,\"data_version\":3955","duplicate");
        metadata("131,4","131,5","dimensions");
        metadata("minecraft:stone","minecraft:void_air","palette");
        metadata("minecraft:stone","minecraft:name[a=b,a=c]","palette");
        metadata("0,1560","0,1559","palette sum");
        metadata("1560","1559","total block count");
        metadata("[-65,-2,-1]]","[64,-2,-1]]","anchor");
        metadata("\"attachment\":null","\"attachment\":{}","missing parent");
        metadata("\"parent\":null","\"parent\":\"root\"","parent and attachment");
        reject("manifest size"," ".repeat(256*1024)+JSON,compressed,"size limit");
        reject("manifest depth","[".repeat(15)+"0"+"]".repeat(15),compressed,"depth");
        String first=NODE.replace("CHILD","first").replace("PARENT","second");
        String second=NODE.replace("CHILD","second").replace("PARENT","first");
        metadata("}]}","}"+first+second+"]}","parent chain");
        metadata("}]}","}"+first+"]}","parent chain");
        metadata("}]}","}"+first+first+"]}","duplicate group");
        metadata("}]}","}"+first.replace("[1,0,0]","[3,0,0]")+"]}","share a face");
        metadata("\"attachment\":null","\"attachment\":[]","manifest");
        System.out.printf("SVOL_REJECT rejected=%d adjacent=accepted expired=accepted%n",rejected);
    }
}
