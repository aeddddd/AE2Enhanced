package com.github.aeddddd.ae2enhanced.mixin.late.world;

import com.github.aeddddd.ae2enhanced.drop.DropContext;
import com.github.aeddddd.ae2enhanced.drop.DropSessions;
import net.minecraft.entity.Entity;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 在实体 tick 期间挂上它的掉落会话。
 *
 * <p>这样 {@code onDeathUpdate}（普通生物的 20 tick、末影龙的 200 tick）以及模组
 * 重写的死亡 tick 中生成的物品，都会被 {@link com.github.aeddddd.ae2enhanced.drop.DropSink}
 * 归到本次击杀，而不需要按 Boss 类名做特例。</p>
 */
@Mixin(value = World.class, remap = true)
public class MixinWorldUpdateEntity {

    private static final ThreadLocal<Deque<Boolean>> AE2E_ENTERED =
            ThreadLocal.withInitial(ArrayDeque::new);

    @Inject(method = "updateEntity", at = @At("HEAD"))
    private void ae2e$pushDropSession(Entity entity, CallbackInfo ci) {
        AE2E_ENTERED.get().push(DropContext.enterIfPresent(DropSessions.forEntity(entity)));
    }

    @Inject(method = "updateEntity", at = @At("RETURN"))
    private void ae2e$popDropSession(Entity entity, CallbackInfo ci) {
        Deque<Boolean> entered = AE2E_ENTERED.get();
        Boolean pushed = entered.poll();
        if (pushed != null && pushed) {
            DropContext.exitCurrent();
        }
        if (entered.isEmpty()) {
            AE2E_ENTERED.remove();
        }
    }
}
