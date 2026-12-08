package com.github.hyperpickup;

import android.util.Log;

import io.github.libxposed.api.XposedInterface;

import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/** Minimal Modern Xposed API runtime shared by migrated hook sites. */
final class ModernHookRuntime {
    private final XposedInterface api;

    ModernHookRuntime(XposedInterface api) {
        this.api = api;
    }

    XposedInterface api() { return api; }

    void log(int priority, String tag, String message) {
        try { api.log(priority, tag, message); } catch (Throwable ignored) { }
    }

    void log(int priority, String tag, String message, Throwable error) {
        try { api.log(priority, tag, message, error); } catch (Throwable ignored) { }
    }

    static Class<?> findClass(String name, ClassLoader loader) throws ClassNotFoundException {
        if (name == null) throw new ClassNotFoundException("null class name");
        return Class.forName(name, false, loader);
    }

    static Class<?> findClassIfExists(String name, ClassLoader loader) {
        try { return findClass(name, loader); } catch (Throwable ignored) { return null; }
    }

    static Field findField(Class<?> type, String... names) throws NoSuchFieldException {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            for (String name : names) {
                try {
                    Field f = c.getDeclaredField(name);
                    f.setAccessible(true);
                    return f;
                } catch (NoSuchFieldException ignored) { }
            }
        }
        throw new NoSuchFieldException(type.getName() + " " + java.util.Arrays.toString(names));
    }

    static Object getField(Object target, String... names) throws ReflectiveOperationException {
        return findField(target.getClass(), names).get(target);
    }

    static int getIntField(Object target, String name) throws ReflectiveOperationException {
        return findField(target.getClass(), name).getInt(target);
    }

    static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        findField(target.getClass(), name).set(target, value);
    }

    static Object callMethod(Object target, String name, Object... args) throws Throwable {
        Method method = findCompatibleMethod(target.getClass(), name, args);
        method.setAccessible(true);
        return method.invoke(Modifier.isStatic(method.getModifiers()) ? null : target, args);
    }

    static Object callStaticMethod(Class<?> type, String name, Object... args) throws Throwable {
        Method method = findCompatibleMethod(type, name, args);
        method.setAccessible(true);
        return method.invoke(null, args);
    }

    private static Method findCompatibleMethod(Class<?> type, String name, Object[] args)
            throws NoSuchMethodException {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            for (Method method : c.getDeclaredMethods()) {
                if (!method.getName().equals(name) || method.getParameterCount() != args.length) continue;
                Class<?>[] params = method.getParameterTypes();
                boolean match = true;
                for (int i = 0; i < params.length; i++) {
                    if (args[i] == null) {
                        if (params[i].isPrimitive()) match = false;
                    } else if (!box(params[i]).isAssignableFrom(args[i].getClass())) {
                        match = false;
                    }
                }
                if (match) return method;
            }
        }
        throw new NoSuchMethodException(type.getName() + "." + name + "/" + args.length);
    }

    private static Class<?> box(Class<?> t) {
        if (!t.isPrimitive()) return t;
        if (t == int.class) return Integer.class;
        if (t == long.class) return Long.class;
        if (t == boolean.class) return Boolean.class;
        if (t == byte.class) return Byte.class;
        if (t == short.class) return Short.class;
        if (t == char.class) return Character.class;
        if (t == float.class) return Float.class;
        if (t == double.class) return Double.class;
        return t;
    }

    /**
     * Hook selected declared methods, including private methods. Method names alone are deliberately
     * insufficient where the caller depends on argument positions; use hookMethods with an explicit
     * signature there. Each overload is isolated so one unsupported signature does not abort others.
     */
    List<Method> hookAllMethods(Class<?> type, String name, XposedInterface.Hooker hooker) {
        return hookMethods(type, name, null, hooker);
    }

    List<Method> hookMethods(Class<?> type, String name, Class<?>[] exactParameters,
                             XposedInterface.Hooker hooker) {
        List<Method> hooked = new ArrayList<>();
        for (Method method : type.getDeclaredMethods()) {
            if (!method.getName().equals(name)) continue;
            if (exactParameters != null
                    && !java.util.Arrays.equals(method.getParameterTypes(), exactParameters)) continue;
            try {
                hook(method, hooker);
                hooked.add(method);
            } catch (Throwable t) {
                log(Log.WARN, "ModernHookRuntime", "hook failed " + method + ": " + t);
            }
        }
        return hooked;
    }

    /** 由一个稳定标识（类#方法/参数数）生成新的 hooker。 */
    interface HookerFactory {
        XposedInterface.Hooker create(String key);
    }

    /**
     * 已装 Hook 句柄：热重载后靠 replaceHook 让新代码接管，而不是重新 hook。
     *
     * <p><b>0.9.4 修复</b>：原来是实例字段（{@code private final Map}）。热重载会
     * {@code new} 一个全新的 ModernHookRuntime，新实例的 Map 是空的，于是
     * {@code replaceAllHooks()} 遍历 0 项、返回 0——日志恰好是
     * {@code 替换 Hook 实例数=0 / 框架侧旧 Hook 数=4}，新代码永远接管不了已装的 Hook。
     *
     * <p>现在这张表归 {@link HookState} 所有（进程级唯一所有者）。
     * 这里只是取它的引用，不再自己持有状态——避免出现第二份真相。
     */
    private static java.util.Map<String, XposedInterface.HookHandle> handleTable() {
        return HookState.get().hookHandles();
    }

    /** 兼容原字段名。 */
    private java.util.Map<String, XposedInterface.HookHandle> handles() {
        return handleTable();
    }

    void hook(Executable executable, XposedInterface.Hooker hooker) {
        XposedInterface.HookHandle h = api.hook(executable)
                // 0.9.4 修复：原来用 PROTECTIVE。它会在目标方法抛异常时
                // 「静默跳过」整个 hook 体的后半段，我们拦截链里 proceed() 之后的
                // 提取逻辑就再也不会执行——表现为「通知来了但毫无反应」，
                // 日志里也只有一条无关的系统栈。必须用 PASSTHROUGH，让异常
                // 原样抛回调用方，同时保证我们自己的 try/catch 能兜住。
                .setExceptionMode(XposedInterface.ExceptionMode.PASSTHROUGH)
                .intercept(hooker);
        if (h != null) {
            handles().put(executable.getDeclaringClass().getName() + "#"
                    + executable.getName() + "/" + executable.getParameterCount(), h);
        }
    }

    /**
     * 把已装的全部 Hook 换成新的 hooker 实例，返回成功替换的数量。
     *
     * <p><b>0.9.4 关键修复</b>：{@code hotReloadModule} 只是把模块入口重跑一遍，
     * <b>不会</b>替换进程里已经装好的 inline Hook——旧 hooker 仍然持有旧类的状态与代码路径，
     * 于是「日志显示热重载成功、行为却完全没变」。libxposed 为这个场景提供了
     * {@link XposedInterface.HookHandle#replaceHook}，必须显式调用。
     * */
    int replaceAllHooks(HookerFactory factory) {
        if (api == null || factory == null) return 0;
        int ok = 0, fail = 0;
        for (java.util.Map.Entry<String, XposedInterface.HookHandle> e : handles().entrySet()) {
            try {
                XposedInterface.Hooker h = factory.create(e.getKey());
                if (h == null) continue;
                e.getValue().replaceHook(h);
                ok++;
            } catch (Throwable t) {
                fail++;
            }
        }
        log(Log.INFO, "ModernHookRuntime", "replaceAllHooks ok=" + ok + " fail=" + fail);
        return ok;
    }

    /** Hook replacement mode: skip original and return an explicit value. */
    static XposedInterface.Hooker replace(java.util.function.Function<XposedInterface.Chain, Object> replacement) {
        return chain -> replacement.apply(chain);
    }

    /** Run before/after logic around the original exactly once; exceptions propagate through chain. */
    static XposedInterface.Hooker around(java.util.function.Function<XposedInterface.Chain, Object> before,
                                         java.util.function.BiFunction<XposedInterface.Chain, Object, Object> after) {
        return chain -> {
            if (before != null) before.apply(chain);
            Object result = chain.proceed();
            return after == null ? result : after.apply(chain, result);
        };
    }
}
