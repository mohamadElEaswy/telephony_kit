package dev.telephonykit.telephony_kit;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Receives MMS announcements while the app is the default SMS app ({@code
 * WAP_PUSH_DELIVER}), then downloads the message, stores it and shows a
 * notification. Declared by the app, protected by {@code BROADCAST_WAP_PUSH}.
 */
public final class TelephonyKitMmsReceiver extends BroadcastReceiver {
  @Override
  public void onReceive(Context context, Intent intent) {
    if (!"android.provider.Telephony.WAP_PUSH_DELIVER".equals(intent.getAction())) return;
    MmsHelper.onNotification(
        context.getApplicationContext(),
        intent.getByteArrayExtra("data"),
        TelephonyKitSmsDeliverReceiver.subscriptionId(intent));
  }
}
