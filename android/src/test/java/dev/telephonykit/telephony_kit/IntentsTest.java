package dev.telephonykit.telephony_kit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;

/** Dial and SMS intents that open the app. */
@RunWith(RobolectricTestRunner.class)
public class IntentsTest {
  private static Activity open(String action, String uri) {
    return Robolectric.buildActivity(Activity.class, new Intent(action, Uri.parse(uri))).get();
  }

  @Test
  public void readsADialNumberOnce() {
    Activity activity = open(Intent.ACTION_DIAL, "tel:%2B201001234567");
    assertEquals("+201001234567", DialIntents.takeNumber(activity));
    assertEquals("", DialIntents.takeNumber(activity));
  }

  @Test
  public void ignoresOtherIntents() {
    assertEquals("", DialIntents.takeNumber(open(Intent.ACTION_VIEW, "https://example.com")));
    assertNull(SmsIntents.takeRequest(open(Intent.ACTION_VIEW, "https://example.com")));
    assertEquals("", DialIntents.takeNumber(null));
    assertNull(SmsIntents.takeRequest(null));
  }

  @Test
  public void readsAnSmsLinkOnce() {
    Activity activity = open(Intent.ACTION_SENDTO, "smsto:111,222?body=Hi%20there");
    assertArrayEquals(
        new String[] {"111;222", "Hi there", "0"}, SmsIntents.takeRequest(activity));
    assertNull(SmsIntents.takeRequest(activity));
  }

  @Test
  public void prefersTheBodyExtra() {
    Activity activity = open(Intent.ACTION_SENDTO, "sms:111");
    activity.getIntent().putExtra("sms_body", "From extra");
    assertArrayEquals(new String[] {"111", "From extra", "0"}, SmsIntents.takeRequest(activity));
  }

  @Test
  public void readsANotificationTap() {
    Activity activity =
        Robolectric.buildActivity(
                Activity.class,
                new Intent(SmsIntents.ACTION_OPEN).putExtra(SmsIntents.EXTRA_ADDRESS, "+2010"))
            .get();
    assertArrayEquals(new String[] {"+2010", "", "1"}, SmsIntents.takeRequest(activity));
  }
}
