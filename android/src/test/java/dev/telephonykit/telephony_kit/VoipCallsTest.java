package dev.telephonykit.telephony_kit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
import android.telecom.Connection;
import android.telecom.ConnectionRequest;
import android.telecom.DisconnectCause;
import android.telecom.TelecomManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

@RunWith(RobolectricTestRunner.class)
public class VoipCallsTest {
  private final List<String> events = new ArrayList<>();
  private Context context;

  @Before
  public void setUp() {
    context = RuntimeEnvironment.getApplication();
    listen();
    events.clear(); // Left over from another test.
  }

  @After
  public void tearDown() {
    for (String id : VoipCalls.getIds()) VoipCalls.end(id, DisconnectCause.LOCAL);
    VoipCalls.setListener(null);
  }

  private void listen() {
    VoipCalls.setListener((id, type, value) -> events.add(id + " " + type + " " + value));
  }

  private Connection create(String id, boolean incoming) {
    Bundle extras = new Bundle();
    if (id != null) extras.putString(VoipCalls.EXTRA_ID, id);
    extras.putString(VoipCalls.EXTRA_NAME, "Mona");
    extras.putParcelable(
        TelecomManager.EXTRA_INCOMING_CALL_ADDRESS, Uri.fromParts("tel", "+2010", null));
    Uri address = incoming ? null : Uri.fromParts("tel", "+2010", null);
    return VoipCalls.create(context, new ConnectionRequest(null, address, extras), incoming);
  }

  private static void pass(long milliseconds) {
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(milliseconds));
  }

  @Test
  public void answersAndEndsAnIncomingCall() {
    Connection c = create("a", true);
    assertEquals(Connection.STATE_RINGING, c.getState());
    assertArrayEquals(
        new String[] {"+2010", "Mona", "1", "2", "0", "1"}, VoipCalls.getInfo("a"));

    c.onAnswer();
    assertEquals(Connection.STATE_RINGING, c.getState()); // The app connects first.
    assertTrue(VoipCalls.setActive("a"));
    c.onPlayDtmfTone('5');
    c.onDisconnect();

    assertEquals(
        Arrays.asList("a 0 1", "a 1 2", "a 2 ", "a 1 4", "a 4 5", "a 3 2"), events);
    assertEquals(DisconnectCause.LOCAL, c.getDisconnectCause().getCode());
    assertNull(VoipCalls.getInfo("a"));
    assertFalse(VoipCalls.setActive("a"));
  }

  @Test
  public void declinesAnIncomingCall() {
    Connection c = create("a", true);
    c.onReject();
    assertEquals("a 3 6", events.get(events.size() - 1));
    assertEquals(0, VoipCalls.getIds().length);
  }

  @Test
  public void holdsAndResumes() {
    Connection c = create("a", false);
    assertEquals(Connection.STATE_DIALING, c.getState());
    VoipCalls.setActive("a");
    c.onHold();
    assertEquals(Connection.STATE_HOLDING, c.getState());
    c.onUnhold();
    assertEquals(Connection.STATE_ACTIVE, c.getState());
  }

  @Test
  public void endsACallThatTheAppNeverConnects() {
    create("a", true).onAnswer();
    pass(VoipCalls.APP_TIMEOUT_MS - 1000);
    assertEquals(1, VoipCalls.getIds().length);
    pass(2000);
    assertEquals(0, VoipCalls.getIds().length);
    assertEquals("a 3 1", events.get(events.size() - 1));
  }

  @Test
  public void keepsACallThatTheAppConnected() {
    create("a", true).onAnswer();
    VoipCalls.setActive("a");
    pass(VoipCalls.APP_TIMEOUT_MS * 2);
    assertEquals(1, VoipCalls.getIds().length);
  }

  @Test
  public void keepsEventsUntilTheAppListens() {
    VoipCalls.setListener(null);
    create("a", false);
    assertTrue(events.isEmpty());
    listen();
    assertEquals(Arrays.asList("a 0 0", "a 1 3"), events);
    pass(VoipCalls.APP_TIMEOUT_MS * 2);
    assertEquals(1, VoipCalls.getIds().length);
  }

  @Test
  public void endsADialedCallWhenTheAppNeverStarts() {
    VoipCalls.setListener(null);
    create("a", false);
    pass(VoipCalls.APP_TIMEOUT_MS + 1);
    assertEquals(0, VoipCalls.getIds().length);
  }

  @Test
  public void givesACallFromAnotherAppAnId() {
    create(null, false);
    assertTrue(VoipCalls.getIds()[0].startsWith("voip-"));
  }

  @Test
  public void refusesASecondCallWithTheSameId() {
    create("a", true);
    Connection second = create("a", true);
    assertEquals(Connection.STATE_DISCONNECTED, second.getState());
    assertEquals(1, VoipCalls.getIds().length);
  }
}
