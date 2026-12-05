package com.github.aeddddd.ae2enhanced.verification;

import net.minecraft.world.WorldServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** 旧 serverSmoke 的 FTB 入口；只负责生命周期与 marker，断言在 {@link FTBTeamVerifier}。 */
final class FTBVerifier {
    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedsmoke");

    private static FTBTeamVerifier verifier;
    private static boolean pending;

    private FTBVerifier() {
    }

    static boolean awaiting() {
        return pending;
    }

    static void start(WorldServer world) {
        verifier = new FTBTeamVerifier(FTBTeamVerifier.Mode.LEGACY, world, null);
        verifier.start();
        pending = true;
    }

    /** 由 server tick 推进；完成后写旧 marker 并请求关服。 */
    static void tick() {
        if (!pending || verifier == null) {
            return;
        }
        verifier.tick();
        if (!verifier.isDone()) {
            return;
        }
        pending = false;
        if (verifier.isPassed()) {
            LOGGER.info("FTB_PASS version=5.4.7.2 teamType=PLAYER bindingGuard=true repeatedLeft=true");
            ServerSmokeMod.requestShutdown();
        } else {
            ServerSmokeMod.fail("FTB verification failed: " + verifier.failureSummary(), null);
        }
    }
}
