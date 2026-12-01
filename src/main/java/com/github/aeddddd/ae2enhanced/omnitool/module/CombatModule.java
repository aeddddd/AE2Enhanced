package com.github.aeddddd.ae2enhanced.omnitool.module;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.drop.DropDestination;
import com.github.aeddddd.ae2enhanced.drop.DropRoute;
import com.github.aeddddd.ae2enhanced.drop.DropSession;
import com.github.aeddddd.ae2enhanced.drop.DropSessions;
import com.github.aeddddd.ae2enhanced.omnitool.ItemAdvancedMEOmniTool;
import com.github.aeddddd.ae2enhanced.omnitool.OmniToolNBT;
import com.github.aeddddd.ae2enhanced.omnitool.network.AeDropDestination;
import com.github.aeddddd.ae2enhanced.util.BossDropHelper;
import com.github.aeddddd.ae2enhanced.util.ForceKillHelper;
import com.github.aeddddd.ae2enhanced.util.reflection.VanillaReflectionHelper;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.MultiPartEntityPart;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.DamageSource;
import net.minecraft.util.EntityDamageSource;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.MathHelper;

import java.util.List;

/**
 * 战斗模块：真实伤害、AOE 攻击与禁疗效果。
 * 注：战斗逻辑通过 onLeftClickEntity 触发，工具处于任意模式均可生效。
 */
public class CombatModule implements IOmniToolModule {

    private static final double AOE_RADIUS = 4.0;
    private static final float CHAOS_DAMAGE_VALUE = 1000.0f;

    @Override
    public int getMode() {
        return ItemAdvancedMEOmniTool.MODE_UNIVERSAL;
    }

    @Override
    public boolean onLeftClickEntity(ItemStack stack, EntityPlayer player, Entity entity) {
        // 通用守护水晶实体检测：类名包含 GuardianCrystal 或 CrystalEntity（覆盖 DE / dechaosislandlegacy 等）
        String className = entity.getClass().getName();
        if ((className.contains("GuardianCrystal") || className.endsWith("CrystalEntity"))
                && ItemAdvancedMEOmniTool.hasChaosCore(stack) && !entity.world.isRemote) {
            entity.setDead();
            return true;
        }

        // 处理多碰撞箱生物（如末影龙、混沌守卫）：点击的是 part，实际伤害 parent
        Entity targetEntity = entity;
        if (targetEntity instanceof MultiPartEntityPart) {
            targetEntity = (Entity) ((MultiPartEntityPart) targetEntity).parent;
        }

        if (targetEntity instanceof EntityLivingBase) {
            EntityLivingBase target = (EntityLivingBase) targetEntity;

            // Shift+左键：范围攻击
            if (player.isSneaking()) {
                performAreaAttack(stack, player, target, ItemAdvancedMEOmniTool.getFortuneLevel(stack));
                return true;
            }

            if (ItemAdvancedMEOmniTool.hasChaosCore(stack) && ItemAdvancedMEOmniTool.isChaosForceKillEnabled(stack)) {
                applyChaosDamage(stack, target, player, ItemAdvancedMEOmniTool.getFortuneLevel(stack));
            } else {
                applyTrueDamage(stack, target, player, getBaseDamage(), ItemAdvancedMEOmniTool.getFortuneLevel(stack));
            }
            return true; // 阻止默认攻击逻辑（绕过攻击冷却衰减）
        }
        return false;
    }

    private float getBaseDamage() {
        return (float) com.github.aeddddd.ae2enhanced.config.ServerConfig.current().omniTool.baseAttackDamage;
    }

    private void performAreaAttack(ItemStack stack, EntityPlayer player, EntityLivingBase primaryTarget, int fortune) {
        if (player.world.isRemote) return;

        boolean chaosKill = ItemAdvancedMEOmniTool.hasChaosCore(stack) && ItemAdvancedMEOmniTool.isChaosForceKillEnabled(stack);
        float baseDamage = getBaseDamage();

        AxisAlignedBB aoe = new AxisAlignedBB(
                primaryTarget.posX - AOE_RADIUS, primaryTarget.posY - AOE_RADIUS, primaryTarget.posZ - AOE_RADIUS,
                primaryTarget.posX + AOE_RADIUS, primaryTarget.posY + AOE_RADIUS, primaryTarget.posZ + AOE_RADIUS);

        List<EntityLivingBase> hits = player.world.getEntitiesWithinAABB(EntityLivingBase.class, aoe,
                e -> e != null && e.isEntityAlive() && e != player);

        // 确保主目标被包含且只处理一次
        if (!hits.contains(primaryTarget) && primaryTarget.isEntityAlive()) {
            hits.add(primaryTarget);
        }

        for (EntityLivingBase target : hits) {
            if (target == null || !target.isEntityAlive()) continue;
            if (chaosKill) {
                applyChaosDamage(stack, target, player, fortune);
            } else {
                applyTrueDamage(stack, target, player, baseDamage, fortune);
            }
        }
    }

    /**
     * 应用混沌伤害：扣除配置指定的混沌伤害值，越过 LivingHurtEvent、护甲、药水、难度缩放、护盾等一切保护。
     * 视觉效果（受击动画、击退）保留在本方法中；核心强制击杀逻辑委托给 {@link ForceKillHelper}。
     */
    private void applyChaosDamage(ItemStack stack, EntityLivingBase target, EntityPlayer player, int fortune) {
        if (target.world.isRemote) return;
        if (target.getHealth() <= 0.0f) return;

        // 玩家特殊检查（唤醒睡眠）
        if (target instanceof EntityPlayer) {
            EntityPlayer targetPlayer = (EntityPlayer) target;
            if (targetPlayer.isPlayerSleeping() && !targetPlayer.world.isRemote) {
                targetPlayer.wakeUpPlayer(true, true, false);
            }
        }

        target.limbSwingAmount = 1.5f;
        target.setRevengeTarget(player);
        target.hurtResistantTime = target.maxHurtResistantTime;
        target.hurtTime = target.maxHurtTime;
        target.world.setEntityState(target, (byte) 2);
        double dx = player.posX - target.posX;
        double dz = player.posZ - target.posZ;
        while (dx * dx + dz * dz < 1.0E-4) {
            dx = (Math.random() - Math.random()) * 0.01;
            dz = (Math.random() - Math.random()) * 0.01;
        }
        target.attackedAtYaw = (float)(MathHelper.atan2(dz, dx) * 57.29577951308232 - (double)target.rotationYaw);
        target.knockBack(player, 0.4f, dx, dz);

        // 施加禁疗效果（必须在 onDeath 之前，因为 Mixin 注入会检查此标志）
        applyAntiHeal(target);

        DamageSource source = createPlayerDamageSource(player, true);
        DropSession session = openDropSession(stack, target, player);
        DropSessions.runWith(session, () -> {
            // 登记攻击历史：盖亚等 Boss 只在 attackEntityFrom 中记录攻击者
            registerAttackHistory(target, player);
            // 设置玩家击杀标记，帮助自定义 Boss 掉落逻辑识别击杀来源
            markAsPlayerKill(target, player);
            // 核心强制击杀逻辑
            ForceKillHelper.applyForceKill(target, player, CHAOS_DAMAGE_VALUE, source);
            // 尝试生成特殊 Boss 掉落物（如额外植物学盖亚 III 等自定义掉落实体）
            if (!target.world.isRemote && !target.isEntityAlive()) {
                BossDropHelper.trySpawnBossDrops(target, player, source, fortune);
            }
        });
        if (session != null && target.isEntityAlive()) {
            DropSessions.closeEntity(target);
        }
    }

    /**
     * 应用完全锁定的真实伤害：直接修改血量，绕过 LivingHurtEvent / LivingDamageEvent / 护甲 / 药水 / 难度缩放。
     */
    private void applyTrueDamage(ItemStack stack, EntityLivingBase target, EntityPlayer player, float damage, int fortune) {
        if (target.world.isRemote) return;
        if (target.getHealth() <= 0.0f) return;

        // 玩家特殊检查（唤醒睡眠）
        if (target instanceof EntityPlayer) {
            EntityPlayer targetPlayer = (EntityPlayer) target;
            if (targetPlayer.isPlayerSleeping() && !targetPlayer.world.isRemote) {
                targetPlayer.wakeUpPlayer(true, true, false);
            }
        }

        target.limbSwingAmount = 1.5f;

        float newHealth = target.getHealth() - damage;

        // 复仇目标
        target.setRevengeTarget(player);

        // 受伤动画与无敌帧
        target.hurtResistantTime = target.maxHurtResistantTime;
        target.hurtTime = target.maxHurtTime;
        target.world.setEntityState(target, (byte) 2);

        // 击退
        double dx = player.posX - target.posX;
        double dz = player.posZ - target.posZ;
        while (dx * dx + dz * dz < 1.0E-4) {
            dx = (Math.random() - Math.random()) * 0.01;
            dz = (Math.random() - Math.random()) * 0.01;
        }
        target.attackedAtYaw = (float)(MathHelper.atan2(dz, dx) * 57.29577951308232 - (double)target.rotationYaw);
        target.knockBack(player, 0.4f, dx, dz);

        // 直接血量修改（绕过所有伤害计算事件和修饰）
        if (newHealth <= 0.0f) {
            DamageSource source = createPlayerDamageSource(player, false);
            DropSession session = openDropSession(stack, target, player);
            DropSessions.runWith(session, () -> {
                // 登记攻击历史：盖亚等 Boss 只在 attackEntityFrom 中记录攻击者
                registerAttackHistory(target, player);
                // 设置玩家击杀标记，帮助自定义 Boss 掉落逻辑识别击杀来源。
                // 必须隔离异常：服务端数据包任务会静默吞掉异常（FutureTask），
                // 一旦此处抛异常，击杀分支将整体中断，表现为"只能削血、永远无法击杀"。
                try {
                    markAsPlayerKill(target, player);
                } catch (Throwable t) {
                    AE2Enhanced.LOGGER.warn("[AE2E] markAsPlayerKill failed for {}", target.getClass().getName(), t);
                }
                // L4：一次死亡入口 + 有界复核；真实伤害路径不重复经过指环防护。
                ForceKillHelper.applyTermination(target, player, source);
                // 尝试生成特殊 Boss 掉落物
                if (!target.world.isRemote && !target.isEntityAlive()) {
                    BossDropHelper.trySpawnBossDrops(target, player, source, fortune);
                }
            });
            if (session != null && target.isEntityAlive()) {
                DropSessions.closeEntity(target);
            }
        } else {
            target.setHealth(newHealth);
        }
    }

    private static DropSession openDropSession(ItemStack stack, EntityLivingBase target, EntityPlayer player) {
        int mode = ItemAdvancedMEOmniTool.getDropMode(stack);
        DropRoute route = mode == ItemAdvancedMEOmniTool.DROP_INVENTORY
                ? DropRoute.INVENTORY
                : mode == ItemAdvancedMEOmniTool.DROP_AE ? DropRoute.AE : DropRoute.NORMAL;
        if (route == DropRoute.NORMAL) {
            return null;
        }
        DropDestination destination = route == DropRoute.AE ? new AeDropDestination(stack, player) : null;
        return DropSessions.openEntitySession(target, player, route, destination);
    }

    private static DamageSource createPlayerDamageSource(EntityPlayer player, boolean chaos) {
        DamageSource source = new EntityDamageSource("player", player).setDamageBypassesArmor();
        if (chaos) {
            source.setDamageIsAbsolute();
        }
        return source;
    }

    /**
     * 用 0 伤害的玩家命中登记攻击历史。
     *
     * <p>部分 Boss（例如植物魔法盖亚）只在 {@code attackEntityFrom} 中记录攻击者，
     * 真实伤害直接写血量会绕过该记录。这里只登记、不改变血量；失败时静默降级。</p>
     */
    private static void registerAttackHistory(EntityLivingBase target, EntityPlayer player) {
        if (target.world == null || target.world.isRemote) {
            return;
        }
        int previousHurtResistantTime = target.hurtResistantTime;
        int previousHurtTime = target.hurtTime;
        target.hurtResistantTime = 0;
        try {
            target.attackEntityFrom(createPlayerDamageSource(player, false), 0.0f);
        } catch (Throwable ignored) {
            // 第三方 Boss 拒绝 0 伤害时不影响主击杀路径
        } finally {
            target.hurtResistantTime = previousHurtResistantTime;
            target.hurtTime = previousHurtTime;
        }
    }

    /**
     * 通过反射设置 EntityLivingBase 的玩家击杀标记，帮助依赖该标记的 Boss 掉落逻辑正常触发。
     */
    private static void markAsPlayerKill(EntityLivingBase target, EntityPlayer player) {
        VanillaReflectionHelper.setAttackingPlayer(target, player);
        VanillaReflectionHelper.setRecentlyHit(target, 100);
    }

    // ==================== Anti-Heal ====================

    public static void applyAntiHeal(EntityLivingBase entity) {
        entity.getEntityData().setBoolean(OmniToolNBT.ANTI_HEAL, true);
    }

    public static boolean hasAntiHeal(EntityLivingBase entity) {
        return entity.getEntityData().getBoolean(OmniToolNBT.ANTI_HEAL);
    }
}
