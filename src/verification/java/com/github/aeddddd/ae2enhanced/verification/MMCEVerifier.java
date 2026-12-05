package com.github.aeddddd.ae2enhanced.verification;

import net.minecraft.world.WorldServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** 旧 serverSmoke 展开入口：委托给 {@link MMCEEmbeddedVerifier} 并保留 MMCE_PASS marker。 */
final class MMCEVerifier {
    private static final Logger LOGGER = LogManager.getLogger("AE2E-MMCE-VERIFY");

    private MMCEVerifier() {
    }

    static void verify(WorldServer world) throws Exception {
        MMCEEmbeddedVerifier verifier =
                new MMCEEmbeddedVerifier(MMCEEmbeddedVerifier.Mode.EXPAND, world, null);
        verifier.start();
        while (!verifier.isDone()) {
            verifier.tick();
        }
        if (!verifier.isPassed()) {
            throw new IllegalStateException(verifier.failureSummary());
        }
        LOGGER.info("MMCE_PASS version={} expandedAfterEdit={} blockingSlot={}",
                verifier.providerVersion(), verifier.detailsAfterEdit(), verifier.blockingSlot());
    }
}
