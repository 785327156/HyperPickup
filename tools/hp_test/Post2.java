import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Looper;

/**
 * 以白名单包名发布通知（端到端验证用）。
 * 运行身份决定有没有发布权限：用 uid 1000 + com.xiaomi.mi_connect_service。
 */
public class Post2 {
    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        String title = args.length > 0 ? args[0] : "设备互联";
        String body  = args.length > 1 ? args[1] : "取件码 1-2-3456";
        String tag   = args.length > 2 ? args[2] : "hp_probe";

        Class<?> at = Class.forName("android.app.ActivityThread");
        Object app = at.getMethod("systemMain").invoke(null);
        Context sys = (Context) at.getMethod("getSystemContext").invoke(app);
        Context pkg = sys.createPackageContext("com.xiaomi.mi_connect_service",
                Context.CONTEXT_IGNORE_SECURITY);

        NotificationManager nm =
                (NotificationManager) pkg.getSystemService(Context.NOTIFICATION_SERVICE);
        NotificationChannel ch = new NotificationChannel(
                "hp_e2e", "e2e", NotificationManager.IMPORTANCE_HIGH);
        nm.createNotificationChannel(ch);

        Notification n = new Notification.Builder(pkg, "hp_e2e")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .build();
        nm.notify(tag, 20251208, n);
        System.out.println("POSTED2 tag=" + tag + " body=" + body);
    }
}
