package com.github.aeddddd.ae2enhanced.mixin.late.world;

import com.github.aeddddd.ae2enhanced.drop.DropContext;
import com.github.aeddddd.ae2enhanced.drop.DropSessions;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.entity.Entity;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;

/**
 * 在实体 tick 期间挂上它的掉落会话。
 *
 * <p>这样 {@code onDeathUpdate}（普通生物的 20 tick、末影龙的 200 tick）以及模组
 * 重写的死亡 tick 中生成的物品，都会被 {@link com.github.aeddddd.ae2enhanced.drop.DropSink}
 * 归到本次击杀，而不需要按 Boss 类名做特例。</p>
 */
@Mixin(value = World.class, remap = true)
public class MixinWorldUpdateEntity {

    @WrapMethod(method = {"updateEntity", "func_72870_g"}, remap = false)
    private void ae2e$withDropSession(Entity entity, Operation<Void> original) {
        boolean entered = DropContext.enterIfPresent(DropSessions.forEntity(entity));
        try {
            original.call(entity);
        } finally {
            if (entered) {
                DropContext.exitCurrent();
            }
        }
    }
}
