package com.github.aeddddd.ae2enhanced.verification;

import org.apache.logging.log4j.LogManager;

/** 旧 serverSmoke 入口的薄封装；真实断言与场景共用 {@link CraftTweakerGuideVerifier}。 */
final class GuideVerifier {
    private GuideVerifier() {
    }

    static void verify() {
        CraftTweakerGuideVerifier verifier = new CraftTweakerGuideVerifier(
                CraftTweakerGuideVerifier.Mode.LEGACY, null, null);
        verifier.start();
        verifier.tick();
        if (!verifier.isPassed()) {
            throw new IllegalStateException(verifier.failureReason());
        }
        LogManager.getLogger("ae2enhancedsmoke").info("GUIDE_PASS revision={} entries={} bytes={}",
                verifier.snapshotRevision(), verifier.pageCount(), verifier.encodedBytes());
    }
}
