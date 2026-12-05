package com.github.aeddddd.ae2enhanced.verification;

import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 旧 serverSmoke 入口的薄封装：把 ProjectE 离线验收委托给 {@link ProjectEEmcVerifier}，
 * 保留 {@code PROJECTE_PASS} marker、失败上报和关服时序。
 */
@net.minecraftforge.fml.common.Mod.EventBusSubscriber(modid = ServerSmokeMod.MOD_ID)
public final class ProjectEVerifier {
    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedintegration");
    private static final AtomicBoolean AWAITING = new AtomicBoolean();

    private static ProjectEEmcVerifier verifier;

    private ProjectEVerifier() {
    }

    public static void start(WorldServer world) {
        ProjectEEmcVerifier delegate = new ProjectEEmcVerifier(
                ProjectEEmcVerifier.Mode.LEGACY, world, null);
        delegate.start();
        verifier = delegate;
        AWAITING.set(true);
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !AWAITING.get() || verifier == null) {
            return;
        }
        ProjectEEmcVerifier current = verifier;
        try {
            current.tick();
            if (!current.isDone()) {
                return;
            }
            AWAITING.set(false);
            if (!current.isPassed()) {
                ServerSmokeMod.fail("deferred ProjectE verification failed: " + current.failureReason(),
                        current.failureCause());
                return;
            }
            LOGGER.info("PROJECTE_PASS: ownerOffline=true requesterDifferent=true itemEmc={} finalEmc={}",
                    current.itemEmc(), current.finalBalance());
            if (!MMCEDispatchVerifier.awaiting() && !FTBVerifier.awaiting()) {
                ServerSmokeMod.requestShutdown();
            }
        } catch (Throwable throwable) {
            AWAITING.set(false);
            ServerSmokeMod.fail("deferred ProjectE verification failed: " + throwable, throwable);
        }
    }

    public static boolean awaiting() {
        return AWAITING.get();
    }
}
