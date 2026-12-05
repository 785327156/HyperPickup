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

    void hook(Executable executable, XposedInterface.Hooker hooker) {
        api.hook(executable).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker);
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
