package dev.telephonykit.telephony_kit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Looper;
import android.telephony.SmsManager;
import android.telephony.TelephonyManager;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowNotificationManager;
import org.robolectric.shadows.ShadowSmsManager;

/** From the carrier's announcement to a stored message and a notification. */
@RunWith(RobolectricTestRunner.class)
public class MmsReceiveTest {
  private static final String URL = "http://mmsc/abc";

  private Context context;
  private FakeMmsProvider mms;
  private ShadowSmsManager sms;
  private ShadowNotificationManager shown;

  @Before
  public void setUp() {
    context = RuntimeEnvironment.getApplication();
    mms = Robolectric.setupContentProvider(FakeMmsProvider.class, "mms");
    ShadowContentResolver.registerProviderInternal("mms-sms", mms);
    Robolectric.setupContentProvider(
        MmsFileProvider.class, context.getPackageName() + ".telephony_kit.mms");
    sms =
        shadowOf(
            Build.VERSION.SDK_INT >= 31
                ? context.getSystemService(SmsManager.class)
                : SmsManager.getDefault());
    sms.clearLastDownloadedMultimediaMessageParams();
    sms.clearLastSentMultimediaMessageParams();
    shown = shadowOf(context.getSystemService(NotificationManager.class));
  }

  private void announce() {
    Intent push = new Intent("android.provider.Telephony.WAP_PUSH_DELIVER");
    push.putExtra("data", MmsPduTest.announcement("T9", URL));
    new TelephonyKitMmsReceiver().onReceive(context, push);
  }

  /** Android wrote the message to the file, or failed. */
  private void downloadFinished(byte[] message, int code)
      throws IOException, PendingIntent.CanceledException {
    ShadowSmsManager.DownloadMultimediaMessageParams request =
        sms.getLastDownloadedMultimediaMessageParams();
    if (message != null) {
      try (OutputStream out = context.getContentResolver().openOutputStream(request.getContentUri())) {
        out.write(message);
      }
    }
    request.getDownloadedIntent().send(code);
    shadowOf(Looper.getMainLooper()).idle();
  }

  private String cell(String sql) {
    try (Cursor c = mms.db.rawQuery(sql, null)) {
      return c.moveToFirst() ? c.getString(0) : null;
    }
  }

  private Notification notification() {
    assertEquals(1, shown.size());
    return shown.getAllNotifications().get(0);
  }

  @Test
  public void downloadsAndStoresANewMessage() throws Exception {
    announce();
    assertEquals("130", cell("SELECT m_type FROM pdu"));
    assertEquals(URL, sms.getLastDownloadedMultimediaMessageParams().getLocationUrl());
    assertEquals(0, shown.size());

    downloadFinished(MmsPduTest.retrieved("Look at this"), Activity.RESULT_OK);

    assertEquals("1", cell("SELECT count(*) FROM pdu"));
    assertEquals("132", cell("SELECT m_type FROM pdu"));
    assertEquals("1", cell("SELECT msg_box FROM pdu"));
    assertEquals("0", cell("SELECT read FROM pdu"));
    assertEquals("7", cell("SELECT thread_id FROM pdu"));
    assertEquals("Trip", cell("SELECT sub FROM pdu"));
    assertEquals("+20100123", cell("SELECT address FROM addr WHERE type = 137 AND msg_id = 2"));
    assertEquals("Look at this", cell("SELECT text FROM part WHERE ct = 'text/plain'"));
    long picture = Long.parseLong(cell("SELECT _id FROM part WHERE ct = 'image/jpeg'"));
    assertArrayEquals(
        new byte[] {1, 2, 3}, Files.readAllBytes(mms.partFile(picture).toPath()));
    assertEquals("Look at this", notification().extras.getString(Notification.EXTRA_TEXT));
    // The carrier was told that the message arrived.
    assertNotNull(sms.getLastSentMultimediaMessageParams());
  }

  @Test
  public void keepsTheAnnouncementWhenTheDownloadFails() throws Exception {
    announce();
    downloadFinished(null, SmsManager.MMS_ERROR_NO_DATA_NETWORK);
    assertEquals("130", cell("SELECT m_type FROM pdu"));
    assertEquals("Multimedia message", notification().extras.getString(Notification.EXTRA_TEXT));
  }

  @Test
  public void doesNotStoreGarbage() throws Exception {
    announce();
    downloadFinished(new byte[] {1, 2, 3}, Activity.RESULT_OK);
    assertEquals("1", cell("SELECT count(*) FROM pdu"));
    assertEquals("130", cell("SELECT m_type FROM pdu"));
  }

  @Test
  public void ignoresAMessageThatIsAnnouncedTwice() throws Exception {
    announce();
    downloadFinished(MmsPduTest.retrieved("Once"), Activity.RESULT_OK);
    announce();
    assertEquals("1", cell("SELECT count(*) FROM pdu"));
    assertEquals(1, shown.size());
  }

  @Test
  public void waitsForTheUserWhenAutoDownloadIsOff() {
    MmsHelper.setAutoDownload(context, false);
    announce();
    assertNull(sms.getLastDownloadedMultimediaMessageParams());
    assertEquals("130", cell("SELECT m_type FROM pdu"));
    assertEquals(1, shown.size());
  }

  @Test
  public void doesNotDownloadWhileRoaming() {
    shadowOf(context.getSystemService(TelephonyManager.class)).setIsNetworkRoaming(true);
    announce();
    assertNull(sms.getLastDownloadedMultimediaMessageParams());
  }

  @Test
  public void ignoresOtherPushMessages() {
    Intent push = new Intent("android.provider.Telephony.WAP_PUSH_DELIVER");
    push.putExtra("data", MmsPduTest.hex("8C86 985400")); // Delivery report
    new TelephonyKitMmsReceiver().onReceive(context, push);
    new TelephonyKitMmsReceiver()
        .onReceive(context, new Intent("android.provider.Telephony.WAP_PUSH_DELIVER"));
    assertEquals("0", cell("SELECT count(*) FROM pdu"));
    assertEquals(0, shown.size());
  }

  @Test
  public void deletesTheTemporaryFiles() throws Exception {
    announce();
    downloadFinished(null, SmsManager.MMS_ERROR_IO_ERROR);
    String[] files = new java.io.File(context.getCacheDir(), "telephony_kit_mms").list();
    assertEquals(0, files.length);
  }

  @Test
  public void sharesOnlyItsOwnFiles() throws Exception {
    java.io.File secret = new java.io.File(context.getCacheDir(), "secret.pdu");
    try (FileOutputStream out = new FileOutputStream(secret)) {
      out.write(1);
    }
    String root = "content://" + context.getPackageName() + ".telephony_kit.mms/";
    for (String path : new String[] {"..%2Fsecret.pdu", "secret.pdu", "a/b.pdu", ""}) {
      boolean refused = false;
      try {
        MmsFileProvider.read(context, Uri.parse(root + path));
      } catch (java.io.FileNotFoundException e) {
        refused = true;
      }
      assertTrue(path, refused);
    }
  }
}
