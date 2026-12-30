package dev.telephonykit.telephony_kit;

import android.app.Activity;
import android.os.SystemClock;
import java.lang.ref.WeakReference;

/**
 * Gives the screen back after a call. When a call brought the app to the
 * front, the app would stay open on its home screen after the call, over
 * whatever the user was doing (or over the lock screen). This moves it to the
 * back again. An app that was already on screen before the call stays.
 *
 * <p>All methods run on the main thread.
 */
final class CallReturn {
  private CallReturn() {}

  /** How long after a call an activity started for it may still show up. */
  private static final long LATE_START_MS = 3000;

  static volatile boolean enabled = true;

  private static boolean inCall;
  /** The app was not on screen when the first call started. */
  private static boolean wasHidden;
  /** The app was asked to open for a call but has not appeared yet. */
  private static boolean launchPending;
  private static long endedAt;
  private static WeakReference<Activity> visible = new WeakReference<>(null);

  static void onCallStarted(boolean appVisible) {
    if (inCall) return;
    inCall = true;
    wasHidden = !appVisible;
    launchPending = false;
  }

  /** The package is about to open the app for a ringing call. */
  static void onLaunchForCall() {
    launchPending = true;
  }

  /** No live call is left. Safe to call many times. */
  static void onCallsEnded() {
    if (!inCall) return;
    inCall = false;
    endedAt = SystemClock.elapsedRealtime();
    Activity activity = visible.get();
    if (wasHidden && activity != null) sendBack(activity);
  }

  /** The user asked for the app (a tapped notification), so keep it open. */
  static void keepOpen() {
    launchPending = false;
  }

  static void onActivityStarted(Activity activity) {
    visible = new WeakReference<>(activity);
    boolean late =
        launchPending
            && !inCall
            && wasHidden
            && SystemClock.elapsedRealtime() - endedAt < LATE_START_MS;
    launchPending = false;
    // The caller hung up while the app was still starting.
    if (late) sendBack(activity);
  }

  static void onActivityStopped(Activity activity) {
    if (visible.get() == activity) visible.clear();
  }

  private static void sendBack(Activity activity) {
    if (enabled && !activity.isFinishing()) activity.moveTaskToBack(true);
  }
}
