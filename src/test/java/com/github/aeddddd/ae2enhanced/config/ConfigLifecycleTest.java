package com.github.aeddddd.ae2enhanced.config;

import com.github.aeddddd.ae2enhanced.runtime.ModProcessScope;
import com.github.aeddddd.ae2enhanced.runtime.RuntimeScopes;
import com.github.aeddddd.ae2enhanced.runtime.ServerScope;
import com.github.aeddddd.ae2enhanced.specialcrafting.RequestConfigSnapshot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class ConfigLifecycleTest {

    @AfterEach
    void closeServer() {
        RuntimeScopes.currentServer().ifPresent(scope -> {
            scope.close();
            RuntimeScopes.releaseServer();
        });
    }

    @Test
    void publishedServerConfigIsVersionedAndOldRequestDoesNotChange() {
        boolean originalSpecial = AE2EnhancedConfig.server.crafting.specialCrafting;
        try {
            RuntimeScopes.startServer();
            ServerConfig first = ServerConfig.current();
            RequestConfigSnapshot request = RequestConfigSnapshot.capture(first);

            AE2EnhancedConfig.server.crafting.specialCrafting = !originalSpecial;
            ServerConfig second = ServerConfig.publish();

            assertThat(second.version).isEqualTo(first.version + 1);
            assertThat(ServerConfig.current()).isSameAs(second);
            assertThat(request.serverConfigVersion).isEqualTo(first.version);
            assertThat(request.specialCrafting).isEqualTo(originalSpecial);
            assertThat(RequestConfigSnapshot.capture().serverConfigVersion).isEqualTo(second.version);
        } finally {
            AE2EnhancedConfig.server.crafting.specialCrafting = originalSpecial;
        }
    }

    @Test
    void blackHoleModesSurviveServerReloadAndLocaleSpecificCaseConversion() {
        String previous = AE2EnhancedConfig.server.blackHole.damageMode;
        Locale locale = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            RuntimeScopes.startServer();
            AE2EnhancedConfig.server.blackHole.damageMode = " non_creative ";
            ServerConfig first = ServerConfig.publish();
            assertThat(first.blackHole.getDamageMode()).isEqualTo(AE2EnhancedConfig.BlackHole.DamageMode.NON_CREATIVE);
            AE2EnhancedConfig.server.blackHole.damageMode = "NONE";
            ServerConfig.publish();
            assertThat(ServerConfig.current().blackHole.getDamageMode()).isEqualTo(AE2EnhancedConfig.BlackHole.DamageMode.NONE);
            assertThat(first.blackHole.getDamageMode()).isEqualTo(AE2EnhancedConfig.BlackHole.DamageMode.NON_CREATIVE);
        } finally {
            Locale.setDefault(locale);
            AE2EnhancedConfig.server.blackHole.damageMode = previous;
        }
    }

    @Test
    void stoppedScopeReadsLastSnapshotWithoutCreatingNewState() {
        ServerScope scope = new ServerScope();
        ServerConfig published = ServerConfig.current(scope);
        scope.stopAcceptingWork();

        assertThat(ServerConfig.current(scope)).isSameAs(published);
        assertThat(scope.serviceCount()).isEqualTo(1);
        scope.close();
        assertThat(ServerConfig.current(scope).version).isZero();
        assertThat(scope.serviceCount()).isZero();
    }

    @Test
    void activeServerSnapshotIsServedWithoutCreatingNewState() {
        RuntimeScopes.startServer();
        ServerConfig first = ServerConfig.current();

        assertThat(first.version).isEqualTo(1L);
        assertThat(ServerConfig.current()).isSameAs(first);
        assertThat(RuntimeScopes.requireServer().serviceCount()).isEqualTo(1);
    }

    @Test
    void stoppedServerKeepsLastSnapshotUntilScopeCloses() {
        RuntimeScopes.startServer();
        ServerConfig published = ServerConfig.publish();

        RuntimeScopes.stopServer();

        assertThat(ServerConfig.current()).isSameAs(published);
        assertThat(RuntimeScopes.requireServer().serviceCount()).isEqualTo(1);
    }

    @Test
    void closingServerScopeDropsCachedSnapshot() {
        ServerScope scope = RuntimeScopes.startServer();
        ServerConfig published = ServerConfig.publish();
        assertThat(ServerConfig.current()).isSameAs(published);

        scope.close();

        assertThat(ServerConfig.current().version).isZero();
        RuntimeScopes.releaseServer();
    }

    @Test
    void clientWithoutServerScopeReadsRawConfigEachCall() {
        boolean original = AE2EnhancedConfig.server.crafting.specialCrafting;
        try {
            AE2EnhancedConfig.server.crafting.specialCrafting = !original;
            assertThat(ServerConfig.current().crafting.specialCrafting).isEqualTo(!original);
            AE2EnhancedConfig.server.crafting.specialCrafting = original;
            assertThat(ServerConfig.current().crafting.specialCrafting).isEqualTo(original);
        } finally {
            AE2EnhancedConfig.server.crafting.specialCrafting = original;
        }
    }

    @Test
    void concurrentReaderObservesPublishedSnapshot() throws Exception {
        RuntimeScopes.startServer();
        ServerConfig first = ServerConfig.current();
        AtomicLong maxVersion = new AtomicLong(first.version);
        AtomicBoolean stop = new AtomicBoolean();
        Thread reader = new Thread(() -> {
            while (!stop.get()) {
                maxVersion.accumulateAndGet(ServerConfig.current().version, Math::max);
            }
        }, "server-config-reader");
        reader.start();
        try {
            ServerConfig published = ServerConfig.publish();
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (maxVersion.get() < published.version && System.nanoTime() < deadline) {
                Thread.yield();
            }
            assertThat(maxVersion.get()).isGreaterThanOrEqualTo(published.version);
        } finally {
            stop.set(true);
            reader.join(5_000L);
        }
        assertThat(reader.isAlive()).isFalse();
    }

    @Test
    void independentServerScopesDoNotShareConfigVersions() {
        ServerScope first = new ServerScope();
        ServerScope second = new ServerScope();
        ServerConfig firstConfig = ServerConfig.current(first);
        ServerConfig secondConfig = ServerConfig.current(second);

        assertThat(firstConfig).isNotSameAs(secondConfig);
        assertThat(firstConfig.version).isEqualTo(1L);
        assertThat(secondConfig.version).isEqualTo(1L);
        first.close();
        second.close();
    }

    @Test
    void bootAndClientPreferencesAreFrozenOutsideServerConfig() {
        String originalSort = AE2EnhancedConfig.client.craftingDisplay.confirmSortMode;
        try {
            BootConfig boot = new BootConfig(true);
            ModProcessScope process = new ModProcessScope("ae2enhanced", "test", false, boot);
            AE2EnhancedConfig.client.craftingDisplay.confirmSortMode = "TOTAL_DESC";
            ClientPreferences preferences = new ClientPreferences(7L);
            ServerConfig server = new ServerConfig(3L);

            assertThat(process.bootConfig(BootConfig.class)).isSameAs(boot);
            assertThat(preferences.craftingDisplay.confirmSortMode).isEqualTo("TOTAL_DESC");
            assertThat(server.version).isEqualTo(3L);
            assertThat(server.crafting).isNotNull();
        } finally {
            AE2EnhancedConfig.client.craftingDisplay.confirmSortMode = originalSort;
        }
    }
}
