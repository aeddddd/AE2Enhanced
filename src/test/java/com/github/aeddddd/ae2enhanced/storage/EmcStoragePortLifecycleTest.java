package com.github.aeddddd.ae2enhanced.storage;

import com.github.aeddddd.ae2enhanced.runtime.ServerScope;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class EmcStoragePortLifecycleTest {

    @AfterEach
    void resetPort() {
        EmcStoragePort.shutdown();
    }

    private static RecordingStorage storage(long emc) {
        return new RecordingStorage(emc);
    }

    @Test
    void aToBToADoesNotReviveOldDelegate() {
        RecordingStorage first = storage(11L);
        EmcStoragePort.Registration firstRegistration = EmcStoragePort.register(first);
        assertThat(EmcStoragePort.getEmc("player")).isEqualTo(11L);

        firstRegistration.close();
        assertThat(EmcStoragePort.isAvailable()).isFalse();

        RecordingStorage second = storage(22L);
        EmcStoragePort.Registration secondRegistration = EmcStoragePort.register(second);
        assertThat(EmcStoragePort.getEmc("player")).isEqualTo(22L);

        secondRegistration.close();
        RecordingStorage reenabled = storage(33L);
        EmcStoragePort.Registration reenabledRegistration = EmcStoragePort.register(reenabled);
        assertThat(EmcStoragePort.getEmc("player")).isEqualTo(33L);
        assertThat(firstRegistration.isCurrentForTest()).isFalse();
        assertThat(secondRegistration.isCurrentForTest()).isFalse();
        assertThat(reenabledRegistration.isCurrentForTest()).isTrue();
        assertThat(reenabledRegistration.generationForTest()).isGreaterThan(firstRegistration.generationForTest());

        // 旧代的延迟回调不得清空或替换重新启用后的当前实现。
        firstRegistration.close();
        secondRegistration.close();
        assertThat(EmcStoragePort.getEmc("player")).isEqualTo(33L);
        assertThat(first.getEmcCalls()).isEqualTo(1);
        assertThat(second.getEmcCalls()).isEqualTo(1);
        assertThat(reenabled.getEmcCalls()).isEqualTo(2);
    }

    @Test
    void newServerScopeDoesNotReusePreviousScopeDelegate() {
        RecordingStorage first = storage(1L);
        ServerScope firstScope = new ServerScope();
        EmcStoragePort.Registration firstRegistration = firstScope.service(
                EmcStoragePort.Registration.class, () -> EmcStoragePort.register(first));
        firstScope.close();
        assertThat(firstRegistration.isCurrentForTest()).isFalse();
        assertThat(EmcStoragePort.isAvailable()).isFalse();

        RecordingStorage second = storage(2L);
        ServerScope secondScope = new ServerScope();
        EmcStoragePort.Registration secondRegistration = secondScope.service(
                EmcStoragePort.Registration.class, () -> EmcStoragePort.register(second));
        assertThat(secondRegistration.isCurrentForTest()).isTrue();
        assertThat(EmcStoragePort.getEmc("player")).isEqualTo(2L);

        firstRegistration.close();
        assertThat(EmcStoragePort.getEmc("player")).isEqualTo(2L);
        secondScope.close();
        assertThat(EmcStoragePort.isAvailable()).isFalse();
    }

    @Test
    void disablingEmcPortCannotBindOldImplementationAfterReEnable() {
        RecordingStorage disabled = storage(41L);
        EmcStoragePort.Registration oldRegistration = EmcStoragePort.register(disabled);

        EmcStoragePort.shutdown();
        assertThat(oldRegistration.isCurrentForTest()).isFalse();
        assertThat(EmcStoragePort.isAvailable()).isFalse();

        RecordingStorage current = storage(52L);
        EmcStoragePort.Registration currentRegistration = EmcStoragePort.register(current);
        assertThat(currentRegistration.generationForTest()).isGreaterThan(oldRegistration.generationForTest());
        assertThat(EmcStoragePort.getEmc("player")).isEqualTo(52L);

        oldRegistration.close();
        assertThat(EmcStoragePort.getEmc("player")).isEqualTo(52L);
        assertThat(currentRegistration.isCurrentForTest()).isTrue();
        assertThat(disabled.getEmcCalls()).isZero();
        assertThat(disabled.getSubtractCalls()).isZero();
    }

    @Test
    void staleGenerationCallbackIsDiscardedWithoutTouchingNewDelegate() {
        RecordingStorage first = storage(1L);
        EmcStoragePort.Registration firstRegistration = EmcStoragePort.register(first);
        long capturedGeneration = firstRegistration.generationForTest();

        RecordingStorage second = storage(2L);
        EmcStoragePort.Registration secondRegistration = EmcStoragePort.register(second);

        AtomicBoolean staleApplied = new AtomicBoolean();
        Runnable delayedCallback = () -> {
            if (firstRegistration.generationForTest() == capturedGeneration && firstRegistration.isCurrentForTest()) {
                EmcStoragePort.subtractEmc("player", 5L);
                staleApplied.set(true);
            }
        };
        delayedCallback.run();

        assertThat(staleApplied).isFalse();
        assertThat(secondRegistration.isCurrentForTest()).isTrue();
        assertThat(first.getSubtractCalls()).isZero();
        assertThat(second.getSubtractCalls()).isZero();

        AtomicBoolean currentApplied = new AtomicBoolean();
        if (secondRegistration.isCurrentForTest()) {
            EmcStoragePort.subtractEmc("player", 5L);
            currentApplied.set(true);
        }
        assertThat(currentApplied).isTrue();
        assertThat(second.getSubtractCalls()).isEqualTo(1);
    }

    private static final class RecordingStorage implements EmcStorage {
        private final long emc;
        private int getEmcCalls;
        private int subtractCalls;

        private RecordingStorage(long emc) {
            this.emc = emc;
        }

        private int getEmcCalls() {
            return getEmcCalls;
        }

        private int getSubtractCalls() {
            return subtractCalls;
        }

        @Override
        public void subtractEmc(Object provider, long value) {
            subtractCalls++;
        }

        @Override
        public long getEmc(Object provider) {
            getEmcCalls++;
            return emc;
        }

        @Override
        public boolean subtractEmcOffline(UUID owner, long value) {
            return false;
        }

        @Override
        public List<ItemStack> getKnowledge(Object provider) {
            return Collections.emptyList();
        }

        @Override
        public long getEmcValue(ItemStack stack) {
            return 0L;
        }

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public boolean shouldDupeWithNBT(ItemStack stack) {
            return false;
        }

        @Override
        public Object getKnowledgeProvider(UUID owner) {
            return null;
        }

        @Override
        public void sync(Object provider, EntityPlayerMP player) {
        }
    }
}
