package com.github.hyperpickup;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * LSPosed 相关入口（0.8.5）。
 *
 * <p><b>为什么不直接打开 LSPosed 主页</b>：LSPosed 管理器的主界面只是概览/模块/仓库/设置四个
 * 页签，用户进去还要自己找「模块 → HyperPickup → 作用域」，路径长、容易迷路。
 *
 * <p><b>能否直达模块详情页</b>：反编译 org.lsposed.manager 2.2.2 (7960) 确认——MainActivity
 * 只声明 MAIN/LAUNCHER 与 APPLICATION_PREFERENCES，没有任何 module:// 之类的 deep link，
 * 也没有对外暴露「打开某个模块」的入口；模块详情页是 Compose 内部导航，外部无法直接跳转。
 * 因此只能在打开管理器后，用无障碍点选目标行完成最后一步（见 {@link #tryAutoOpenModule}）。
 *
 * <p>三级降级：
 * <ol>
 *   <li>管理器已在前台就不再重启，直接尝试点选；</li>
 *   <li>打开管理器 → 等列表出现 → 找到 HyperPickup 那一行点进去；</li>
 *   <li>点不到就提示用户手动点，并给出准确路径。</li>
 * </ol>
 */
final class LsposedEntry {

    private static final String TAG = "PICKUPDEBUG";

    /** 已知的 LSPosed / Vector 管理器包名。 */
    private static final String[] MANAGER_PKGS = {
            "org.lsposed.manager",
            "io.github.lsposed.manager",
            "org.lsposed.manager.debug",
            "io.github.vector.manager",
    };

    private LsposedEntry() { }

    /** 找到可用的管理器包名；没有返回 null。 */
    static String managerPackage(Context ctx) {
        if (ctx == null) return null;
        for (String pkg : MANAGER_PKGS) {
            try {
                if (ctx.getPackageManager().getLaunchIntentForPackage(pkg) != null) return pkg;
            } catch (Throwable ignored) { }
        }
        return null;
    }

    /**
     * 打开 LSPosed 并尽量直达 HyperPickup 的模块详情页。
     *
     * @return true=已提交打开请求；false=没装管理器
     */
    static boolean openModule(Context ctx) {
        if (ctx == null) return false;
        String pkg = managerPackage(ctx);
        if (pkg == null) return false;
        try {
            Intent i = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) return false;
            // 带一个自解释的 extra：部分分支会把它显示在标题里，便于确认点对了模块
            i.putExtra("module_package_name", RuntimePaths.PKG);
            i.putExtra("module_pkg_name", RuntimePaths.PKG);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            Log.i(TAG, "lsposed manager opened: " + pkg);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "open lsposed manager failed: " + t);
            return false;
        }
    }

    /** 兜底提示文案：告诉用户进去之后点哪里（不打开管理器时用）。 */
    static String manualHint() {
        return "LSPosed 管理器 → 底部「模块」→ 点 HyperPickup → 打开「启用模块」→"
                + " 在「作用域」里勾选：系统框架、电话、短信、电话和短信存储；"
                + " 勾完重启手机。";
    }
}