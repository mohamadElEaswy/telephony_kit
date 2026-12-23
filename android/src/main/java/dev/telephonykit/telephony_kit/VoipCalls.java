package dev.telephonykit.telephony_kit;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.telecom.CallAudioState;
import android.telecom.Connection;
import android.telecom.ConnectionRequest;
import android.telecom.DisconnectCause;
import android.telecom.TelecomManager;
import android.telecom.VideoProfile;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The VoIP calls of {@link TelephonyKitConnectionService}, by id. The app
 * carries the sound; this class only keeps Android's view of each call in
 * step with it. {@link Connection} is abstract, so Dart cannot extend it.
 */
public final class VoipCalls {
  private VoipCalls() {}

  /** Keys in the extras of a call that this app starts or reports. */
  public static final String EXTRA_ID = "dev.telephonykit.telephony_kit.VOIP_ID";

  public static final String EXTRA_NAME = "dev.telephonykit.telephony_kit.VOIP_NAME";

  /** The call exists now. The value is "1" for incoming and "0" for outgoing. */
  public static final int EVENT_ADDED = 0;

  /** The value is one of {@code Connection.STATE_*}. */
  public static final int EVENT_STATE = 1;

  /** The user answered. The app connects the sound, then calls setActive. */
  public static final int EVENT_ANSWERED = 2;

  /** The call is over. The value is a {@code DisconnectCause} code. */
  public static final int EVENT_ENDED = 3;

  /** The user pressed a key. The value is the digit. */
  public static final int EVENT_DIGIT = 4;

  /** The value is "1" when the microphone is off. */
  public static final int EVENT_MUTED = 5;

  /** The value is one of {@code CallAudioState.ROUTE_*}. */
  public static final int EVENT_ROUTE = 6;

  /** Android did not accept the call, for example during an emergency call. */
  public static final int EVENT_REFUSED = 7;

  /** How long the app has to react before a call is ended with an error. */
  static final long APP_TIMEOUT_MS = 30_000;

  private static final int MAX_WAITING_EVENTS = 100;

  private static final Handler main = new Handler(Looper.getMainLooper());
  private static final Map<String, VoipConnection> calls = new LinkedHashMap<>();

  /** Events from before the app listened, for example while it starts. */
  private static final ArrayDeque<Object[]> waiting = new ArrayDeque<>();

  private static VoipEventListener listener;
  private static int nextId = 1;

  /** Sets the listener, and gives it the events it missed. Null removes it. */
  public static void setListener(VoipEventListener newListener) {
    synchronized (calls) {
      listener = newListener;
      if (listener == null) return;
      for (Object[] e : waiting) {
        listener.onVoipEvent((String) e[0], (Integer) e[1], (String) e[2]);
      }
      waiting.clear();
    }
  }

  static void send(String id, int type, String value) {
    synchronized (calls) {
      if (listener != null) {
        listener.onVoipEvent(id, type, value);
        return;
      }
      waiting.add(new Object[] {id, type, value});
      if (waiting.size() > MAX_WAITING_EVENTS) waiting.remove();
    }
  }

  private static boolean hasListener() {
    synchronized (calls) {
      return listener != null;
    }
  }

  // ---------------------------------------------------------------------------
  // Called from Dart
  // ---------------------------------------------------------------------------

  /** Ids of the current calls, oldest first. */
  public static String[] getIds() {
    synchronized (calls) {
      return calls.keySet().toArray(new String[0]);
    }
  }

  /**
   * {@code [number, name, incoming, state, muted, route]} of a call, or null.
   * State is one of {@code Connection.STATE_*}.
   */
  public static String[] getInfo(String id) {
    VoipConnection c = find(id);
    if (c == null) return null;
    Uri address = c.getAddress();
    String name = c.getCallerDisplayName();
    return new String[] {
      address == null ? "" : address.getSchemeSpecificPart(),
      name == null ? "" : name,
      c.incoming ? "1" : "0",
      String.valueOf(c.getState()),
      c.muted ? "1" : "0",
      String.valueOf(c.route),
    };
  }

  /** The other side is connected and the sound works. */
  public static boolean setActive(String id) {
    return with(id, Connection::setActive);
  }

  /** Puts the call on hold, or takes it off hold. */
  public static boolean setOnHold(String id, boolean hold) {
    return with(id, c -> {
      if (hold) c.setOnHold();
      else c.setActive();
    });
  }

  /** Changes the name on the call screen. */
  public static boolean setName(String id, String name) {
    return with(id, c -> c.setCallerDisplayName(name, TelecomManager.PRESENTATION_ALLOWED));
  }

  /** Ends the call. {@code code} is one of {@code DisconnectCause}. */
  public static boolean end(String id, int code) {
    return with(id, c -> c.end(code));
  }

  private interface Action {
    void run(VoipConnection connection);
  }

  private static boolean with(String id, Action action) {
    VoipConnection c = find(id);
    if (c == null) return false;
    // Connections belong to the main thread.
    if (Looper.myLooper() == Looper.getMainLooper()) action.run(c);
    else {
      main.post(
          () -> {
            if (c.getState() != Connection.STATE_DISCONNECTED) action.run(c);
          });
    }
    return true;
  }

  private static VoipConnection find(String id) {
    synchronized (calls) {
      return calls.get(id);
    }
  }

  // ---------------------------------------------------------------------------
  // Called by TelephonyKitConnectionService
  // ---------------------------------------------------------------------------

  static Connection create(Context context, ConnectionRequest request, boolean incoming) {
    String id = extra(request, EXTRA_ID);
    VoipConnection c;
    synchronized (calls) {
      if (id.isEmpty()) id = "voip-" + (nextId++);
      if (calls.containsKey(id)) {
        return Connection.createFailedConnection(new DisconnectCause(DisconnectCause.ERROR));
      }
      c = new VoipConnection(context.getApplicationContext(), id, incoming);
      calls.put(id, c);
    }
    c.setAddress(address(request), TelecomManager.PRESENTATION_ALLOWED);
    String name = extra(request, EXTRA_NAME);
    if (!name.isEmpty()) c.setCallerDisplayName(name, TelecomManager.PRESENTATION_ALLOWED);
    c.setAudioModeIsVoip(true);
    c.setConnectionCapabilities(
        Connection.CAPABILITY_HOLD
            | Connection.CAPABILITY_SUPPORT_HOLD
            | Connection.CAPABILITY_MUTE);
    c.setVideoState(VideoProfile.STATE_AUDIO_ONLY);
    send(id, EVENT_ADDED, incoming ? "1" : "0");
    if (incoming) {
      c.setRinging();
    } else {
      c.setDialing();
      // Dialed from another app: this one may not be running.
      if (!hasListener()) c.wakeApp();
    }
    return c;
  }

  static void refused(ConnectionRequest request) {
    send(extra(request, EXTRA_ID), EVENT_REFUSED, "");
  }

  private static Uri address(ConnectionRequest request) {
    if (request.getAddress() != null) return request.getAddress();
    Bundle extras = request.getExtras();
    return extras == null
        ? null
        : extras.getParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS);
  }

  /** Android passes the app's extras directly or inside another bundle. */
  private static String extra(ConnectionRequest request, String key) {
    Bundle extras = request == null ? null : request.getExtras();
    if (extras == null) return "";
    String value = extras.getString(key);
    for (String outer :
        new String[] {
          TelecomManager.EXTRA_INCOMING_CALL_EXTRAS, TelecomManager.EXTRA_OUTGOING_CALL_EXTRAS
        }) {
      Bundle inner = value == null ? extras.getBundle(outer) : null;
      if (inner != null) value = inner.getString(key);
    }
    return value == null ? "" : value;
  }

  /** One call, as Android sees it. */
  static final class VoipConnection extends Connection {
    private final Context context;
    private final String id;
    final boolean incoming;
    volatile boolean muted;
    volatile int route = CallAudioState.ROUTE_EARPIECE;
    private boolean ended;

    private final Runnable timeout = () -> end(DisconnectCause.ERROR);

    VoipConnection(Context context, String id, boolean incoming) {
      this.context = context;
      this.id = id;
      this.incoming = incoming;
    }

    /** Opens the app, and ends the call if it does not take over in time. */
    private void wakeApp() {
      CallManager.launchApp(context);
      main.postDelayed(
          () -> {
            if (!hasListener()) end(DisconnectCause.ERROR);
          },
          APP_TIMEOUT_MS);
    }

    void end(int code) {
      if (ended) return;
      ended = true;
      main.removeCallbacks(timeout);
      setDisconnected(new DisconnectCause(code));
      destroy();
      synchronized (calls) {
        calls.remove(id);
      }
      send(id, EVENT_ENDED, String.valueOf(code));
    }

    @Override
    public void onStateChanged(int state) {
      if (state == STATE_ACTIVE) main.removeCallbacks(timeout);
      // The end has its own event, with the reason.
      if (state != STATE_DISCONNECTED) send(id, EVENT_STATE, String.valueOf(state));
    }

    @Override
    public void onAnswer() {
      send(id, EVENT_ANSWERED, "");
      if (!hasListener()) CallManager.launchApp(context);
      // Without this, a call would hang if the app never connects it.
      main.postDelayed(timeout, APP_TIMEOUT_MS);
    }

    @Override
    public void onAnswer(int videoState) {
      onAnswer();
    }

    @Override
    public void onReject() {
      end(DisconnectCause.REJECTED);
    }

    @Override
    public void onDisconnect() {
      end(DisconnectCause.LOCAL);
    }

    @Override
    public void onAbort() {
      end(DisconnectCause.CANCELED);
    }

    @Override
    public void onHold() {
      setOnHold();
    }

    @Override
    public void onUnhold() {
      setActive();
    }

    @Override
    public void onPlayDtmfTone(char digit) {
      send(id, EVENT_DIGIT, String.valueOf(digit));
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onCallAudioStateChanged(CallAudioState state) {
      if (state == null) return;
      if (state.isMuted() != muted) {
        muted = state.isMuted();
        send(id, EVENT_MUTED, muted ? "1" : "0");
      }
      if (state.getRoute() != route) {
        route = state.getRoute();
        send(id, EVENT_ROUTE, String.valueOf(route));
      }
    }
  }
}
