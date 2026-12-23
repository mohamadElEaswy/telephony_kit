package dev.telephonykit.telephony_kit;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Telephony;
import android.telephony.SmsManager;
import android.telephony.TelephonyManager;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Sends and downloads MMS through Android's {@link SmsManager}. Android
 * connects to the carrier; this class hands it the message file and stores
 * the result. {@link MmsResultReceiver} gets the outcome.
 */
public final class MmsHelper {
  private MmsHelper() {}

  private static final String PREFS = "telephony_kit_sms";
  private static final String KEY_AUTO_DOWNLOAD = "mms_auto_download";
  private static final int DEFAULT_MAX_SIZE = 300 * 1024;

  private static final AtomicInteger counter =
      new AtomicInteger((int) (System.currentTimeMillis() & 0xffffff));
  private static final Map<Integer, ResultListener> listeners = new HashMap<>();

  private static SharedPreferences prefs(Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
  }

  /** Whether new MMS are downloaded as they arrive (default true). */
  public static boolean isAutoDownload(Context context) {
    return prefs(context).getBoolean(KEY_AUTO_DOWNLOAD, true);
  }

  public static void setAutoDownload(Context context, boolean enabled) {
    prefs(context).edit().putBoolean(KEY_AUTO_DOWNLOAD, enabled).apply();
  }

  /** The largest message in bytes that the carrier accepts. */
  public static int getMaxMessageSize(Context context, int subscriptionId) {
    try {
      SmsManager sms = manager(context, subscriptionId);
      Bundle config = sms == null ? null : sms.getCarrierConfigValues();
      int size = config == null ? 0 : config.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE, 0);
      return size > 0 ? size : DEFAULT_MAX_SIZE;
    } catch (RuntimeException e) {
      return DEFAULT_MAX_SIZE;
    }
  }

  /**
   * Sends an encoded MMS. Needs SEND_SMS. As the default SMS app, the
   * message is also stored: in the outbox while sending, then as sent or
   * failed. Android stores it for other apps.
   */
  public static void send(
      Context context, byte[] pdu, int subscriptionId, ResultListener listener) {
    Context app = context.getApplicationContext();
    Uri stored = null;
    if (SmsStore.isDefaultSmsApp(app)) {
      MmsPdu parsed = MmsPdu.parse(pdu, System.currentTimeMillis() / 1000);
      if (parsed == null) {
        listener.onFailure(-1, "The message is not valid");
        return;
      }
      stored = MmsStore.save(app, parsed, Telephony.Mms.MESSAGE_BOX_OUTBOX, subscriptionId);
    }
    int token = register(listener);
    Uri file = null;
    try {
      SmsManager sms = manager(app, subscriptionId);
      if (sms == null) throw new IllegalStateException("MMS is not available");
      file = MmsFileProvider.create(app, pdu);
      grant(app, file, Intent.FLAG_GRANT_READ_URI_PERMISSION);
      sms.sendMultimediaMessage(
          app,
          file,
          null,
          null,
          result(app, MmsResultReceiver.ACTION_SENT, token, file, stored, subscriptionId, false));
    } catch (IOException | RuntimeException e) {
      MmsFileProvider.remove(app, file);
      MmsStore.move(app, stored, Telephony.Mms.MESSAGE_BOX_FAILED);
      finish(token, false, -1, describe(e, "SEND_SMS"));
    }
  }

  /** Downloads a stored message that was not downloaded yet, by row id. */
  public static void download(Context context, String messageId, ResultListener listener) {
    Context app = context.getApplicationContext();
    if (!SmsStore.isDefaultSmsApp(app)) {
      listener.onFailure(-1, "Only the default SMS app can download MMS");
      return;
    }
    Uri message = Uri.withAppendedPath(Telephony.Mms.CONTENT_URI, messageId);
    String location = null;
    int subId = -1;
    try (Cursor c =
        app.getContentResolver()
            .query(
                message,
                new String[] {Telephony.Mms.CONTENT_LOCATION, Telephony.Mms.SUBSCRIPTION_ID},
                "m_type = 130",
                null,
                null)) {
      if (c != null && c.moveToFirst()) {
        location = c.getString(0);
        subId = c.isNull(1) ? -1 : c.getInt(1);
      }
    } catch (RuntimeException e) {
      listener.onFailure(-1, String.valueOf(e.getMessage()));
      return;
    }
    if (location == null || location.isEmpty()) {
      listener.onFailure(-1, "There is nothing to download for this message");
      return;
    }
    download(app, message, location, subId, true, register(listener));
  }

  /** A new MMS was announced by the carrier. */
  static void onNotification(Context context, byte[] data, int subId) {
    MmsPdu pdu = MmsPdu.parse(data, System.currentTimeMillis() / 1000);
    if (pdu == null || pdu.type != MmsPdu.NOTIFICATION_IND || pdu.contentLocation.isEmpty()) {
      return; // A delivery or read report.
    }
    if (MmsStore.find(context, pdu.contentLocation, MmsPdu.RETRIEVE_CONF) != null) {
      // The carrier missed our reply and announced the message again.
      reply(context, MmsPdu.notifyResponse(pdu.transactionId, MmsPdu.RETRIEVED), subId);
      return;
    }
    Uri stored = MmsStore.find(context, pdu.contentLocation, MmsPdu.NOTIFICATION_IND);
    if (stored == null) {
      stored = MmsStore.save(context, pdu, Telephony.Mms.MESSAGE_BOX_INBOX, subId);
    }
    if (stored != null && isAutoDownload(context) && !isRoaming(context, subId)) {
      download(context, stored, pdu.contentLocation, subId, false, 0);
      return;
    }
    if (stored != null) {
      reply(context, MmsPdu.notifyResponse(pdu.transactionId, MmsPdu.DEFERRED), subId);
    }
    SmsNotifications.showMms(context, pdu.from, "");
  }

  private static void download(
      Context app, Uri message, String location, int subId, boolean byHand, int token) {
    Uri file = null;
    try {
      SmsManager sms = manager(app, subId);
      if (sms == null) throw new IllegalStateException("MMS is not available");
      file = MmsFileProvider.create(app, null);
      grant(app, file, Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
      sms.downloadMultimediaMessage(
          app,
          location,
          file,
          null,
          result(app, MmsResultReceiver.ACTION_DOWNLOADED, token, file, message, subId, byHand));
    } catch (IOException | RuntimeException e) {
      MmsFileProvider.remove(app, file);
      onDownloadFailed(app, message, byHand);
      finish(token, false, -1, describe(e, "RECEIVE_MMS"));
    }
  }

  /** The message stays in the inbox, marked as not downloaded. */
  static void onDownloadFailed(Context context, Uri message, boolean byHand) {
    if (byHand) return;
    String[] info = notificationInfo(context, message);
    SmsNotifications.showMms(context, info[2], "");
  }

  /** Replaces the announcement with the downloaded message. Returns its uri or null. */
  static Uri onDownloaded(Context context, Uri announcement, byte[] data, int subId, boolean byHand) {
    MmsPdu pdu = MmsPdu.parse(data, System.currentTimeMillis() / 1000);
    if (pdu == null || pdu.type != MmsPdu.RETRIEVE_CONF) return null;
    // Statuses from 0xC0 up are errors, for example an expired message.
    if (pdu.status >= 0xC0) return null;
    String[] info = notificationInfo(context, announcement);
    String downloadTransaction = pdu.transactionId;
    pdu.contentLocation = info[0];
    if (pdu.from.isEmpty()) pdu.from = info[2];
    Uri stored = MmsStore.save(context, pdu, Telephony.Mms.MESSAGE_BOX_INBOX, subId);
    if (stored == null) return null;
    MmsStore.delete(context, announcement);
    if (byHand) {
      if (!downloadTransaction.isEmpty()) {
        reply(context, MmsPdu.acknowledge(downloadTransaction), subId);
      }
    } else {
      if (!info[1].isEmpty()) {
        reply(context, MmsPdu.notifyResponse(info[1], MmsPdu.RETRIEVED), subId);
      }
      String text = pdu.text();
      SmsNotifications.showMms(context, pdu.from, text.isEmpty() ? pdu.subject : text);
    }
    return stored;
  }

  /** {@code [download address, transaction id, sender]} of an announcement. */
  private static String[] notificationInfo(Context context, Uri message) {
    String[] info = {"", "", ""};
    try (Cursor c =
        context
            .getContentResolver()
            .query(message, new String[] {"ct_l", "tr_id"}, null, null, null)) {
      if (c != null && c.moveToFirst()) {
        if (c.getString(0) != null) info[0] = c.getString(0);
        if (c.getString(1) != null) info[1] = c.getString(1);
      }
    } catch (RuntimeException ignored) {
      // Deleted meanwhile.
    }
    try (Cursor c =
        context
            .getContentResolver()
            .query(
                Uri.withAppendedPath(message, "addr"),
                new String[] {"address"},
                "type = 137",
                null,
                null)) {
      if (c != null && c.moveToFirst() && c.getString(0) != null) info[2] = c.getString(0);
    } catch (RuntimeException ignored) {
      // Deleted meanwhile.
    }
    return info;
  }

  /** Sends a short reply to the carrier. Failure only means it asks again. */
  private static void reply(Context context, byte[] pdu, int subId) {
    Uri file = null;
    try {
      SmsManager sms = manager(context, subId);
      if (sms == null) return;
      file = MmsFileProvider.create(context, pdu);
      grant(context, file, Intent.FLAG_GRANT_READ_URI_PERMISSION);
      sms.sendMultimediaMessage(
          context,
          file,
          null,
          null,
          result(context, MmsResultReceiver.ACTION_REPLIED, 0, file, null, subId, false));
    } catch (IOException | RuntimeException e) {
      MmsFileProvider.remove(context, file);
    }
  }

  private static PendingIntent result(
      Context context, String action, int token, Uri file, Uri message, int subId, boolean byHand) {
    Intent intent = new Intent(context, MmsResultReceiver.class);
    intent.setAction(action);
    intent.putExtra(MmsResultReceiver.EXTRA_TOKEN, token);
    intent.putExtra(MmsResultReceiver.EXTRA_FILE, file.toString());
    intent.putExtra(MmsResultReceiver.EXTRA_MESSAGE, message == null ? "" : message.toString());
    intent.putExtra(MmsResultReceiver.EXTRA_SUBSCRIPTION, subId);
    intent.putExtra(MmsResultReceiver.EXTRA_BY_HAND, byHand);
    int flags = PendingIntent.FLAG_ONE_SHOT;
    // Mutable: Android adds the carrier's answer to the intent.
    if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
    return PendingIntent.getBroadcast(context, counter.incrementAndGet(), intent, flags);
  }

  private static int register(ResultListener listener) {
    int token = counter.incrementAndGet();
    synchronized (listeners) {
      listeners.put(token, listener);
    }
    return token;
  }

  /** Reports to the Dart caller, if it is still there. */
  static void finish(int token, boolean success, int code, String message) {
    ResultListener listener;
    synchronized (listeners) {
      listener = listeners.remove(token);
    }
    if (listener == null) return;
    if (success) listener.onSuccess(message);
    else listener.onFailure(code, message);
  }

  /** A readable reason for a {@code SmsManager.MMS_ERROR_*} code. */
  static String reason(int code) {
    switch (code) {
      case 2:
        return "The carrier's MMS settings (APN) are missing";
      case 3:
        return "Could not connect to the carrier's MMS network";
      case 4:
        return "The carrier refused the request";
      case 5:
        return "The message file could not be read or written";
      case 7:
        return "The carrier's MMS configuration is not valid";
      case 8:
        return "There is no mobile data network";
      case 9:
      case 10:
        return "The SIM is not active";
      case 11:
        return "Mobile data is turned off";
      case 12:
        return "The carrier does not allow MMS on this SIM";
      default:
        return "MMS failed";
    }
  }

  private static String describe(Exception e, String permission) {
    if (e instanceof SecurityException) return permission + " permission is missing";
    return e.getMessage() == null ? e.toString() : e.getMessage();
  }

  private static void grant(Context context, Uri file, int flag) {
    try {
      // Android grants this itself; some devices do not.
      context.grantUriPermission("com.android.phone", file, flag);
    } catch (RuntimeException ignored) {
      // No such package on this device.
    }
  }

  private static boolean isRoaming(Context context, int subId) {
    TelephonyManager tm = context.getSystemService(TelephonyManager.class);
    if (tm == null) return false;
    if (subId >= 0) tm = tm.createForSubscriptionId(subId);
    return tm != null && tm.isNetworkRoaming();
  }

  @SuppressWarnings("deprecation")
  private static SmsManager manager(Context context, int subId) {
    if (Build.VERSION.SDK_INT >= 31) {
      SmsManager sms = context.getSystemService(SmsManager.class);
      return sms != null && subId >= 0 ? sms.createForSubscriptionId(subId) : sms;
    }
    return subId >= 0
        ? SmsManager.getSmsManagerForSubscriptionId(subId)
        : SmsManager.getDefault();
  }
}
