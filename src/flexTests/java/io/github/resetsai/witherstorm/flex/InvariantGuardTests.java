package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Locks the wound-reason vocabulary that repair and lining tests already depend on. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class InvariantGuardTests {
    private static final Set<String> REQUIRED = Set.of(
            "READY", "UNREGISTERED", "INTACT", "PROTECTED", "GLASS",
            "OCCUPIED", "DISCONNECTED", "PROTECTED_FACE", "GLASS_FACE", "NO_FACE");

    private InvariantGuardTests() {}

    @GameTest(template = "joint")
    public static void woundReasonsStayNamed(GameTestHelper h) {
        var names = Arrays.stream(WoundFront.Reason.values()).map(Enum::name).collect(Collectors.toSet());
        h.assertTrue(names.equals(REQUIRED), "WoundFront reasons changed " + names);
        for (var reason : WoundFront.Reason.values())
            h.assertTrue(!reason.text().isBlank(), "Blank wound reason " + reason);
        LogUtils.getLogger().info("INVARIANT_WOUND reasons={}", names.size());
        h.succeed();
    }
}
