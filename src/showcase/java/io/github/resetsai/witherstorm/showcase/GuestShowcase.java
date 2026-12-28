package io.github.resetsai.witherstorm.showcase;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;

/** Two real development clients. Only for a purpose-built integrated test world on IPv4 loopback. */
final class GuestShowcase {
    private static final Logger LOG = LogUtils.getLogger();
    private static final Path HOST = Path.of("../flex-guest/guest-signal.txt");
    private static final Path GUEST = Path.of("guest-signal.txt");
    private static final int PORT = 39144;
    private static final String ADDRESS = "127.0.0.1:" + PORT;
    private static String last;
    private static boolean began;

    static void host(IntegratedServer server, String request) throws IOException {
        if (request.equals("start")) {
            if (server.isPublished() || !server.getWorldData().getLevelName().startsWith("Showcase-"))
                throw new IllegalStateException("Lab only");
            Files.createDirectories(HOST.getParent());
            server.getConnection().startTcpServerListener(InetAddress.getByName("127.0.0.1"),PORT);
            LOG.info("FLEX_PAIR_READY loopback-only");
            request = "connect";
        }
        Files.writeString(HOST,System.nanoTime()+" "+request);
    }

    static void tick(Minecraft mc) {
        if (!mc.isGameLoadFinished() || mc.getOverlay() != null || !Files.isRegularFile(GUEST)) return;
        try {
            var line = Files.readString(GUEST).trim();
            if (line.equals(last) || !line.contains(" ")) return;
            String task = line.split(" ",2)[1];
            if (task.equals("quit") && began) {
                last = line;
                mc.stop();
                return;
            }
            if (task.equals("connect")) {
                if (!(mc.screen instanceof TitleScreen || mc.screen instanceof AccessibilityOnboardingScreen
                        || mc.screen instanceof DisconnectedScreen) || mc.level != null) return;
                last = line;
                mc.options.pauseOnLostFocus = false;
                mc.options.tutorialStep = TutorialSteps.NONE;
                mc.options.fov().set(66);
                var data = new ServerData("Flex lab",ADDRESS,ServerData.Type.LAN);
                ConnectScreen.startConnecting(new TitleScreen(),mc,ServerAddress.parseString(ADDRESS),data,false,null);
                LOG.info("FLEX_GUEST connecting");
                began = true;
                return;
            }
            if (!began || mc.player == null || mc.level == null || mc.getCurrentServer() == null
                    || !ADDRESS.equals(mc.getCurrentServer().ip)) return;
            last = line;
            LOG.info("FLEX_GUEST action={} menu={} diamonds={} at={}",task,mc.player.containerMenu.getClass().getSimpleName(),
                    mc.player.getInventory().countItem(Items.DIAMOND),mc.player.position());
            switch (task) {
                case "use" -> KeyMapping.click(mc.options.keyUse.getKey());
                case "close" -> mc.player.closeContainer();
                case "take" -> {
                    if (mc.gameMode != null && mc.player.containerMenu instanceof ChestMenu menu)
                        mc.gameMode.handleInventoryMouseClick(menu.containerId,0,0,ClickType.QUICK_MOVE,mc.player);
                }
                case "leave" -> {
                    mc.level.disconnect();
                    mc.disconnect();
                    mc.setScreen(new TitleScreen());
                }
                default -> {
                    if (task.matches("shot_[a-z0-9_]+")) Screenshot.grab(mc.gameDirectory,task+".png",
                            mc.getMainRenderTarget(),result -> LOG.info("FLEX_GUEST {}",result.getString()));
                }
            }
        } catch (IOException ex) {
            LOG.error("Guest signal error",ex);
        }
    }

    static void inspect(IntegratedServer server) {
        var grid = server.getAllLevels();
        for (var level : grid) {
            if (level.dimension().location().toString().equals("witherstorm:workshop")
                    && level.getBlockEntity(new net.minecraft.core.BlockPos(20,111,4)) instanceof net.minecraft.world.Container c)
                LOG.info("FLEX_PAIR storage={}",c.countItem(Items.DIAMOND));
        }
        for (var p : server.getPlayerList().getPlayers()) {
            LOG.info("FLEX_PAIR guest={} menu={} valid={} diamonds={} at={}",p.getGameProfile().getName().equals("FlexGuest"),
                    p.containerMenu.getClass().getName(),p.containerMenu.stillValid(p),
                    p.getInventory().countItem(Items.DIAMOND),p.position());
        }
    }

    private GuestShowcase() {}
}
