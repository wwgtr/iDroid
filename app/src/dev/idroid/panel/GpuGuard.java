// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

/**
 * Whether a boot may draw with the GPU. A GPU driver can panic the phone's kernel as iOS
 * starts to draw (tiann/iDroid#945, a Dimensity 7300's Mali-G615 MC2), which an app cannot
 * catch: instead the boot is marked before the GPU's host starts, and the mark is taken off
 * once the phone has stayed up for SETTLE_MS. A mark found after a restart of the phone
 * turns the GPU off, so that it restarts the phone once and not at every boot. The user's
 * choice is kept in Settings.
 */
final class GpuGuard {
    private static final String TAG = "iDroid";
    private static final String PREFS = "gpu-guard";
    private static final String ENABLED = "enabled", ARMED = "armed-boot", TRIPPED = "tripped";
    private static final long SETTLE_MS = 90_000;
    /** Chips whose GPU stays off until the user turns it on: MediaTek Dimensity 7300. */
    private static final String[] OPT_IN_SOCS = {"MT6878"};
    /** Which arming the pending disarm belongs to. */
    private static int generation;

    private GpuGuard() { }

    static boolean optIn() {
        if (Build.VERSION.SDK_INT < 31) return false;
        for (String soc : OPT_IN_SOCS)
            if (Build.SOC_MODEL.toUpperCase(java.util.Locale.ROOT).startsWith(soc)) return true;
        return false;
    }

    static synchronized boolean enabled(Context c) {
        recover(c);
        return prefs(c).getBoolean(ENABLED, !optIn());
    }

    /** True where the GPU was turned off because the phone restarted while it drew. */
    static synchronized boolean tripped(Context c) {
        recover(c);
        return prefs(c).getBoolean(TRIPPED, false);
    }

    static synchronized void setEnabled(Context c, boolean on) {
        generation++;
        prefs(c).edit().putBoolean(ENABLED, on).remove(TRIPPED).remove(ARMED).commit();
    }

    /** Before the GPU's host starts. commit(), not apply(): a panic loses what is not written. */
    static synchronized void arm(Context c) {
        generation++;
        prefs(c).edit().putInt(ARMED, bootCount(c)).commit();
    }

    /** The host did not take the device: nothing will draw with it. */
    static synchronized void disarm(Context c) {
        generation++;
        prefs(c).edit().remove(ARMED).commit();
    }

    /** The host is up: the mark comes off if the phone is still running after SETTLE_MS. */
    static synchronized void disarmLater(Context c) {
        final Context app = c.getApplicationContext();
        final int mine = generation;
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(SETTLE_MS);
            } catch (InterruptedException e) {
                return;
            }
            synchronized (GpuGuard.class) {
                if (mine == generation) disarm(app);
            }
        }, "gpu guard");
        t.setDaemon(true);
        t.start();
    }

    private static void recover(Context c) {
        SharedPreferences p = prefs(c);
        int armed = p.getInt(ARMED, -1), now = bootCount(c);
        if (armed < 0 || now < 0 || armed == now) return;
        Log.w(TAG, "the phone restarted while the GPU drew: the GPU is off (Settings)");
        p.edit().putBoolean(ENABLED, false).putBoolean(TRIPPED, true).remove(ARMED).commit();
    }

    /** How many times the phone has started; -1 where it cannot be read. */
    private static int bootCount(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
