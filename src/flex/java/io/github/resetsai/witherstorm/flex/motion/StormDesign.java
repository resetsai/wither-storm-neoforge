package io.github.resetsai.witherstorm.flex.motion;

import com.google.gson.Gson;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/** A read-only SVOL and its matching bind pose. No chunk writes, entities or game-level assumptions. */
public final class StormDesign {
    public static final String DIRECTORY="/data/witherstorm/volumes/storm-v1/";
    public record Arm(int index,String id,List<Double> radii,double root,double authoredRoll) {
        public Arm { radii=List.copyOf(radii); }
    }
    public record Head(int index,String id,boolean open,double neck,double hinge) {}
    public record Pigment(int rgb,double emission) {}
    private record Binding(String manifest,List<Arm> arms,List<Head> heads,List<Pigment> palette) {}
    final CentralJaw centralJaw;
    private final StormVolume volume;
    private final List<Arm> arms;
    private final List<Head> heads;
    private final List<Pigment> palette;

    private StormDesign(StormVolume volume,Binding binding) throws IOException {
        this.volume=volume;
        try (var stream=resource("/data/witherstorm/rig/storm-v1-jaw.json")) {
            centralJaw=CentralJaw.read(stream,binding.manifest());
        }
        arms=List.copyOf(binding.arms());
        heads=List.copyOf(binding.heads());
        palette=List.copyOf(binding.palette());
        if (volume.groups().size()!=21 || arms.size()!=13 || heads.size()!=3 || palette.size()!=volume.palette().size())
            throw new IOException("Wrong selection or palette count");
        for (int i=0;i<arms.size();i++) {
            var a=arms.get(i);
            int index=i<8? i+2:i+8;
            var g=volume.groups().get(index);
            if (a.index()!=index || !g.id().equals(a.id()) || g.path().size()!=a.radii().size()
                    || !(a.root()>=0 && a.root()<0.5) || a.radii().stream().anyMatch(r->!(r>0 && r<=200)))
                throw new IOException("Armature mismatch: "+a.id());
        }
        for (int i=0;i<3;i++) {
            int index=10+i*2;
            var h=heads.get(i);
            var g=volume.groups().get(index);
            if (h.open()!=(index==12) || h.index()!=index || !g.id().equals(h.id()) || g.eye()==null || g.rotationYxzDeg().size()!=3
                    || !g.id().equals(volume.groups().get(index+1).parent()) || !(h.neck()<h.hinge() && h.hinge()<-100))
                throw new IOException("Head attachment mismatch: "+h.id());
        }
    }

    private static InputStream resource(String name) throws IOException {
        var input=StormDesign.class.getResourceAsStream(name);
        if (input==null) throw new IOException("Missing model resource: "+name);
        return input;
    }

    public static StormDesign bundled() throws IOException {
        try (var json=resource(DIRECTORY+"volume.json");var data=resource(DIRECTORY+"blocks.svol.gz")) {
            return read(json,data);
        }
    }

    public static StormDesign from(Path dataDirectory) throws IOException {
        try (var json=Files.newInputStream(dataDirectory.resolve("volume.json"));
             var data=Files.newInputStream(dataDirectory.resolve("blocks.svol.gz"))) {
            return read(json,data);
        }
    }

    private static StormDesign read(InputStream json,InputStream data) throws IOException {
        Binding binding;
        try (var stream=resource("/data/witherstorm/rig/storm-v1.json")) {
            binding=new Gson().fromJson(new String(stream.readNBytes(65536),StandardCharsets.UTF_8),Binding.class);
        }
        byte[] manifest=json.readNBytes(131072);
        try {
            var digest=MessageDigest.getInstance("SHA-256").digest(manifest);
            if (!HexFormat.of().formatHex(digest).equals(binding.manifest()) || json.read()!=-1)
                throw new IOException("Motion rig and SVOL manifest are from different revisions");
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
        return new StormDesign(StormVolume.load(new ByteArrayInputStream(manifest),data),binding);
    }

    public StormVolume volume() { return volume; }
    public List<Arm> arms() { return arms; }
    public List<Head> heads() { return heads; }
    public Pigment pigment(int state) { return palette.get(state); }
}
