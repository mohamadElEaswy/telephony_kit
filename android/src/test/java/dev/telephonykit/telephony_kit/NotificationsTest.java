package dev.telephonykit.telephony_kit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowNotificationManager;

@RunWith(RobolectricTestRunner.class)
public class NotificationsTest {
  private Context context;
  private ShadowNotificationManager shown;

  @Before
  public void setUp() {
    context = RuntimeEnvironment.getApplication();
    shown = shadowOf(context.getSystemService(NotificationManager.class));
  }

  @Test
  public void showsOneNotificationPerSender() {
    SmsNotifications.show(context, "111", "Hello");
    SmsNotifications.show(context, "111", "Are you there?");
    SmsNotifications.show(context, "222", "Hi");
    assertEquals(2, shown.size());

    Notification first = shown.getNotification(SmsNotifications.idFor("111"));
    assertEquals("Are you there?", first.extras.getString(Notification.EXTRA_TEXT));

    SmsNotifications.cancel(context, "111");
    assertNull(shown.getNotification(SmsNotifications.idFor("111")));
    assertEquals(1, shown.size());
  }

  @Test
  public void offersToCopyACode() {
    SmsNotifications.show(context, "Bank", "Your code is 482913");
    Notification n = shown.getNotification(SmsNotifications.idFor("Bank"));
    assertNotNull(n.actions);
    assertEquals(1, n.actions.length);
    assertTrue(n.actions[0].title.toString().contains("482913"));
  }

  @Test
  public void copiesTheCode() {
    Intent intent =
        new Intent(CallActionReceiver.ACTION_COPY_CODE)
            .putExtra(CallActionReceiver.EXTRA_CODE, "482913");
    new CallActionReceiver().onReceive(context, intent);
    ClipboardManager clipboard = context.getSystemService(ClipboardManager.class);
    assertEquals("482913", clipboard.getPrimaryClip().getItemAt(0).getText().toString());
  }

  @Test
  public void showsNothingWhenTurnedOff() {
    SmsNotifications.setEnabled(context, false);
    SmsNotifications.show(context, "111", "Hello");
    assertEquals(0, shown.size());

    MissedCallNotifications.setEnabled(context, false);
    MissedCallNotifications.show(context, 2, "111");
    assertEquals(0, shown.size());
  }

  @Test
  public void clearsMissedCallsWhenTheCountIsZero() {
    MissedCallNotifications.show(context, 2, "111");
    assertEquals(1, shown.size());
    MissedCallNotifications.show(context, 0, null);
    assertEquals(0, shown.size());
  }
}
