package com.github.aeddddd.ae2enhanced.drop;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 当前线程正在处理的掉落会话。
 *
 * <p>服务端是单线程 tick，但 Mixin 也可能在客户端或测试线程被调用，因此使用
 * ThreadLocal 栈；只有服务端实体 tick 或工具动作内部才会压入会话。</p>
 */
public final class DropContext {

    private static final ThreadLocal<Deque<DropSession>> STACK =
            ThreadLocal.withInitial(ArrayDeque::new);

    private DropContext() {
    }

    public static void enter(@Nullable DropSession session) {
        if (session != null) {
            STACK.get().push(session);
        }
    }

    /** 压入会话并返回是否真的压入；用于 HEAD/RETURN 成对注入。 */
    public static boolean enterIfPresent(@Nullable DropSession session) {
        if (session == null) {
            return false;
        }
        STACK.get().push(session);
        return true;
    }

    public static void exit(@Nullable DropSession session) {
        if (session == null) {
            return;
        }
        pop();
    }

    /** 弹出当前栈顶；调用方必须与 {@link #enterIfPresent(DropSession)} 成对使用。 */
    public static void exitCurrent() {
        pop();
    }

    private static void pop() {
        Deque<DropSession> stack = STACK.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
        if (stack.isEmpty()) {
            STACK.remove();
        }
    }

    @Nullable
    public static DropSession current() {
        Deque<DropSession> stack = STACK.get();
        return stack.isEmpty() ? null : stack.peek();
    }
}
