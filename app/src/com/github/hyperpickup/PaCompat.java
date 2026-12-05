package com.github.hyperpickup;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;


/**
 * PA（小米智能助手）跨版本兼容层。
 *
 * <p>PA 的业务类（picker.business.*、bean.*）在 jadx 反编译里都是完整包名，
 * 跨版本基本稳定；真正随版本漂移的是两类东西：
 * <ul>
 *   <li>混淆类：MIUIWidgetCompat（实测版叫 utils.e1）、DragHelper（实测版叫 o9.c）——
 *       每个版本混淆名都会变；</li>
 *   <li>bean 构造器签名：字段增删会导致参数个数变化。</li>
 * </ul>
 *
 * <p>这里的解法是<b>按签名特征动态定位</b>，不依赖某一版的混淆名：
 * <ol>
 *   <li>用 PathClassLoader → dexElements → DexFile.entries() 枚举 APK 全部类名；</li>
 *   <li>过滤出「疑似混淆类」（全小写短名段）与 utils 包，逐个 loadClass（不触发静态初始化）；</li>
 *   <li>按方法签名特征匹配（参数里必须出现 PA 的稳定类，如 PickerHomeActivity / ItemInfo /
 *       AppWidgetProviderInfo），把误伤率压到最低；</li>
 *   <li>bean 构造器失败时按「参数类型逐位填充」自适应。</li>
 * </ol>
 *
 * <p>所有探测都包 try-catch 并打日志（TAG=PickupNegative）：在未实测版本上如果某个
 * Hook 点失效，把这条日志发回来就能补上候选。
 */
final class PaCompat {
    private static final String TAG = "PickupNegative";

    /** 疑似混淆类名：每段 1–4 位小写/数字（R8 输出形如 o9.c、p9.e.g）。 */
    private static final Pattern OBFUSCATED = Pattern.compile(
            "^[a-z][a-z0-9]{0,3}(\\.[a-z][a-z0-9]{0,3}){1,3}$");
    /** utils 包：MIUIWidgetCompat 这类工具类的实测落点，整包参与扫描。 */
    private static final String UTILS_PREFIX = "com.miui.personalassistant.utils.";

    private static volatile ModernHookRuntime sRuntime;
    static void setRuntime(ModernHookRuntime runtime) { sRuntime = runtime; }
    private static void log(int priority, String message, Throwable error) {
        ModernHookRuntime r = sRuntime;
        if (r != null) r.log(priority, TAG, message, error);
    }

    private static volatile List<String> sAllClasses;
    private static volatile List<Class<?>> sObfuscated;

    private PaCompat() {}

    /** 枚举 PA APK 内全部类名（只读字符串表，不 loadClass）。失败返回空列表。 */
    static List<String> allClassNames(ClassLoader cl) {
        List<String> cached = sAllClasses;
        if (cached != null) return cached;
        List<String> out = new ArrayList<>();
        try {
            Object pathList = ModernHookRuntime.getField(cl, "pathList");
            Object[] elements = (Object[]) ModernHookRuntime.getField(pathList, "dexElements");
            for (Object element : elements) {
                try {
                    Object dexFile = ModernHookRuntime.getField(element, "dexFile");
                    if (dexFile == null) continue;
                    @SuppressWarnings("unchecked")
                    java.util.Enumeration<String> en =
                            (java.util.Enumeration<String>) ModernHookRuntime.callMethod(dexFile, "entries");
                    while (en.hasMoreElements()) out.add(en.nextElement());
                } catch (Throwable ignored) { }
            }
        } catch (Throwable t) {
            log(android.util.Log.WARN, "PaCompat enumerate failed: " + t, t);
        }
        sAllClasses = out;
        return out;
    }

    /** 疑似混淆类集合（loadClass 但不初始化；一次枚举，之后走缓存）。失败返回空列表。 */
    static List<Class<?>> obfuscatedClasses(ClassLoader cl) {
        List<Class<?>> cached = sObfuscated;
        if (cached != null) return cached;
        List<Class<?>> out = new ArrayList<>();
        try {
            for (String name : allClassNames(cl)) {
                try {
                    if (name.startsWith(UTILS_PREFIX) || OBFUSCATED.matcher(name).matches()) {
                        out.add(ModernHookRuntime.findClass(name, cl));
                    }
                } catch (Throwable ignored) { }
                if (out.size() >= 6000) break; // 预算上限，防御异常 ROM
            }
        } catch (Throwable t) {
            log(android.util.Log.WARN, "PaCompat scan failed: " + t, t);
        }
        sObfuscated = out;
        log(android.util.Log.INFO, "PaCompat scanned classes: " + out.size(), null);
        return out;
    }

    /**
     * 按「静态方法 + 返回 boolean + 参数签名」特征找混淆类里的方法。
     * paramTypes 里传 Object.class 表示该位置参数类型不限。
     */
    static List<Method> findStaticBooleanMethods(ClassLoader cl, Class<?>... paramTypes) {
        List<Method> out = new ArrayList<>();
        for (Class<?> c : obfuscatedClasses(cl)) {
            for (Method m : c.getDeclaredMethods()) {
                try {
                    if (matchesStaticBoolean(m, paramTypes)) out.add(m);
                } catch (Throwable ignored) { }
            }
        }
        return out;
    }

    private static boolean matchesStaticBoolean(Method m, Class<?>... paramTypes) {
        if (!Modifier.isStatic(m.getModifiers())) return false;
        if (m.getReturnType() != boolean.class) return false;
        Class<?>[] pt = m.getParameterTypes();
        if (pt.length != paramTypes.length) return false;
        for (int i = 0; i < pt.length; i++) {
            if (paramTypes[i] == Object.class) continue;
            if (pt[i] != paramTypes[i] && !paramTypes[i].isAssignableFrom(pt[i])) return false;
        }
        return true;
    }

    /** 找「同时声明了 matcherSig 与 extraSig 两个静态 boolean 方法」的类（DragHelper 特征：c+b 成对）。 */
    static List<Class<?>> findClassesWithPair(ClassLoader cl,
                                              Class<?>[] matcherSig, Class<?>[] extraSig) {
        List<Class<?>> out = new ArrayList<>();
        for (Class<?> c : obfuscatedClasses(cl)) {
            try {
                if (hasStaticBoolean(c, matcherSig) && hasStaticBoolean(c, extraSig)) out.add(c);
            } catch (Throwable ignored) { }
        }
        return out;
    }

    private static boolean hasStaticBoolean(Class<?> c, Class<?>... paramTypes) {
        for (Method m : c.getDeclaredMethods()) {
            if (matchesStaticBoolean(m, paramTypes)) return true;
        }
        return false;
    }

    /** 字段查找：先按候选名，再按声明类型兜底。找不到返回 null。 */
    static Field findField(Class<?> c, Class<?> type, String... names) {
        for (String n : names) {
            try { return ModernHookRuntime.findField(c, n); } catch (Throwable ignored) { }
        }
        try {
            for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
                for (Field f : k.getDeclaredFields()) {
                    if (f.getType() == type) return f;
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    /** 构造器查找：先精确签名，再退化为「参数个数一致 + 类型序列一致」的声明构造器。 */
    static Constructor<?> findConstructor(Class<?> c, Class<?>... sig) {
        try { return c.getConstructor(sig); } catch (Throwable ignored) { }
        try {
            for (Constructor<?> ctor : c.getDeclaredConstructors()) {
                Class<?>[] pt = ctor.getParameterTypes();
                if (pt.length != sig.length) continue;
                boolean ok = true;
                for (int i = 0; i < pt.length; i++) {
                    if (sig[i] == Object.class) continue;
                    if (pt[i] != sig[i]) { ok = false; break; }
                }
                if (ok) return ctor;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    /** bean 构造器自适应：挑「参数类型集合包含全部关键类型」且参数最少的一个。 */
    static Constructor<?> findBeanConstructor(Class<?> c, Class<?>... requiredTypes) {
        Constructor<?> best = null;
        try {
            for (Constructor<?> ctor : c.getDeclaredConstructors()) {
                Class<?>[] pt = ctor.getParameterTypes();
                boolean all = true;
                for (Class<?> need : requiredTypes) {
                    boolean found = false;
                    for (Class<?> p : pt) if (p == need) { found = true; break; }
                    if (!found) { all = false; break; }
                }
                if (!all) continue;
                if (best == null || pt.length < best.getParameterCount()) best = ctor;
            }
        } catch (Throwable ignored) { }
        return best;
    }

    /** 按参数类型逐位填充实参：String/int 走队列，bean 类型按精确类型匹配，其余置 null/false。 */
    static Object[] buildArgs(Constructor<?> ctor, List<String> stringQueue,
                              Deque<Integer> intQueue, Map<Class<?>, Object> typed) {
        Class<?>[] pt = ctor.getParameterTypes();
        Object[] args = new Object[pt.length];
        int si = 0;
        for (int i = 0; i < pt.length; i++) {
            Class<?> t = pt[i];
            Object v = typed != null ? typed.get(t) : null;
            if (v != null) { args[i] = v; continue; }
            if (t == String.class) {
                args[i] = si < stringQueue.size() ? stringQueue.get(si++) : "";
            } else if (t == int.class) {
                Integer iv = intQueue != null ? intQueue.poll() : null;
                args[i] = iv == null ? 0 : iv;
            } else if (t == long.class) {
                args[i] = 0L;
            } else if (t == boolean.class) {
                args[i] = Boolean.FALSE;
            } else {
                args[i] = null;
            }
        }
        return args;
    }
}
