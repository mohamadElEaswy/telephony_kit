package dev.telephonykit.telephony_kit;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Telephony;
import android.telephony.SmsManager;
import java.io.IOException;

/**
 * Gets the result of sending or downloading an MMS from Android, also when
 * the app was closed meanwhile. Not exported.
 */
public final class MmsResultReceiver extends BroadcastReceiver {
  static final String ACTION_SENT = "dev.telephonykit.telephony_kit.MMS_SENT";
  static final String ACTION_DOWNLOADED = "dev.telephonykit.telephony_kit.MMS_DOWNLOADED";
  static final String ACTION_REPLIED = "dev.telephonykit.telephony_kit.MMS_REPLIED";
  static final String EXTRA_TOKEN = "token";
  static final String EXTRA_FILE = "file";
  static final String EXTRA_MESSAGE = "message";
  static final String EXTRA_SUBSCRIPTION = "subscription_id";
  static final String EXTRA_BY_HAND = "by_hand";

  @Override
  public void onReceive(Context context, Intent intent) {
    String action = intent.getAction();
    String fileText = intent.getStringExtra(EXTRA_FILE);
    if (action == null || fileText == null) return;
    Uri file = Uri.parse(fileText);
    String messageText = intent.getStringExtra(EXTRA_MESSAGE);
    Uri message = messageText == null || messageText.isEmpty() ? null : Uri.parse(messageText);
    int token = intent.getIntExtra(EXTRA_TOKEN, 0);
    int code = getResultCode();
    boolean ok = code == Activity.RESULT_OK;
    try {
      if (ACTION_SENT.equals(action)) {
        onSent(context, message, token, code, ok && accepted(intent));
      } else if (ACTION_DOWNLOADED.equals(action) && message != null) {
        onDownloaded(context, intent, message, file, token, code);
      }
    } finally {
      MmsFileProvider.remove(context, file);
    }
  }

  /** The carrier can answer "refused" although the upload worked. */
  private static boolean accepted(Intent intent) {
    MmsPdu answer = MmsPdu.parse(intent.getByteArrayExtra(SmsManager.EXTRA_MMS_DATA), 0);
    return answer == null
        || answer.type != MmsPdu.SEND_CONF
        || answer.status == 0
        || answer.status == MmsPdu.STATUS_OK;
  }

  private static void onSent(Context context, Uri message, int token, int code, boolean ok) {
    MmsStore.move(
        context,
        message,
        ok ? Telephony.Mms.MESSAGE_BOX_SENT : Telephony.Mms.MESSAGE_BOX_FAILED);
    if (ok) MmsHelper.finish(token, true, 0, "");
    // Android said OK but the carrier refused: report it as error 4.
    else {
      int error = code == Activity.RESULT_OK ? 4 : code;
      MmsHelper.finish(token, false, error, MmsHelper.reason(error));
    }
  }

  private static void onDownloaded(
      Context context, Intent intent, Uri message, Uri file, int token, int code) {
    int subId = intent.getIntExtra(EXTRA_SUBSCRIPTION, -1);
    boolean byHand = intent.getBooleanExtra(EXTRA_BY_HAND, false);
    Uri stored = null;
    if (code == Activity.RESULT_OK) {
      try {
        stored =
            MmsHelper.onDownloaded(
                context, message, MmsFileProvider.read(context, file), subId, byHand);
      } catch (IOException ignored) {
        // Reported below.
      }
    }
    if (stored != null) {
      MmsHelper.finish(token, true, 0, stored.getLastPathSegment());
      return;
    }
    MmsHelper.onDownloadFailed(context, message, byHand);
    int error = code == Activity.RESULT_OK ? 4 : code;
    MmsHelper.finish(token, false, error, MmsHelper.reason(error));
  }
}
