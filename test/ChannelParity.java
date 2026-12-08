import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * 通道一致性验证：同一条文本，用「短信 sender」与「通知 sender」分别跑，
 * 结果必须完全一致。这是「规则集统一」的核心验收。
 */
public class ChannelParity {

    static final String[] NEED = {
            "ExtractorRules.java", "PickupExtractor.java", "UserRules.java",
            "TodoWriter.java", "MissedSmsStore.java", "NotesBackend.java",
            "Repair.java", "Diagnostics.java"
    };

    public static void main(String[] args) throws Exception {
        // 0.9.4：不再写死 Windows 路径。优先系统属性 -Dhp.repo，其次环境变量 HP_REPO，
        // 最后回退到 user.dir（测试一般就在仓库根目录启动）。
        String repo = System.getProperty("hp.repo", System.getenv("HP_REPO"));
        if (repo == null || repo.isEmpty()) repo = System.getProperty("user.dir");
        Path srcDir = Paths.get(repo, "app", "src", "com", "github", "hyperpickup");
        Path tmp = Files.createTempDirectory("par");
        for (String f : NEED) Files.copy(srcDir.resolve(f), tmp.resolve(f));

        // 0.9.4：与 FullReg 同样的改法——不再运行时重编译选中的源文件，
        // 直接用 assembleDebug 编译好的 app classes（装机同一份字节码）。
        // 运行时重编天然脆弱：被测类多一个依赖（ProcessSync/RuntimePaths/GeneratedRules）
        // 就崩，测试变成维护源码清单。
        String appCls = System.getProperty("hp.classes",
                Paths.get(repo, "app", "build", "intermediates", "javac", "debug", "classes").toString());
        if (!Files.isDirectory(Paths.get(appCls))) {
            System.out.println("缺少已编译的 app classes: " + appCls);
            System.out.println("先运行 tools/build_apk.sh");
            System.exit(2);
        }

        String androidJar = System.getProperty("hp.android.jar",
                System.getenv("ANDROID_JAR"));
        if (androidJar == null || androidJar.isEmpty()) {
            androidJar = "/workspace/work/android-sdk/platforms/android-34/android.jar";
        }

        URLClassLoader cl = new URLClassLoader(
                new URL[]{Paths.get(appCls).toUri().toURL(),
                          Paths.get(androidJar).toUri().toURL()});
        Class<?> k = cl.loadClass("com.github.hyperpickup.PickupExtractor");
        k.getMethod("init", cl.loadClass("android.content.Context")).invoke(null, new Object[]{null});

        Method extractS = k.getMethod("extract", String.class, String.class);
        Method placeS = k.getMethod("extractPlace", String.class, String.class);

        String[][] texts = {
            {"短信", "【驿小哥】您的快递圆通，已到江南绿城西门北50米顺丰速运驿收发，凭4-3-5120免费取，如有疑问可到店咨询，谢谢。"},
            {"通知", "您的商品已存放至菜鸟驿站代收点，请凭取件码（26-3-1020）及时取件，今日共1个快递待取。"},
            {"短信", "包裹待签收【取件码-6-4-3009】，手机号已加密，享号码保护服务，点击查看详情>>"},
            {"短信", "【丰巢】凭22-2-3579到华润万家旁丰巢柜取件"},
            {"通知", "【菜鸟驿站】您的包裹已到站，取件码 8-2-4437，请及时取件"},
            {"短信", "【某银行】您的验证码是 123456，5分钟内有效，请勿泄露"},
            {"通知", "【某商城】恭喜获得取件码优惠券，满100减20"},
        };

        String[] senders = {"1069888877", "通知:com.xunmeng.pinduoduo"};
        int pass = 0, fail = 0;
        for (String[] t : texts) {
            for (String sd : senders) {
                @SuppressWarnings("unchecked")
                List<String> codes = (List<String>) extractS.invoke(null, sd, t[1]);
                String place = (String) placeS.invoke(null, sd, t[1]);
                System.out.println("sender=" + sd);
                System.out.println("  codes=" + codes + "  place=" + place);
            }
            // 两个 sender 的结果必须一致
            @SuppressWarnings("unchecked")
            List<String> a = (List<String>) extractS.invoke(null, senders[0], t[1]);
            @SuppressWarnings("unchecked")
            List<String> b = (List<String>) extractS.invoke(null, senders[1], t[1]);
            String pa = (String) placeS.invoke(null, senders[0], t[1]);
            String pb = (String) placeS.invoke(null, senders[1], t[1]);
            boolean ok = a.equals(b) && pa.equals(pb);
            if (ok) pass++; else fail++;
            System.out.println((ok ? "  ✓ 两通道一致" : "  ✗ 两通道不一致!"));
            System.out.println();
        }
        System.out.println("一致性 TOTAL=" + texts.length + " PASS=" + pass + " FAIL=" + fail);
    }
}
