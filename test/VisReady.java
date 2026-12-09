package com.github.hyperpickup;

/** 验证 isReady() 已改为无锁：不能是 synchronized 方法。 */
public class VisReady {
    public static void main(String[] a) throws Exception {
        java.lang.reflect.Method m = RootShell.class.getDeclaredMethod("isReady");
        int mod = m.getModifiers();
        boolean sync = java.lang.reflect.Modifier.isSynchronized(mod);
        System.out.println("isReady synchronized = " + sync);
        if (sync) {
            System.out.println("FAIL: 仍是 synchronized，主线程可能被 root 建通道的 20s 锁堵住");
            System.exit(1);
        }
        // 无锁时调用必须立即返回（proc 为 null）
        long t0 = System.currentTimeMillis();
        boolean r = RootShell.isReady();
        long cost = System.currentTimeMillis() - t0;
        System.out.println("isReady() = " + r + ", 耗时 " + cost + "ms");
        if (cost > 100) { System.out.println("FAIL: 调用过慢"); System.exit(1); }
        System.out.println("PASS");
    }
}
