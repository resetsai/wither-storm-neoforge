package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.client.renderer.entity.NoopRenderer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

/** A throwaway actor for the offline, local Showcase. The movement mod never references this type. */
@EventBusSubscriber(modid="witherstorm",value=Dist.CLIENT)
public final class PerfFloorActor extends Entity {
    private static EntityType<PerfFloorActor> type;
    private static final ResourceLocation KEY=ResourceLocation.fromNamespaceAndPath("witherstorm","floor_probe");

    @SubscribeEvent public static void register(RegisterEvent event) {
        event.register(Registries.ENTITY_TYPE,KEY,()->type=EntityType.Builder.<PerfFloorActor>of(PerfFloorActor::new,MobCategory.MISC)
                .sized(.42f,.875f).noSave().noSummon().build(KEY.toString()));
    }

    @SubscribeEvent public static void render(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(type,NoopRenderer::new);
    }

    @SubscribeEvent public static void command(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("stormactor").requires(src->src.hasPermission(2)
                && src.getPlayer()!=null && src.getServer() instanceof IntegratedServer host
                && host.isSingleplayerOwner(src.getPlayer().getGameProfile()) && !host.isPublished()
                && host.getWorldData().getLevelName().startsWith("Showcase-") && src.getLevel()==host.overworld())
                .executes(ctx->{
                    var level=ctx.getSource().getLevel();
                    var scene=StormSupport.current(level);
                    if (scene==null) return 0;
                    var deck=new net.minecraft.core.BlockPos(0,-579,993);
                    if (scene.state(deck)==0) return 0;
                    var root=new PerfFloorActor(type,level);
                    root.setPos(scene.corner(deck,2).lerp(scene.corner(deck,7),.5).add(0,.35,0));
                    if (!level.addFreshEntity(root)) return 0;
                    var passenger=new PerfFloorActor(type,level);
                    passenger.setPos(root.position().add(0,1,0));
                    if (!level.addFreshEntity(passenger) || !passenger.startRiding(root,true)) {
                        root.discard();
                        passenger.discard();
                        return 0;
                    }
                    LogUtils.getLogger().info("FLOOR_ACTOR t={} root={} rider={}",scene.tick(),root.getUUID(),passenger.getUUID());
                    return 1;
                }));
    }

    private PerfFloorActor(EntityType<? extends PerfFloorActor> type,Level level) { super(type,level); }
    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {}
    @Override protected void readAdditionalSaveData(CompoundTag tag) {}
    @Override protected void addAdditionalSaveData(CompoundTag tag) {}
    @Override public void tick() {
        super.tick();
        if (level().isClientSide || isPassenger()) return;
        // Two real moves per simulation tick. Collision handling is the same as for any other actor.
        move(MoverType.SELF,new Vec3(0,-.055,0));
        move(MoverType.SELF,new Vec3(0,-.035,0));
        if (tickCount%4==0) LogUtils.getLogger().info("FLOOR_ACTOR t={} age={} pos={} grounded={} rider={}",
            level().getGameTime(),tickCount,position(),onGround(),getFirstPassenger()==null?null:getFirstPassenger().position());
        if (tickCount>=350) {
            for (var rider:getPassengers()) rider.discard();
            discard();
        }
    }
}
