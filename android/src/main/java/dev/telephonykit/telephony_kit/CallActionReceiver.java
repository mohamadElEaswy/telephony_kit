package dev.telephonykit.telephony_kit;

import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.PersistableBundle;
import android.telecom.TelecomManager;
import android.widget.Toast;

/** Handles the buttons on call, missed call and new message notifications. */
public class CallActionReceiver extends BroadcastReceiver {
  static final String ACTION_ANSWER = "dev.telephonykit.telephony_kit.ANSWER";
  static final String ACTION_DECLINE = "dev.telephonykit.telephony_kit.DECLINE";
  static final String ACTION_HANG_UP = "dev.telephonykit.telephony_kit.HANG_UP";
  static final String ACTION_CALL_BACK = "dev.telephonykit.telephony_kit.CALL_BACK";
  static final String ACTION_MISSED_SEEN = "dev.telephonykit.telephony_kit.MISSED_SEEN";
  static final String EXTRA_CALL_ID = "callId";
  static final String ACTION_COPY_CODE = "dev.telephonykit.telephony_kit.COPY_CODE";
  static final String EXTRA_NUMBER = "number";
  static final String EXTRA_CODE = "code";

  @Override
  public void onReceive(Context context, Intent intent) {
    String action = intent.getAction();
    if (ACTION_CALL_BACK.equals(action)) {
      callBack(context, intent.getStringExtra(EXTRA_NUMBER));
      return;
    }
    if (ACTION_MISSED_SEEN.equals(action)) {
      MissedCallNotifications.markSeen(context, intent.getStringExtra(EXTRA_NUMBER));
      return;
    }
    if (ACTION_COPY_CODE.equals(action)) {
      copyCode(context, intent.getStringExtra(EXTRA_CODE));
      return;
    }
    String id = intent.getStringExtra(EXTRA_CALL_ID);
    if (id == null || action == null) return;
    switch (action) {
      case ACTION_ANSWER:
        CallManager.answer(id);
        CallManager.openApp(context);
        break;
      case ACTION_DECLINE:
        CallManager.reject(id);
        break;
      case ACTION_HANG_UP:
        CallManager.disconnect(id);
        break;
      default:
        break;
    }
  }

  /**
   * Puts a one-time code on the clipboard, marked sensitive so Android 13+
   * hides it in the clipboard preview. Android 13+ confirms the copy itself;
   * older versions get a toast.
   */
  private static void copyCode(Context context, String code) {
    if (code == null || code.isEmpty()) return;
    ClipboardManager clipboard = context.getSystemService(ClipboardManager.class);
    if (clipboard == null) return;
    ClipData clip = ClipData.newPlainText("Code", code);
    PersistableBundle extras = new PersistableBundle();
    // ClipDescription.EXTRA_IS_SENSITIVE (Android 13); ignored before.
    extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
    clip.getDescription().setExtras(extras);
    try {
      clipboard.setPrimaryClip(clip);
    } catch (RuntimeException ignored) {
      return;
    }
    if (Build.VERSION.SDK_INT < 33) {
      Toast.makeText(context, SmsNotifications.codeCopiedLabel() + ": " + code, Toast.LENGTH_SHORT)
          .show();
    }
  }

  /** Calls the number back, or opens the dialer without CALL_PHONE. */
  private static void callBack(Context context, String number) {
    MissedCallNotifications.markSeen(context, number);
    if (number == null || number.isEmpty()) return;
    Uri uri = Uri.fromParts("tel", number, null);
    if (context.checkSelfPermission(android.Manifest.permission.CALL_PHONE)
        == PackageManager.PERMISSION_GRANTED) {
      TelecomManager telecom = context.getSystemService(TelecomManager.class);
      if (telecom != null) {
        try {
          telecom.placeCall(uri, null);
          return;
        } catch (RuntimeException ignored) {
          // Fall back to the dialer.
        }
      }
    }
    Intent dial = new Intent(Intent.ACTION_DIAL, uri);
    dial.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    try {
      context.startActivity(dial);
    } catch (RuntimeException ignored) {
      // Background activity start blocked.
    }
  }
}
