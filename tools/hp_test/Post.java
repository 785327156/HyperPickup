import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Looper;

/**
 * 以目标 App 自身身份发布一条通知。
 * 用法：app_process /data/local/tmp/hp_test Post <title> <body>
 * 实际运行的进程 UID 决定了通知的 pkg（用 su <uid> 启动本程序）。
 */
public class Post {
    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        String title = args.length > 0 ? args[0] : "测试";
        String body = args.length > 1 ? args[1] : "取件码 1-2-3456";
        String tag = args.length > 2 ? args[2] : "hp_probe";

        Class<?> at = Class.forName("android.app.ActivityThread");
        Object app = null;
        try {
            app = at.getMethod("currentActivityThread").invoke(null);
        } catch (Throwable ignored) { }
        Context ctx;
        if (app != null) {
            ctx = (Context) at.getMethod("getSystemContext").invoke(app);
        } else {
            ctx = (Context) at.getMethod("getSystemContext")
                    .invoke(at.getMethod("systemMain").invoke(null));
        }

        NotificationManager nm =
                (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        Notification.Builder b = new Notification.Builder(ctx, "hp_test_ch")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body));
        // API 26+ 需要 channel
        try {
            nm.createNotificationChannel(new android.app.NotificationChannel(
                    "hp_test_ch", "test", NotificationManager.IMPORTANCE_HIGH));
        } catch (Throwable ignored) { }
        nm.notify(tag, 20251207, b.build());
        System.out.println("POSTED tag=" + tag + " title=" + title + " body=" + body);
    }
}
