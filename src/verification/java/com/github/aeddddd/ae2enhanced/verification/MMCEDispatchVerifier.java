package com.github.aeddddd.ae2enhanced.verification;

import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** 旧 serverSmoke 派发入口：把 EventBus tick 转交给 {@link MMCEEmbeddedVerifier} 实例。 */
@Mod.EventBusSubscriber(modid = ServerSmokeMod.MOD_ID)
public final class MMCEDispatchVerifier {
    private static final Logger LOGGER = LogManager.getLogger("AE2E-MMCE-VERIFY");
    private static MMCEEmbeddedVerifier verifier;

    private MMCEDispatchVerifier() {
    }

    static void start(WorldServer world) throws Exception {
        MMCEEmbeddedVerifier next =
                new MMCEEmbeddedVerifier(MMCEEmbeddedVerifier.Mode.DISPATCH, world, null);
        next.start();
        verifier = next;
    }

    static boolean awaiting() {
        return verifier != null;
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (verifier == null || event.phase != TickEvent.Phase.END) {
            return;
        }
        try {
            if (!verifier.isDone()) {
                verifier.tick();
            }
            if (!verifier.isDone()) {
                return;
            }
            if (!verifier.isPassed()) {
                throw new IllegalStateException(verifier.failureSummary());
            }
            LOGGER.info("MMCE_DISPATCH_PASS version={} accepted=true output=diamond boneAccepted=true",
                    verifier.providerVersion());
            verifier = null;
            ServerSmokeMod.requestShutdown();
        } catch (Throwable throwable) {
            verifier = null;
            ServerSmokeMod.fail("MMCE dispatch failed: " + throwable, throwable);
        }
    }
}
