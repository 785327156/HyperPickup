package com.github.hyperpickup;

/**
 * 纯 JVM 测试：CallerPolicy 的包名白名单。
 * 不依赖 Android 运行时（android.jar 仅提供类型声明）。
 *
 * 运行：
 *   javac -encoding UTF-8 -cp %ANDROID_JAR% -d test/out \
 *     app/src/io/github/okaidev/pickupcode/CallerPolicy.java test/CallerPolicyTest.java
 *   java -cp test/out com.github.hyperpickup.CallerPolicyTest
 */
public class CallerPolicyTest {

    public static void main(String[] args) {
        int pass = 0;
        int fail = 0;

        // 0.9.4：移除 com.oplus.mms / com.coloros.mms。
        // 0.8.1 那次「移除小米（HyperOS/MIUI）以外的系统适配」把它们从
        // CallerPolicy 里删掉了，但这条测试没跟着改，一直红着——
        // 属于既有的测试漂移，不是提取逻辑的问题。以当前实现为准。
        String[] trusted = {
                "com.android.mms",
                "com.miui.mms",
                "com.android.phone",
                "com.android.providers.telephony"
        };
        for (String pkg : trusted) {
            if (CallerPolicy.isTrustedSmsPackage(pkg)) {
                pass++;
                System.out.println("PASS trusted " + pkg);
            } else {
                fail++;
                System.out.println("FAIL trusted " + pkg);
            }
        }

        String[] untrusted = {
                "com.evil",
                "com.android.mms.fake",
                "com.tencent.mm",
                "",
                null
        };
        for (String pkg : untrusted) {
            if (!CallerPolicy.isTrustedSmsPackage(pkg)) {
                pass++;
                System.out.println("PASS rejected " + pkg);
            } else {
                fail++;
                System.out.println("FAIL rejected " + pkg);
            }
        }

        System.out.println("TOTAL: PASS=" + pass + " FAIL=" + fail);
        if (fail != 0) {
            System.exit(1);
        }
    }
}
