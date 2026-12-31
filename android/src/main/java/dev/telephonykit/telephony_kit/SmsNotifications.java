package dev.telephonykit.telephony_kit;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

/**
 * New message notifications. Android shows none while the app is the default
 * SMS app, so {@link TelephonyKitSmsDeliverReceiver} shows them here, one per
 * sender. Tapping one opens the app; {@link SmsIntents#takeRequest} then
 * returns the sender.
 */
public final class SmsNotifications {
  private SmsNotifications() {}

  static final String CHANNEL = "telephony_kit_messages";
  /** Channels cannot change their sound later, so silent messages have their own. */
  static final String CHANNEL_SILENT = "telephony_kit_messages_silent";
  private static final String PREFS = "telephony_kit_sms";
  private static final String KEY_ENABLED = "notifications";
  private static final String KEY_SOUND = "notification_sound";
  private static final int MMS_ID = 0x7e20;

  // Labels, replaceable with setLabels for other languages.
  private static String labelCopyCode = "Copy code";
  private static String labelCodeCopied = "Code copied";
  private static String labelMms = "Multimedia message";

  /**
   * Replaces the labels of the "Copy code" button, of the message shown
   * after copying and of an MMS without text, for example with
   * translations. Not saved.
   */
  public static void setLabels(String copyCode, String codeCopied, String mms) {
    if (mms != null && !mms.isEmpty()) labelMms = mms;
    if (copyCode != null && !copyCode.isEmpty()) labelCopyCode = copyCode;
    if (codeCopied != null && !codeCopied.isEmpty()) labelCodeCopied = codeCopied;
  }

  static String codeCopiedLabel() {
    return labelCodeCopied;
  }

  /**
   * The one-time code (OTP) in a message, digits only, or an empty string.
   * New message notifications offer a "Copy code" button when there is one.
   */
  public static String findOneTimeCode(String body) {
    return OneTimeCodes.find(body);
  }

  private static SharedPreferences prefs(Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
  }

  /** Whether the package shows new message notifications (default true). */
  public static boolean isEnabled(Context context) {
    return prefs(context).getBoolean(KEY_ENABLED, true);
  }

  /** Turns new message notifications on or off. */
  public static void setEnabled(Context context, boolean enabled) {
    prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
  }

  /** Whether new message notifications make a sound (default true). */
  public static boolean isSoundEnabled(Context context) {
    return prefs(context).getBoolean(KEY_SOUND, true);
  }

  /** Turns the sound on or off. Without it they still show. */
  public static void setSoundEnabled(Context context, boolean enabled) {
    prefs(context).edit().putBoolean(KEY_SOUND, enabled).apply();
  }

  /** Removes the notification for messages from {@code address}. */
  public static void cancel(Context context, String address) {
    NotificationManager nm = context.getSystemService(NotificationManager.class);
    if (nm != null) nm.cancel(idFor(address));
  }

  /** Removes every message notification. */
  public static void cancelAll(Context context) {
    NotificationManager nm = context.getSystemService(NotificationManager.class);
    if (nm == null) return;
    if (Build.VERSION.SDK_INT >= 23) {
      for (android.service.notification.StatusBarNotification n : nm.getActiveNotifications()) {
        if (n.getNotification() != null
            && (CHANNEL.equals(channelOf(n.getNotification()))
                || CHANNEL_SILENT.equals(channelOf(n.getNotification())))) {
          nm.cancel(n.getId());
        }
      }
    }
    nm.cancel(MMS_ID);
  }

  private static String channelOf(Notification n) {
    return Build.VERSION.SDK_INT >= 26 ? n.getChannelId() : CHANNEL;
  }

  static int idFor(String address) {
    return 0x7e300000 | ((address == null ? 0 : address.hashCode()) & 0xfffff);
  }

  static void show(Context context, String address, String body) {
    show(context, address, body, false);
  }

  private static void show(Context context, String address, String body, boolean mms) {
    String name = MissedCallNotifications.callerName(context, address);
    post(context, idFor(address), name.isEmpty() ? address : name, body, address,
        OneTimeCodes.find(body), mms);
  }

  /** Shows a new MMS. {@code text} is empty if it has none or is not downloaded. */
  static void showMms(Context context, String address, String text) {
    String body = text.isEmpty() ? labelMms : text;
    if (address.isEmpty()) {
      post(context, MMS_ID, labelMms, body, "", "", true);
    } else {
      show(context, address, body, true);
    }
  }

  @SuppressWarnings("deprecation")
  private static void post(
      Context context,
      int id,
      String title,
      String text,
      String address,
      String code,
      boolean mms) {
    if (!isEnabled(context)) return;
    NotificationManager nm = context.getSystemService(NotificationManager.class);
    if (nm == null) return;
    boolean sound = isSoundEnabled(context);
    if (Build.VERSION.SDK_INT >= 26) {
      nm.createNotificationChannel(channel(sound));
    }
    Notification.Builder b =
        Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(context, sound ? CHANNEL : CHANNEL_SILENT)
            : new Notification.Builder(context).setPriority(Notification.PRIORITY_HIGH);
    if (!code.isEmpty()) {
      NotificationIcons.apply(
          context, b, R.drawable.telephony_kit_ic_message_code, R.color.telephony_kit_message_code);
    } else if (mms) {
      NotificationIcons.apply(
          context,
          b,
          R.drawable.telephony_kit_ic_message_media,
          R.color.telephony_kit_message_media);
    } else {
      NotificationIcons.apply(
          context, b, R.drawable.telephony_kit_ic_message, R.color.telephony_kit_message);
    }
    b.setContentTitle(title)
        .setContentText(text)
        .setStyle(new Notification.BigTextStyle().bigText(text))
        .setCategory(Notification.CATEGORY_MESSAGE)
        .setAutoCancel(true)
        .setContentIntent(openIntent(context, id, address));
    if (!code.isEmpty()) {
      b.addAction(
          new Notification.Action.Builder(
                  R.drawable.telephony_kit_ic_copy,
                  labelCopyCode + " " + code,
                  copyIntent(context, id, code))
              .build());
    }
    if (Build.VERSION.SDK_INT < 26) {
      b.setDefaults(
          sound
              ? Notification.DEFAULT_ALL
              : Notification.DEFAULT_LIGHTS);
    }
    try {
      nm.notify(id, b.build());
    } catch (RuntimeException ignored) {
      // POST_NOTIFICATIONS not granted.
    }
  }

  @android.annotation.TargetApi(26)
  private static NotificationChannel channel(boolean sound) {
    if (sound) {
      return new NotificationChannel(CHANNEL, "Messages", NotificationManager.IMPORTANCE_HIGH);
    }
    NotificationChannel silent =
        new NotificationChannel(
            CHANNEL_SILENT, "Messages without sound", NotificationManager.IMPORTANCE_HIGH);
    silent.setSound(null, null);
    return silent;
  }

  /** Copies {@code code} through {@link CallActionReceiver}, without opening the app. */
  private static PendingIntent copyIntent(Context context, int id, String code) {
    Intent intent = new Intent(context, CallActionReceiver.class);
    intent.setAction(CallActionReceiver.ACTION_COPY_CODE);
    intent.putExtra(CallActionReceiver.EXTRA_CODE, code);
    return PendingIntent.getBroadcast(
        context, id, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
  }

  private static PendingIntent openIntent(Context context, int id, String address) {
    Intent intent = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
    if (intent == null) intent = new Intent();
    intent.setAction(SmsIntents.ACTION_OPEN);
    intent.putExtra(SmsIntents.EXTRA_ADDRESS, address);
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    return PendingIntent.getActivity(
        context, id, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
  }
}
