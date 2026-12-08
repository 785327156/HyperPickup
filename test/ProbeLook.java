import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 诊断 lookLikePickupSms 为何返回 false */
public class ProbeLook {

    static final String[] NEED = {
            "ExtractorRules.java", "PickupExtractor.java", "UserRules.java",
            "TodoWriter.java", "MissedSmsStore.java", "NotesBackend.java",
            "Repair.java", "Diagnostics.java"
    };

    public static void main(String[] args) throws Exception {
        String body = args.length > 0 ? args[0]
                : "包裹待签收【取件码-6-4-3009】，手机号已加密，享号码保护服务，点击查看详情>>";
        // 0.9.4：不再写死 Windows 路径。优先系统属性 -Dhp.repo，其次环境变量 HP_REPO，
        // 最后回退到 user.dir（测试一般就在仓库根目录启动）。
        String repo = System.getProperty("hp.repo", System.getenv("HP_REPO"));
        if (repo == null || repo.isEmpty()) repo = System.getProperty("user.dir");
        Path srcDir = Paths.get(repo, "app", "src", "com", "github", "hyperpickup");
        Path tmp = Files.createTempDirectory("pl");
        for (String f : NEED) Files.copy(srcDir.resolve(f), tmp.resolve(f));

        String androidJar = System.getProperty("hp.android.jar", System.getenv("ANDROID_JAR"));
        if (androidJar == null || androidJar.isEmpty()) {
            androidJar = "/workspace/work/android-sdk/platforms/android-34/android.jar";
        }
        StringBuilder cmd = new StringBuilder("javac -encoding UTF-8 -nowarn -cp ")
                .append(androidJar).append(" -d ").append(tmp);
        for (String f : NEED) cmd.append(" ").append(tmp.resolve(f));
        Process c = Runtime.getRuntime().exec(cmd.toString());
        if (c.waitFor() != 0) {
            System.out.println(new String(c.getErrorStream().readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8));
            System.exit(2);
        }

        URLClassLoader cl = new URLClassLoader(
                new URL[]{tmp.toUri().toURL(), Paths.get(androidJar).toUri().toURL()});
        Class<?> k = cl.loadClass("com.github.hyperpickup.PickupExtractor");
        k.getMethod("init", cl.loadClass("android.content.Context")).invoke(null, new Object[]{null});

        Object r = k.getMethod("activeRules").invoke(null);
        Class<?> rc = r.getClass();

        Pattern pFeat = (Pattern) rc.getField("patternFeature").get(r);
        Pattern pAny = (Pattern) rc.getField("patternAnyToken").get(r);

        System.out.println("body = " + body);
        System.out.println();
        System.out.println("patternFeature 命中 = " + pFeat.matcher(body).find());
        System.out.println("patternAnyToken 命中 = " + pAny.matcher(body).find());
        System.out.println();
        System.out.println("patternAnyToken 的全部候选：");
        Matcher m = pAny.matcher(body);
        while (m.find()) {
            System.out.println("   [" + m.group(1) + "]  位置 " + m.start() + "-" + m.end());
        }
        System.out.println();
        Method valid = k.getMethod("validCode", rc, String.class);
        m = pAny.matcher(body);
        while (m.find()) {
            System.out.println("   " + m.group(1) + "  validCode=" + valid.invoke(null, r, m.group(1)));
        }
    }
}
