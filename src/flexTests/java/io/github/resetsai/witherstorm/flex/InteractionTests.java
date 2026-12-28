package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class InteractionTests {
    private static final BlockPos CHEST = new BlockPos(8,1,4);

    private abstract static class Test extends RigFixture {
        int frame;
        long sequence;
        final ServerPlayer a = PlayerFixture.make(world,"VolumeA");
        final ServerPlayer b = PlayerFixture.make(world,"VolumeB");

        Test(GameTestHelper h, int index) { super(h,index); }

        void face(ServerPlayer p, double distance) {
            var map = rig.projected().map;
            PlayerFixture.look(p,map.project(8.5+distance,2.62,4.5),map.project(8.5,1.4,4.5));
        }

        ActionPacket proposal(BlockPos local, Direction face, long pose, long revision) {
            var request = new ActionPacket(rig.id(),pose,revision,++sequence,ActionPacket.Kind.USE,
                    InteractionHand.MAIN_HAND,local,face);
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(),grid.registryAccess(),ConnectionType.NEOFORGE);
            try {
                ActionPacket.CODEC.encode(buffer,request);
                var decoded = ActionPacket.CODEC.decode(buffer);
                h.assertTrue(decoded.equals(request) && !buffer.isReadable(),"action codec");
                return decoded;
            } finally { buffer.release(); }
        }

        ActionPacket chest() { return proposal(CHEST,Direction.EAST,rig.version(),rig.revision()); }

        ChestMenu open(ServerPlayer p) {
            face(p,2.8);
            h.assertTrue(rig.actions.handle(access(p),chest()),"open failed " + Aim.pick(p,rig.projected()));
            h.assertTrue(p.containerMenu instanceof ChestMenu && p.containerMenu.stillValid(p),"invalid menu");
            return (ChestMenu)p.containerMenu;
        }

        @Override void cleanup() {
            if (a.containerMenu != a.inventoryMenu) a.closeContainer();
            if (b.containerMenu != b.inventoryMenu) b.closeContainer();
        }
    }

    @GameTest(template = "joint", timeoutTicks = 400)
    public static void rejectForeignTargets(GameTestHelper h) {
        new Test(h,1) {
            final BlockPos screen = anchor.offset(10,2,4);
            ActionPacket first;
            int rejected;

            void deny(ActionPacket p, String reason) {
                h.assertTrue(!rig.actions.handle(access(a),p) && a.containerMenu == a.inventoryMenu,reason);
                rejected++;
            }

            @Override boolean sample() {
                switch (++frame) {
                    case 1 -> {
                        face(a,2.8);
                        first = chest();
                        h.assertTrue(Aim.pick(a,rig.projected()).pos().equals(CHEST),"aim was never on target");
                        world.setBlockAndUpdate(screen,Blocks.OBSIDIAN.defaultBlockState());
                        deny(first,"terrain occlusion");
                    }
                    case 2 -> {
                        world.removeBlock(screen,false);
                        face(a,7.2);
                        deny(chest(),"out of range");
                    }
                    case 3 -> {
                        face(a,2.8);
                        deny(proposal(CHEST,Direction.WEST,rig.version(),rig.revision()),"wrong face");
                    }
                    case 4 -> deny(proposal(CHEST,Direction.EAST,rig.version(),rig.revision()+1),"wrong revision");
                    case 5 -> deny(proposal(CHEST,Direction.EAST,rig.version()+1,rig.revision()),"future pose");
                    case 6 -> {
                        a.getAbilities().mayBuild = false;
                        deny(chest(),"restricted");
                        a.getAbilities().mayBuild = true;
                    }
                    case 11 -> deny(proposal(CHEST,Direction.EAST,first.version(),rig.revision()),"stale pose");
                    case 12 -> {
                        var accepted = chest();
                        h.assertTrue(rig.actions.handle(access(a),accepted),"control click failed");
                        a.closeContainer();
                        first = accepted;
                    }
                    case 17 -> {
                        deny(first,"repeated sequence");
                        rig.setTarget("bend",-26);
                    }
                    case 61 -> {
                        deny(chest(),"old position on new pose");
                        face(a,2.8);
                        grid.removeBlock(origin.offset(CHEST),false);
                    }
                    case 62 -> {
                        deny(chest(),"empty cell");
                        LogUtils.getLogger().info("FLEX_AIM_OK denied={} accepted=1 background=clear",rejected);
                        return true;
                    }
                }
                return false;
            }

            @Override void cleanup() {
                super.cleanup();
                world.removeBlock(screen,false);
            }
        }.run(380);
    }

    private static void shift(ServerPlayer player, ChestMenu menu, int slot) {
        player.connection.handleContainerClick(new ServerboundContainerClickPacket(menu.containerId,menu.getStateId(),
                slot,0,ClickType.QUICK_MOVE,ItemStack.EMPTY,new Int2ObjectOpenHashMap<>()));
    }

    @GameTest(template = "joint", timeoutTicks = 440)
    public static void shareAndInvalidate(GameTestHelper h) {
        new Test(h,2) {
            final BlockPos at = origin.offset(CHEST);
            ChestBlockEntity box;
            ChestMenu left, right;
            ServerPlayer again;

            @Override boolean sample() {
                switch (++frame) {
                    case 1 -> {
                        box = (ChestBlockEntity)grid.getBlockEntity(at);
                        box.setItem(0,new ItemStack(Items.DIAMOND,3));
                        left = open(a);
                        right = open(b);
                        h.assertTrue(left.getContainer() == box && right.getContainer() == box,"shadow inventory");
                        rig.setTarget("bend",14);
                    }
                    case 8 -> {
                        h.assertTrue(left.stillValid(a) && right.stillValid(b),"moving chest closed");
                        shift(a,left,0);
                        shift(b,right,0);
                        h.assertTrue(a.getInventory().countItem(Items.DIAMOND) == 3 && box.isEmpty(),"concurrent withdraw");
                        for (var slot : left.slots) if (slot.getItem().is(Items.DIAMOND)) {
                            shift(a,left,slot.index);
                            break;
                        }
                        h.assertTrue(right.getSlot(0).getItem().getCount() == 3,"other player did not see deposit");
                        face(a,7.2);
                        h.assertTrue(!left.stillValid(a),"out of range");
                        shift(a,left,0);
                        h.assertTrue(box.getItem(0).getCount() == 3,"expired menu changed inventory");
                        a.closeContainer();
                        b.setServerLevel(grid);
                        h.assertTrue(!right.stillValid(b),"wrong dimension");
                        b.setServerLevel(world);
                        b.closeContainer();
                    }
                    case 13 -> {
                        left = open(a);
                        right = open(b);
                        b.disconnect();
                        h.assertTrue(!right.stillValid(b),"disconnected");
                        b.closeContainer();
                        again = PlayerFixture.connect(world,b.getGameProfile());
                        right = open(again);
                        shift(again,right,0);
                        h.assertTrue(again.getInventory().countItem(Items.DIAMOND)==3 && box.isEmpty(),"reconnect transfer");
                        grid.removeBlock(at,false);
                        grid.setBlockAndUpdate(at,Blocks.CHEST.defaultBlockState());
                        h.assertTrue(!left.stillValid(a) && !right.stillValid(again),"replaced container");
                        a.closeContainer();
                        again.closeContainer();
                    }
                    case 19 -> {
                        left = open(a);
                        rig.sleep();
                        h.assertTrue(!left.stillValid(a),"released grid");
                        rig.resume();
                    }
                    case 20 -> {
                        h.assertTrue(!left.stillValid(a),"menu revived after sleep");
                        a.closeContainer();
                        int items = a.getInventory().countItem(Items.DIAMOND)+b.getInventory().countItem(Items.DIAMOND)
                                +again.getInventory().countItem(Items.DIAMOND);
                        h.assertTrue(items == 3 && ((ChestBlockEntity)grid.getBlockEntity(at)).isEmpty(),"item conservation");
                        LogUtils.getLogger().info("FLEX_MENU_OK users=2 actualSameBE=true transferred={} staleClick=denied "
                                +"range=closed dimension=closed disconnect=closed rejoin=ok replacement=closed sleep=closed",items);
                        return true;
                    }
                }
                return false;
            }
        }.run(418);
    }
}
