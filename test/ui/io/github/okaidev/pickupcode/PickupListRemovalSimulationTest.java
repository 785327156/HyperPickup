package io.github.okaidev.pickupcode;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.annotation.LooperMode;
import org.robolectric.annotation.SQLiteMode;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** Simulated Android UI smoke test: checking a pickup removes the app-local item. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PickupListRemovalSimulationTest {
    @Test public void checkedItemDisappearsFromListAndDatabase() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("dedup", Context.MODE_PRIVATE).edit()
                .putStringSet("backend_targets", java.util.Collections.emptySet())
                .putBoolean("local_target_initialized", true).apply();
        PickupDatabase db = PickupDatabase.get(context);
        String code = "98-7-" + (System.nanoTime() % 10000);
        PickupRecord record = record(code, "sim-ui-" + code);
        record.isTest = 0;
        long id = onWorker(() -> db.pickupDao().insert(record));
        assertTrue(id > 0);

        PickupListActivity activity = Robolectric.buildActivity(PickupListActivity.class)
                .setup().get();
        try {
            TextView codeView = waitForText(activity, code, 5000L);
            assertNotNull("模拟列表应显示新建的取件码", codeView);
            TextView check = findActionInRecordRow(codeView, "✓ 取件");
            assertNotNull("该记录行应有自己的取件按钮", check);
            check.performClick();

            long deadline = System.currentTimeMillis() + 5000L;
            while (System.currentTimeMillis() < deadline) {
                shadowOf(Looper.getMainLooper()).idle();
                PickupRecord remaining = onWorker(() -> db.pickupDao().byId(id));
                if (remaining == null) break;
                Thread.sleep(40L);
            }
            assertNull("打勾后记录应从本地库移除", onWorker(() -> db.pickupDao().byId(id)));
            shadowOf(Looper.getMainLooper()).idle();
            assertNull("刷新后的模拟列表不应再显示此取件码", findText(activity.getWindow().getDecorView(), code));
        } finally {
            activity.finish();
        }
    }

    @Test public void desktopAndNegativeScreenAppearancePreferencesAreIndependent() {
        Context context = RuntimeEnvironment.getApplication();
        WidgetAppearancePrefs.reset(context, WidgetAppearancePrefs.DESKTOP);
        WidgetAppearancePrefs.reset(context, WidgetAppearancePrefs.NEGATIVE);
        try {
            WidgetAppearancePrefs.setFontSp(context, WidgetAppearancePrefs.DESKTOP, 14);
            WidgetAppearancePrefs.setFontSp(context, WidgetAppearancePrefs.NEGATIVE, 22);
            WidgetAppearancePrefs.setGlassAlpha(context, WidgetAppearancePrefs.DESKTOP, 35);
            WidgetAppearancePrefs.setGlassAlpha(context, WidgetAppearancePrefs.NEGATIVE, 82);
            WidgetAppearancePrefs.setTextColor(context, WidgetAppearancePrefs.DESKTOP, 0xFFFFAA33);
            WidgetAppearancePrefs.setTextColor(context, WidgetAppearancePrefs.NEGATIVE, 0xFF55CCEE);

            assertEquals(14, WidgetAppearancePrefs.fontSp(context, WidgetAppearancePrefs.DESKTOP));
            assertEquals(22, WidgetAppearancePrefs.fontSp(context, WidgetAppearancePrefs.NEGATIVE));
            assertEquals(35, WidgetAppearancePrefs.glassAlpha(context, WidgetAppearancePrefs.DESKTOP));
            assertEquals(82, WidgetAppearancePrefs.glassAlpha(context, WidgetAppearancePrefs.NEGATIVE));
            assertEquals(0xFFFFAA33, WidgetAppearancePrefs.textColor(context, WidgetAppearancePrefs.DESKTOP));
            assertEquals(0xFF55CCEE, WidgetAppearancePrefs.textColor(context, WidgetAppearancePrefs.NEGATIVE));
        } finally {
            WidgetAppearancePrefs.reset(context, WidgetAppearancePrefs.DESKTOP);
            WidgetAppearancePrefs.reset(context, WidgetAppearancePrefs.NEGATIVE);
        }
    }

    @Test public void duplicatePendingCodesAreNotSilentlyPickedByNotificationAction() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        PickupDatabase db = PickupDatabase.get(context);
        String code = "97-6-" + (System.nanoTime() % 10000);
        long first = onWorker(() -> db.pickupDao().insert(record(code, "dup-a-" + code)));
        long second = onWorker(() -> db.pickupDao().insert(record(code, "dup-b-" + code)));
        assertTrue(first > 0 && second > 0);
        int result = onWorker(() -> PickupRepository.get(context).markDoneByCodeSync(code));
        assertEquals(-2, result);
        assertNotNull(onWorker(() -> db.pickupDao().byId(first)));
        assertNotNull(onWorker(() -> db.pickupDao().byId(second)));
        onWorker(() -> { db.pickupDao().delete(first); db.pickupDao().delete(second); return null; });
    }

    @Test public void undoRestoreKeepsTheOriginalEventHash() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        PickupDatabase db = PickupDatabase.get(context);
        String code = "96-5-" + (System.nanoTime() % 10000);
        PickupRecord original = record(code, "undo-" + code);
        long id = onWorker(() -> db.pickupDao().insert(original));
        assertTrue(id > 0);
        onWorker(() -> { db.pickupDao().delete(id); return null; });
        boolean restored = onWorker(() -> PickupRepository.get(context).restoreRemovedRecordSync(original));
        assertTrue(restored);
        PickupRecord back = onWorker(() -> db.pickupDao().findByEventHash(original.eventHash));
        assertNotNull(back);
        assertEquals(code, back.code);
        assertEquals(PickupRecord.STATUS_PENDING, back.status);
        onWorker(() -> { db.pickupDao().delete(back.id); return null; });
    }

    private static PickupRecord record(String code, String hash) {
        PickupRecord record = new PickupRecord();
        record.code = code;
        record.source = "模拟测试";
        record.place = "模拟驿站";
        record.receivedAt = System.currentTimeMillis();
        record.createdAt = record.receivedAt;
        record.lastSeenAt = record.receivedAt;
        record.eventHash = hash;
        record.status = PickupRecord.STATUS_PENDING;
        record.syncState = "NONE";
        record.rawSources = "[]";
        return record;
    }

    private static TextView waitForText(Activity activity, String text, long timeoutMs)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle();
            TextView found = findText(activity.getWindow().getDecorView(), text);
            if (found != null) return found;
            Thread.sleep(30L);
        }
        return null;
    }

    private static TextView findActionInRecordRow(View codeView, String action) {
        ViewParent parent = codeView.getParent();
        while (parent instanceof View) {
            View row = (View) parent;
            if (row instanceof ViewGroup) {
                TextView button = findText(row, action);
                if (button != null) return button;
            }
            parent = row.getParent();
        }
        return null;
    }

    private static TextView findText(View view, String target) {
        if (view instanceof TextView && target.contentEquals(((TextView) view).getText()))
            return (TextView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView result = findText(group.getChildAt(i), target);
                if (result != null) return result;
            }
        }
        return null;
    }

    private interface Worker<T> { T run(); }
    private static <T> T onWorker(Worker<T> work) throws Exception {
        final Object[] result = new Object[1];
        final Throwable[] error = new Throwable[1];
        CountDownLatch latch = new CountDownLatch(1);
        new Thread(() -> {
            try { result[0] = work.run(); }
            catch (Throwable t) { error[0] = t; }
            finally { latch.countDown(); }
        }, "pickup-sim-test-db").start();
        assertTrue("database operation timed out", latch.await(5, TimeUnit.SECONDS));
        if (error[0] != null) throw new AssertionError(error[0]);
        @SuppressWarnings("unchecked") T value = (T) result[0];
        return value;
    }
}
