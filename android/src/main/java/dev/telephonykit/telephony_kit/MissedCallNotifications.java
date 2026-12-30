package dev.telephonykit.telephony_kit;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.CallLog;
import android.service.notification.StatusBarNotification;
import android.telecom.TelecomManager;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Missed call notifications, one per phone number. As the default dialer the
 * app is asked to show them through {@link TelephonyKitMissedCallReceiver};
 * Telecom then does not show its own.
 *
 * <p>The count of each number is read from the call log (missed calls still
 * marked new), not from Telecom, whose count covers all numbers. Opening,
 * swiping away or calling back from a notification marks that number's calls
 * as seen, so its next missed call starts at one again.
 */
public final class MissedCallNotifications {
  private MissedCallNotifications() {}

  static final String CHANNEL = "telephony_kit_missed_calls";
  /** Shared by all of them; the tag tells numbers apart. The summary has none. */
  static final int NOTIFICATION_ID = 0x7e1f;
  private static final String GROUP = "telephony_kit_missed_calls";
  private static final String TAG_PREFIX = "missed:";
  private static final String PREFS = "telephony_kit_missed_calls";
  private static final String KEY_ENABLED = "enabled";
  private static final String NEW_MISSED =
      CallLog.Calls.TYPE + " = " + CallLog.Calls.MISSED_TYPE + " AND " + CallLog.Calls.NEW + " = 1";
  private static final int MAX_LINES = 6;

  private static String pendingOpen;

  /** The unseen missed calls of one number. */
  private static final class Missed {
    final String number;
    final List<String> ids = new ArrayList<>();

    Missed(String number) {
      this.number = number;
    }
  }

  private static SharedPreferences prefs(Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
  }

  /** Whether the package shows missed call notifications (default true). */
  public static boolean isEnabled(Context context) {
    return prefs(context).getBoolean(KEY_ENABLED, true);
  }

  /** Turns missed call notifications on or off. Off also clears the current ones. */
  public static void setEnabled(Context context, boolean enabled) {
    prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
    if (!enabled) cancel(context);
  }

  /** Removes the notifications and tells Telecom the missed calls were seen. */
  public static void clear(Context context) {
    cancel(context);
    TelecomManager telecom = context.getSystemService(TelecomManager.class);
    if (telecom == null) return;
    try {
      // Allowed for the default dialer; resets Telecom's missed call count.
      telecom.cancelMissedCallsNotification();
    } catch (RuntimeException ignored) {
      // Not the default dialer.
    }
  }

  /**
   * The number of the missed call notification the user tapped since the last
   * call ("" for the summary or a hidden number), or null. Clears the
   * request, so each one is handled once.
   */
  public static synchronized String takeOpenRequest() {
    String number = pendingOpen;
    pendingOpen = null;
    return number;
  }

  static synchronized void requestOpen(String number) {
    pendingOpen = number == null ? "" : number;
  }

  static void cancel(Context context) {
    NotificationManager nm = context.getSystemService(NotificationManager.class);
    if (nm == null) return;
    for (String tag : activeTags(nm)) nm.cancel(tag, NOTIFICATION_ID);
    nm.cancel(NOTIFICATION_ID);
  }

  /** Marks the missed calls of one number as seen, or all for a null number. */
  static void markSeen(Context context, String number) {
    Map<String, Missed> missed = number == null ? null : newMissedCalls(context);
    if (missed == null) {
      clear(context);
      return;
    }
    NotificationManager nm = context.getSystemService(NotificationManager.class);
    String key = keyFor(number);
    if (nm != null) nm.cancel(TAG_PREFIX + key, NOTIFICATION_ID);
    Missed seen = missed.remove(key);
    if (seen != null) markSeenInCallLog(context, seen.ids);
    if (missed.isEmpty()) {
      clear(context);
    } else if (nm != null) {
      updateSummary(context, nm, missed, null, TAG_PREFIX + key);
    }
  }

  private static void markSeenInCallLog(Context context, List<String> ids) {
    ContentValues values = new ContentValues();
    values.put(CallLog.Calls.NEW, 0);
    values.put(CallLog.Calls.IS_READ, 1);
    StringBuilder where = new StringBuilder(CallLog.Calls._ID + " IN (");
    for (int i = 0; i < ids.size(); i++) where.append(i == 0 ? "?" : ",?");
    try {
      context
          .getContentResolver()
          .update(
              CallLog.Calls.CONTENT_URI,
              values,
              where.append(")").toString(),
              ids.toArray(new String[0]));
    } catch (RuntimeException ignored) {
      // WRITE_CALL_LOG not granted.
    }
  }

  /**
   * Unseen missed calls by {@link #keyFor number key}, newest first, or null
   * if the call log cannot be read.
   */
  private static Map<String, Missed> newMissedCalls(Context context) {
    try (Cursor c =
        context
            .getContentResolver()
            .query(
                CallLog.Calls.CONTENT_URI,
                new String[] {CallLog.Calls._ID, CallLog.Calls.NUMBER},
                NEW_MISSED,
                null,
                CallLog.Calls.DATE + " DESC")) {
      if (c == null) return null;
      Map<String, Missed> result = new LinkedHashMap<>();
      while (c.moveToNext()) {
        String number = c.getString(1);
        String key = keyFor(number);
        Missed missed = result.get(key);
        if (missed == null) {
          missed = new Missed(number);
          result.put(key, missed);
        }
        missed.ids.add(c.getString(0));
      }
      return result;
    } catch (RuntimeException e) {
      return null; // READ_CALL_LOG not granted.
    }
  }

  /**
   * The same text for the same number in national and international format:
   * its last nine digits. "" for hidden numbers.
   */
  static String keyFor(String number) {
    // Old call logs use -1, -2 and -3 for unknown, private and payphone.
    if (number == null || number.isEmpty() || number.startsWith("-")) return "";
    String digits = CallScreening.digits(number);
    if (digits.isEmpty()) return number;
    return digits.length() > 9 ? digits.substring(digits.length() - 9) : digits;
  }

  private static List<String> activeTags(NotificationManager nm) {
    List<String> tags = new ArrayList<>();
    for (StatusBarNotification n : nm.getActiveNotifications()) {
      String tag = n.getTag();
      if (n.getId() == NOTIFICATION_ID && tag != null && tag.startsWith(TAG_PREFIX)) tags.add(tag);
    }
    return tags;
  }

  /**
   * Shows the missed calls of {@code number}. {@code total} is Telecom's
   * count over all numbers; 0 clears every notification.
   */
  static void show(Context context, int total, String number) {
    if (total <= 0) {
      cancel(context);
      return;
    }
    if (!isEnabled(context)) return;
    NotificationManager nm = context.getSystemService(NotificationManager.class);
    if (nm == null) return;
    if (Build.VERSION.SDK_INT >= 26) {
      nm.createNotificationChannel(
          new NotificationChannel(CHANNEL, "Missed calls", NotificationManager.IMPORTANCE_DEFAULT));
    }
    String key = keyFor(number);
    Map<String, Missed> missed = newMissedCalls(context);
    int count = total;
    if (missed != null) {
      Missed own = missed.get(key);
      // The call may not be in the log yet on some phones.
      count = own == null ? 1 : own.ids.size();
    }

    String caller = label(context, number);
    String target = key.isEmpty() ? "" : number;
    Notification.Builder b =
        builder(context)
            .setContentTitle(caller)
            .setContentText(count == 1 ? "Missed call" : count + " missed calls")
            .setNumber(count)
            .setContentIntent(openIntent(context, key, target))
            .setDeleteIntent(
                receiverIntent(context, CallActionReceiver.ACTION_MISSED_SEEN, key, target));
    if (!key.isEmpty()) {
      b.addAction(
          new Notification.Action.Builder(
                  R.drawable.telephony_kit_ic_call,
                  "Call back",
                  receiverIntent(context, CallActionReceiver.ACTION_CALL_BACK, key, target))
              .build());
    }
    post(nm, TAG_PREFIX + key, b.build());
    if (missed != null) updateSummary(context, nm, missed, TAG_PREFIX + key, null);
  }

  /**
   * The header Android shows above the numbers when there are several. Counts
   * only the numbers on screen. The system adds and removes notifications a
   * moment later, so the one just {@code posted} or {@code removed} is named.
   */
  private static void updateSummary(
      Context context,
      NotificationManager nm,
      Map<String, Missed> missed,
      String posted,
      String removed) {
    List<String> tags = activeTags(nm);
    tags.remove(removed);
    if (posted != null) tags.add(posted);
    if (tags.isEmpty()) {
      nm.cancel(NOTIFICATION_ID);
      return;
    }
    int total = 0;
    int lines = 0;
    Notification.InboxStyle style = new Notification.InboxStyle();
    for (Map.Entry<String, Missed> entry : missed.entrySet()) {
      if (!tags.contains(TAG_PREFIX + entry.getKey())) continue;
      Missed m = entry.getValue();
      total += m.ids.size();
      if (lines++ >= MAX_LINES) continue;
      String name = label(context, m.number);
      style.addLine(m.ids.size() == 1 ? name : name + " (" + m.ids.size() + ")");
    }
    String title = total <= 1 ? "Missed call" : total + " missed calls";
    Notification.Builder b =
        builder(context)
            .setContentTitle(title)
            .setStyle(style.setBigContentTitle(title))
            .setGroupSummary(true)
            .setContentIntent(openIntent(context, "all", null))
            .setDeleteIntent(
                receiverIntent(context, CallActionReceiver.ACTION_MISSED_SEEN, "all", null));
    // Only the number that called makes a sound.
    if (Build.VERSION.SDK_INT >= 26) {
      b.setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN);
    }
    post(nm, null, b.build());
  }

  @SuppressWarnings("deprecation")
  private static Notification.Builder builder(Context context) {
    Notification.Builder b =
        Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(context, CHANNEL)
            : new Notification.Builder(context);
    NotificationIcons.apply(
        context,
        b,
        R.drawable.telephony_kit_ic_call_missed,
        R.color.telephony_kit_call_missed);
    return b.setCategory(Notification.CATEGORY_MISSED_CALL).setAutoCancel(true).setGroup(GROUP);
  }

  private static void post(NotificationManager nm, String tag, Notification notification) {
    try {
      nm.notify(tag, NOTIFICATION_ID, notification);
    } catch (RuntimeException ignored) {
      // POST_NOTIFICATIONS not granted.
    }
  }

  private static PendingIntent receiverIntent(
      Context context, String action, String key, String number) {
    Intent intent = new Intent(context, CallActionReceiver.class);
    intent.setAction(action);
    // The data only keeps the pending intents of different numbers apart.
    intent.setData(Uri.fromParts("missed", key, null));
    intent.putExtra(CallActionReceiver.EXTRA_NUMBER, number);
    return PendingIntent.getBroadcast(
        context, 10, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
  }

  private static PendingIntent openIntent(Context context, String key, String number) {
    Intent intent = new Intent(context, CallActionActivity.class);
    intent.setAction(CallActionActivity.ACTION_OPEN_MISSED);
    intent.setData(Uri.fromParts("missed", key, null));
    intent.putExtra(CallActionReceiver.EXTRA_NUMBER, number);
    intent.addFlags(
        Intent.FLAG_ACTIVITY_NEW_TASK
            | Intent.FLAG_ACTIVITY_NO_ANIMATION
            | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
    return PendingIntent.getActivity(
        context, 11, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
  }

  private static String label(Context context, String number) {
    return keyFor(number).isEmpty() ? "Unknown caller" : callerName(context, number);
  }

  /** The contact name for the number, else the number, else "". */
  static String callerName(Context context, String number) {
    if (number == null || number.isEmpty()) return "";
    if (context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS)
        != PackageManager.PERMISSION_GRANTED) {
      return number;
    }
    Uri uri =
        Uri.withAppendedPath(
            Uri.parse("content://com.android.contacts/phone_lookup"), Uri.encode(number));
    try (Cursor c =
        context.getContentResolver().query(uri, new String[] {"display_name"}, null, null, null)) {
      if (c != null && c.moveToFirst()) {
        String name = c.getString(0);
        if (name != null && !name.isEmpty()) return name;
      }
    } catch (RuntimeException ignored) {
      // Fall back to the number.
    }
    return number;
  }
}
