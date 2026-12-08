package com.github.hyperpickup;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Process;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * 跨进程入口的调用方策略。
 *
 * 背景：TodoProvider 必须 exported=true，否则 LSPosed 注入到 system_server /
 * com.android.phone / com.android.providers.telephony 的 Hook 无法唤醒模块 App。
 * 但 exported=true 且不校验调用方时，任意普通 App 都能伪造取件短信、触发写库/通知，
 * 或把某个取件码标记为已取件。
 *
 * 因此：
 *  - onSms / onMissed 只接受系统、电话、短信、telephony provider、模块自身；
 *  - markDone 只接受模块自身（通知动作/链路测试都在 App 进程）；
 *  - 其他 UID 一律拒绝并记录（不打印短信正文）。
 *
 * 说明：这里用 UID + 包名白名单，而不是 android:permission。
 * 系统进程不持有本 App 的签名权限，纯 permission 会阻断核心唤醒链路。
 */
final class CallerPolicy {

    static final int SYSTEM_UID = 1000;
    static final int PHONE_UID = 1001;

    /**
     * 允许上报短信/通知事件的包名。
     * 覆盖 AOSP 与 MIUI／HyperOS 的短信实现。
     */
    private static final Set<String> TRUSTED_SMS_PACKAGES = new HashSet<>(Arrays.asList(
            "com.android.mms",
            "com.miui.mms",
            "com.android.phone",
            "com.android.providers.telephony"
    ));

    /**
     * 0.15.0：允许上报「Hook 命中记录」的包名。
     *
     * <p><b>为什么要单独一张表</b>：命中记录由<b>被注入的进程</b>写回，
     * 除了短信那几个，还包括负一屏（{@code com.miui.personalassistant}）。
     * 负一屏不在短信白名单里——它本来也不该能伪造短信，所以不能塞进
     * {@link #TRUSTED_SMS_PACKAGES}，否则「任意包名同名即可伪造短信」的口子又开了。
     *
     * <p>这张表只用于 {@code hookHit} 这一个方法，载荷只有
     * { 包名 → 时间戳 + 计数 }，<b>不含正文、取件码、发送方</b>，
     * 且长度上限 8KB、只累加不覆盖。即便被滥用，最坏结果是某个目标多显示
     * 一条「N 分钟前命中过」，不会影响取件链路。
     *
     * <p>同样要求「真的是那个 App」：必须是系统应用（见 {@link #isSystemOrDefaultSms}）。
     */
    private static final Set<String> TRUSTED_HIT_REPORTERS = new HashSet<>(Arrays.asList(
            "com.miui.personalassistant",
            "com.miui.home"
    ));

    private CallerPolicy() {
    }

    /**
     * 是否允许上报 Hook 命中记录。
     *
     * <p>短信白名单（含 system/phone uid）本来就该允许——它们也在写命中记录；
     * 另外放行 {@link #TRUSTED_HIT_REPORTERS} 里的系统应用。
     */
    static boolean isTrustedHitReporter(Context ctx, int uid) {
        if (isTrustedSmsUid(ctx, uid)) return true;
        if (ctx == null) return false;
        try {
            PackageManager pm = ctx.getPackageManager();
            String[] packages = pm.getPackagesForUid(uid);
            if (packages != null) {
                for (String pkg : packages) {
                    if (TRUSTED_HIT_REPORTERS.contains(pkg)
                            && isSystemOrDefaultSms(ctx, pm, pkg)) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    static boolean isSelf(int uid) {
        return uid == Process.myUid();
    }

    static boolean isTrustedSmsUid(Context ctx, int uid) {
        if (isSelf(uid) || uid == SYSTEM_UID || uid == PHONE_UID) {
            return true;
        }
        if (ctx == null) {
            return false;
        }
        try {
            PackageManager pm = ctx.getPackageManager();
            String[] packages = pm.getPackagesForUid(uid);
            if (packages != null) {
                for (String pkg : packages) {
                    // v4.1.0：光看包名不够。白名单里有 com.huawei.mms 这种
                    // 「本机根本没有」的包名，任何 App 只要起个同名包就能调 Provider
                    // 伪造取件码。再加一道：必须是系统应用（或用户自己设的默认短信 App）。
                    if (isTrustedSmsPackage(pkg) && isSystemOrDefaultSms(ctx, pm, pkg)) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    static boolean isTrustedSmsPackage(String pkg) {
        return pkg != null && TRUSTED_SMS_PACKAGES.contains(pkg);
    }

    /**
     * 白名单里的包名还必须「真的是那个 App」：系统应用（含被商店更新过的），
     * 或者用户当前设置的默认短信 App。
     *
     * <p>只按包名判断时，白名单里那些本机不存在的名字（如小米机器上的
     * {@code com.huawei.mms}）可以被任意 App 占用，进而调用 Provider 注入假取件码。
     */
    private static boolean isSystemOrDefaultSms(Context ctx, PackageManager pm, String pkg) {
        try {
            android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            int sysFlags = android.content.pm.ApplicationInfo.FLAG_SYSTEM
                    | android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP;
            if ((ai.flags & sysFlags) != 0) return true;
        } catch (Throwable ignored) { }
        try {
            String def = android.provider.Telephony.Sms.getDefaultSmsPackage(ctx);
            return pkg.equals(def);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 仅用于日志：UID + 包名，不包含短信内容。 */
    static String describe(Context ctx, int uid) {
        if (ctx == null) {
            return "uid=" + uid;
        }
        try {
            String[] packages = ctx.getPackageManager().getPackagesForUid(uid);
            if (packages != null && packages.length > 0) {
                return "uid=" + uid + " pkg=" + String.join(",", packages);
            }
        } catch (Throwable ignored) {
        }
        return "uid=" + uid;
    }
}
