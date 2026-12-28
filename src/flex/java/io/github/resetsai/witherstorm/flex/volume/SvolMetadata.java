package io.github.resetsai.witherstorm.flex.volume;

import static io.github.resetsai.witherstorm.flex.volume.StormVolume.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Strict, bounded decoder for the 1.21.1 delivery manifest. No class names or file paths are resolved from it. */
record SvolMetadata(String sha256,Bounds bounds,long blockCount,int boxCount,List<String> palette,
                    List<Long> stateCounts,List<Group> groups,Map<String,Integer> ids,
                    Point roomOffset,Point origin,Point front,Bounds core) {
    private static final Pattern NAME=Pattern.compile("[a-z][a-z0-9_]*");
    private static final Pattern NUMBER=Pattern.compile("-?(?:0|[1-9][0-9]{0,18})(?:[.][0-9]{1,12})?");
    private static final Pattern PROPERTY=Pattern.compile("[a-z][a-z0-9_]*=[a-z0-9_]+");

    static SvolMetadata read(byte[] utf8) throws IOException {
        var input=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(utf8)).toString();
        try (var reader=new JsonReader(new StringReader(input))) {
            reader.setLenient(false);
            var root=parse(reader,0,new int[]{32768}).getAsJsonObject();
            require(reader.peek()==JsonToken.END_DOCUMENT,"trailing JSON");
            return decode(root);
        } catch (IllegalArgumentException | IllegalStateException | ArithmeticException e) {
            throw new IOException("Invalid SVOL manifest",e);
        }
    }

    private static JsonElement parse(JsonReader in,int depth,int[] budget) throws IOException {
        require(depth<=10 && --budget[0]>=0,"manifest depth or token limit");
        return switch (in.peek()) {
            case BEGIN_OBJECT -> {
                in.beginObject();
                var obj=new JsonObject();
                while (in.hasNext()) {
                    String k=in.nextName();
                    require(k.length()<=64 && !obj.has(k),"duplicate or oversized field");
                    obj.add(k,parse(in,depth+1,budget));
                }
                in.endObject();
                yield obj;
            }
            case BEGIN_ARRAY -> {
                in.beginArray();
                var values=new JsonArray();
                while (in.hasNext()) values.add(parse(in,depth+1,budget));
                in.endArray();
                yield values;
            }
            case NULL -> { in.nextNull(); yield JsonNull.INSTANCE; }
            case STRING -> {
                String s=in.nextString();
                require(s.length()<=512,"string too long");
                yield new JsonPrimitive(s);
            }
            case NUMBER -> {
                String s=in.nextString();
                require(NUMBER.matcher(s).matches(),"unsupported number");
                yield new JsonPrimitive(new BigDecimal(s));
            }
            default -> throw new IOException("Invalid SVOL JSON value");
        };
    }

    private static void require(boolean valid,String message) throws IOException {
        if (!valid) throw new IOException("Invalid SVOL manifest: "+message);
    }

    private static JsonElement field(JsonObject obj,String key) throws IOException {
        require(obj.has(key),"missing "+key);
        return obj.get(key);
    }

    private static String text(JsonElement value) throws IOException {
        require(value.isJsonPrimitive() && value.getAsJsonPrimitive().isString(),"expected string");
        return value.getAsString();
    }

    private static long integer(JsonElement v) throws IOException {
        require(v.isJsonPrimitive() && v.getAsJsonPrimitive().isNumber() && v.getAsBigDecimal().scale()==0,"expected integer");
        return v.getAsBigDecimal().longValueExact();
    }

    private static int small(JsonElement v) throws IOException { return Math.toIntExact(integer(v)); }

    private static JsonArray array(JsonElement v,int n) throws IOException {
        require(v.isJsonArray() && (n<0 || v.getAsJsonArray().size()==n),"invalid array");
        return v.getAsJsonArray();
    }

    private static Point point(JsonElement v) throws IOException {
        var p=array(v,3);
        return new Point(small(p.get(0)),small(p.get(1)),small(p.get(2)));
    }

    private static Bounds bounds(Point a,Point b) throws IOException {
        require(Math.min(a.x(),Math.min(a.y(),a.z()))>=Short.MIN_VALUE
                && Math.max(b.x(),Math.max(b.y(),b.z()))<=Short.MAX_VALUE
                && a.x()<b.x() && a.y()<b.y() && a.z()<b.z(),"empty or oversized box");
        return new Bounds(a.x(),a.y(),a.z(),b.x(),b.y(),b.z());
    }

    private static Bounds bounds(JsonObject o) throws IOException {
        return bounds(point(field(o,"min")),point(field(o,"max_exclusive")));
    }

    private static boolean state(String s) {
        if (!s.startsWith("minecraft:")) return false;
        int bracket=s.indexOf('[');
        String name=s.substring(10,bracket<0?s.length():bracket);
        if (!NAME.matcher(name).matches() || name.equals("air") || name.equals("cave_air") || name.equals("void_air")) return false;
        if (bracket<0) return true;
        if (!s.endsWith("]")) return false;
        String previous="";
        for (var pair : s.substring(bracket+1,s.length()-1).split(",",-1)) {
            if (!PROPERTY.matcher(pair).matches()) return false;
            String key=pair.substring(0,pair.indexOf('='));
            if (previous.compareTo(key)>=0) return false;
            previous=key;
        }
        return true;
    }

    private static SvolMetadata decode(JsonObject root) throws IOException {
        require(text(field(root,"format")).equals("SVOL1LE") && text(field(root,"file")).equals("blocks.svol.gz")
                && text(field(root,"minecraft_java")).equals("1.21.1") && small(field(root,"data_version"))==3955,
                "format, filename or version");
        var axes=array(field(root,"axes"),3);
        require(text(axes.get(0)).equals("east") && text(axes.get(1)).equals("up") && text(axes.get(2)).equals("south"),
                "axis order");
        var hash=text(field(root,"sha256"));
        require(hash.matches("[0-9A-Fa-f]{64}"),"SHA-256");
        var box=bounds(root);
        var size=point(field(root,"size"));
        var offset=array(field(root,"allowed_y_offset"),2);
        require(box.x1()-box.x0()==size.x() && box.y1()-box.y0()==size.y() && box.z1()-box.z0()==size.z()
                && small(offset.get(0))==-2032-box.y0() && small(offset.get(1))==2032-box.y1()
                && size.y()<=4064,"dimensions or offsets");
        var corePair=array(field(root,"core_bounds"),2);
        var core=bounds(point(corePair.get(0)),point(corePair.get(1)));
        require(box.contains(core.x0(),core.y0(),core.z0()) && box.contains(core.x1()-1,core.y1()-1,core.z1()-1),
                "core outside volume");
        int boxes=small(field(root,"box_count"));
        long blocks=integer(field(root,"block_count"));
        require(boxes>0 && boxes<=1_250_000 && boxes<=blocks && blocks<=box.volume(),"counts or box budget");
        var input=array(field(root,"palette"),-1);
        require(input.size()>=2 && input.size()<=256,"palette size");
        var counts=array(field(root,"state_counts"),input.size());
        var palette=new ArrayList<String>();
        var totals=new ArrayList<Long>();
        long sum=0;
        for (int i=0;i<input.size();i++) {
            var s=text(input.get(i));
            long n=integer(counts.get(i));
            require((i==0 ? s.equals("minecraft:air") && n==0 : state(s)) && !palette.contains(s)
                    && n>=0 && n<=blocks,"invalid palette or count");
            palette.add(s);
            totals.add(n);
            sum=Math.addExact(sum,n);
        }
        require(sum==blocks,"palette sum");
        var entries=array(field(root,"groups"),-1);
        require(entries.size()>=1 && entries.size()<=256,"group count");
        var groups=new ArrayList<Group>();
        var ids=new HashMap<String,Integer>();
        int roots=0;
        for (var node : entries) {
            var g=group(node.getAsJsonObject());
            require(ids.putIfAbsent(g.id(),groups.size())==null,"duplicate group ID");
            groups.add(g);
            if (g.parent()==null) roots++;
        }
        require(roots==1,"expected one root");
        for (var g : groups) {
            var seen=new HashSet<String>();
            for (var p=g;p.parent()!=null;p=groups.get(ids.get(p.parent())))
                require(seen.add(p.id()) && ids.containsKey(p.parent()),"invalid group parent chain");
        }
        return new SvolMetadata(hash,box,blocks,boxes,List.copyOf(palette),List.copyOf(totals),List.copyOf(groups),
                Map.copyOf(ids),point(field(root,"room_offset")),point(field(root,"origin")),point(field(root,"front")),core);
    }

    private static Group group(JsonObject g) throws IOException {
        String id=text(field(g,"id")), name=text(field(g,"name"));
        require(NAME.matcher(id).matches() && !name.isBlank(),"group ID or name");
        String parent=field(g,"parent").isJsonNull() ? null : text(g.get("parent"));
        var path=new ArrayList<Point>();
        for (var p : array(field(g,"path"),-1)) path.add(point(p));
        Attachment joint=null;
        if (!field(g,"attachment").isJsonNull()) {
            var link=g.get("attachment").getAsJsonObject();
            var a=point(field(link,"parent"));
            var b=point(field(link,"member"));
            long faces=integer(field(link,"faces"));
            require(faces>0 && Math.abs((long)a.x()-b.x())+Math.abs((long)a.y()-b.y())
                    +Math.abs((long)a.z()-b.z())==1,"attachment must share a face");
            joint=new Attachment(a,b,faces);
        }
        require((joint==null)==(parent==null),"parent and attachment disagree");
        var eye=g.has("eye") ? point(g.get("eye")) : null;
        var angles=new ArrayList<Double>();
        if (g.has("rotation_yxz_deg")) for (var angle : array(g.get("rotation_yxz_deg"),3)) {
            require(angle.isJsonPrimitive() && angle.getAsJsonPrimitive().isNumber()
                    && Math.abs(angle.getAsDouble())<=360,"invalid rotation");
            angles.add(angle.getAsDouble());
        }
        var tip=g.has("underside_tip") ? point(g.get("underside_tip")) : null;
        var bounds=bounds(g);
        long n=integer(field(g,"block_count"));
        int k=small(field(g,"box_count"));
        require(k>0 && k<=n && n<=bounds.volume() && (joint==null || joint.faces()<=6*n),"group counts");
        return new Group(id,name,parent,path,joint,bounds,n,k,tip,eye,angles);
    }
}
