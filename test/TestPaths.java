import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 测试用的路径解析 —— <b>不硬编码任何机器相关路径</b>。
 *
 * <h3>为什么要这个类</h3>
 * 早期测试把仓库路径和 android.jar 写死成 {@code D:\project\...}、
 * {@code D:\develop\android-sdk\...}，只有那台 Windows 机器能跑。
 * 后来改成写死 {@code /workspace/work/android-sdk/...}——<b>换汤不换药</b>，
 * 只是换成了另一台机器的路径。
 *
 * <h3>正确做法</h3>
 * Android SDK 的位置本来就有标准来源，按优先级：
 * <ol>
 *   <li>{@code -Dhp.android.jar=/path/to/android.jar}（显式覆盖，调试用）</li>
 *   <li>环境变量 {@code ANDROID_JAR}</li>
 *   <li>{@code ANDROID_HOME} / {@code ANDROID_SDK_ROOT} + platforms/&lt;api&gt;/android.jar</li>
 *   <li><b>{@code local.properties} 里的 {@code sdk.dir}</b> —— Gradle 用的就是它，
 *       已被 .gitignore 忽略，每台机器各自配置，是这里最该优先信任的来源</li>
 *   <li>{@code app/build/intermediates/...} 反推 SDK（较脆，仅兜底）</li>
 * </ol>
 *
 * 仓库根目录同理：优先 {@code -Dhp.repo} / {@code HP_REPO}，否则从当前工作目录
 * 向上找 {@code settings.gradle}，找不到再用 {@code user.dir}。
 */
final class TestPaths {

    private static final String DEFAULT_API = "34";

    /** 仓库根目录。 */
    static Path repo() {
        String explicit = System.getProperty("hp.repo");
        if (explicit == null || explicit.isEmpty()) explicit = System.getenv("HP_REPO");
        if (explicit != null && !explicit.isEmpty()) return Paths.get(explicit);

        // 从工作目录向上找，直到看见 settings.gradle —— 这样在子目录里跑也能找到
        Path p = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        for (int i = 0; i < 6 && p != null; i++) {
            if (Files.exists(p.resolve("settings.gradle"))) return p;
            p = p.getParent();
        }
        return Paths.get(System.getProperty("user.dir")).toAbsolutePath();
    }

    /** android.jar 的完整路径；找不到时返回最有可能的候选（调用方会报错提示）。 */
    static String androidJar() {
        String v = firstNonEmpty(
                System.getProperty("hp.android.jar"),
                System.getenv("ANDROID_JAR"));
        if (v != null) return v;

        for (String envName : new String[]{"ANDROID_HOME", "ANDROID_SDK_ROOT"}) {
            String sdk = System.getenv(envName);
            if (sdk == null || sdk.isEmpty()) continue;
            File f = new File(sdk, "platforms/android-" + DEFAULT_API + "/android.jar");
            if (f.isFile()) return f.getAbsolutePath();
        }

        // local.properties：Gradle 自己也读它，最可靠的机器本地来源
        String sdkDir = readSdkDir(repo().resolve("local.properties"));
        if (sdkDir != null) {
            File f = new File(sdkDir, "platforms/android-" + DEFAULT_API + "/android.jar");
            if (f.isFile()) return f.getAbsolutePath();
        }

        // 最后的兜底：如果 app 的编译产物存在，说明 SDK 一定在某处；
        // 这里只给一个可读的错误提示，不再瞎猜路径。
        return "<找不到 android.jar：请设置 local.properties 的 sdk.dir，" +
               "或 -Dhp.android.jar=/path/to/android.jar>";
    }

    /** 已编译的 app classes（装机同一份字节码）。 */
    static Path appClasses() {
        String v = System.getProperty("hp.classes");
        if (v != null && !v.isEmpty()) return Paths.get(v);
        return repo().resolve("app/build/intermediates/javac/debug/classes");
    }

    private static String readSdkDir(Path props) {
        try {
            if (!Files.isRegularFile(props)) return null;
            for (String line : Files.readAllLines(props, StandardCharsets.UTF_8)) {
                line = line.trim();
                if (line.startsWith("#")) continue;
                if (line.startsWith("sdk.dir=")) {
                    String v = line.substring("sdk.dir=".length()).trim();
                    // Windows 的 local.properties 会写成 C\:\\Users\\...
                    v = v.replace("\\:", ":").replace("\\\\", "\\");
                    return v.isEmpty() ? null : v;
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private static String firstNonEmpty(String... vals) {
        for (String v : vals) {
            if (v != null && !v.isEmpty()) return v;
        }
        return null;
    }

    private TestPaths() { }
}