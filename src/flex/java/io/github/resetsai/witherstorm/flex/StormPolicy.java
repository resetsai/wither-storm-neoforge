package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;

/** Only target selection. Neither management nor an allow entry grants world edit permission. */
final class StormPolicy {
    enum Mode { MONSTERS, ALL, NONE }
    static final int LOW=8,HIGH=96,LIMIT=32;
    private static final UUID EMPTY=new UUID(0,0);
    private final UUID stage;
    private UUID manager;
    private Mode mode=Mode.MONSTERS;
    private int range=HIGH;
    private final Map<ResourceLocation,Boolean> types=new LinkedHashMap<>();
    private final Map<UUID,Boolean> players=new LinkedHashMap<>();

    StormPolicy(UUID stage,UUID manager) {
        this.stage=stage;
        transfer(manager);
    }

    UUID manager() { return manager; }

    boolean manages(UUID storm,UUID player) {
        return stage.equals(storm) && manager!=null && manager.equals(player);
    }
    void transfer(UUID id) {
        require(!EMPTY.equals(id),"委托人 UUID 无效");
        manager=id;
    }
    void mode(Mode mode) { this.mode=mode; }
    void range(int radius) {
        require(radius>=LOW && radius<=HIGH,"观察半径超出范围");
        range=radius;
    }
    int range() { return range; }

    void reset() {
        mode=Mode.MONSTERS;
        range=HIGH;
        types.clear();
        players.clear();
    }

    private static <T> void set(Map<T,Boolean> list,T id,Boolean allow) {
        if (allow==null) {
            require(list.remove(id)!=null,"没有这一条记录");
            return;
        }
        require(list.size()<LIMIT || list.containsKey(id),"名单最多 "+LIMIT+" 项，请先移除一项");
        list.put(id,allow);
    }

    void type(ResourceLocation type,Boolean allow) {
        require(type.toString().length()<=128 && (allow==null || BuiltInRegistries.ENTITY_TYPE.containsKey(type)),
                "未知实体类型或标识过长");
        set(types,type,allow);
    }
    void player(UUID id,Boolean allow) {
        require(!EMPTY.equals(id),"玩家 UUID 无效");
        set(players,id,allow);
    }

    boolean allows(UUID storm,LivingEntity entity) {
        if (!stage.equals(storm) || entity==null || !entity.isAlive() || entity.isRemoved()
                || entity.isSpectator() || entity instanceof Player p && p.isCreative()) return false;
        // Never resolve the owner entity. Their UUID remains authoritative while offline.
        if (manager!=null && (manager.equals(entity.getUUID()) ||
                entity instanceof OwnableEntity pet && manager.equals(pet.getOwnerUUID()))) return false;
        var type=types.get(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()));
        var player=entity instanceof Player?players.get(entity.getUUID()):null;
        if (Boolean.FALSE.equals(type) || Boolean.FALSE.equals(player)) return false;
        if (Boolean.TRUE.equals(type) || Boolean.TRUE.equals(player)) return true;
        return mode==Mode.ALL || mode==Mode.MONSTERS && entity.getType().getCategory()==MobCategory.MONSTER;
    }

    private static <T> String list(Map<T,Boolean> entries) {
        if (entries.isEmpty()) return "空";
        var text=new java.util.StringJoiner(" ");
        entries.forEach((key,include)->text.add((include?"+":"−")+key));
        return text.toString();
    }

    String status() {
        return "风暴 "+stage+" · 受托人 "+(manager==null?"无":manager)
                +" · 基准 "+mode.name().toLowerCase(java.util.Locale.ROOT)+" · 观察半径 "+range
                +" 格\n类型 "+list(types)+"\n玩家 "+list(players);
    }

    private static <T> ListTag encode(Map<T,Boolean> entries) {
        ListTag result=new ListTag();
        entries.forEach((id,allow)->result.add(StringTag.valueOf((allow?"+":"-")+id)));
        return result;
    }

    CompoundTag save() {
        var tag=new CompoundTag();
        tag.putUUID("Stage",stage);
        tag.putInt("Version",1);
        if (manager!=null) tag.putUUID("Manager",manager);
        tag.putString("Mode",mode.name());
        tag.putInt("Range",range);
        tag.put("Types",encode(types));
        tag.put("Players",encode(players));
        return tag;
    }

    static UUID uuid(String input) {
        UUID id=UUID.fromString(input);
        require(!EMPTY.equals(id) && id.toString().equalsIgnoreCase(input),"请输入完整 UUID");
        return id;
    }

    private static <T> void decode(CompoundTag tag,String key,Map<T,Boolean> list,Function<String,T> parser) {
        require(tag.contains(key,Tag.TAG_LIST),"无目标列表");
        var values=(ListTag)tag.get(key);
        require(values.size()<=LIMIT && (values.isEmpty() || values.getElementType()==Tag.TAG_STRING),"目标列表无效");
        for (int i=0;i<values.size();i++) {
            var value=values.getString(i);
            require(value.length()>1 && value.length()<=129 && (value.startsWith("-") || value.startsWith("+")),
                    "记录格式无效");
            var id=parser.apply(value.substring(1));
            require(list.putIfAbsent(id,value.startsWith("+"))==null,"有重复的目标记录");
        }
    }

    static StormPolicy load(UUID stage,CompoundTag parent) {
        var policy=new StormPolicy(stage,null);
        if (!parent.contains("Targeting")) return policy;
        var tag=parent.getCompound("Targeting");
        try {
            require(tag.getInt("Version")==1 && stage.equals(tag.getUUID("Stage")),"风暴标识或版本不一致");
            if (tag.contains("Manager")) policy.transfer(tag.getUUID("Manager"));
            policy.mode(Mode.valueOf(tag.getString("Mode")));
            policy.range(tag.getInt("Range"));
            decode(tag,"Types",policy.types,ResourceLocation::parse);
            decode(tag,"Players",policy.players,StormPolicy::uuid);
            return policy;
        } catch (RuntimeException invalid) {
            com.mojang.logging.LogUtils.getLogger().warn("Invalid targeting policy for {}. Disabling acquisition",stage,invalid);
            var disabled=new StormPolicy(stage,null);
            disabled.mode(Mode.NONE);
            return disabled;
        }
    }
}
