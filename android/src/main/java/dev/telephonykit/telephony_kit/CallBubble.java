package dev.telephonykit.telephony_kit;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.Chronometer;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A small floating button shown over other apps while a call is live and the
 * app is in the background. Tapping it opens a panel with the in-call
 * actions: mute, speaker, Bluetooth, hold or resume, swap, a DTMF keypad,
 * hang up (answer and decline while ringing) and a button back to the call
 * screen. Tapping outside the panel closes it. It can be dragged and snaps
 * to the nearest screen edge.
 *
 * <p>Needs the "display over other apps" permission ({@code
 * SYSTEM_ALERT_WINDOW}, declared by the app and granted by the user in
 * Settings). Without it the bubble is simply not shown.
 *
 * <p>The setting is saved, so the bubble also works when Flutter is not
 * running. The process stays alive during a call because the system is bound
 * to the in-call service.
 */
public final class CallBubble {
  private CallBubble() {}

  private static final String PREFS = "telephony_kit_bubble";
  private static final Handler main = new Handler(Looper.getMainLooper());

  // Colours: neutral and flat, so the bubble suits any app.
  private static final int COLOR_BUBBLE = 0xFF2B2D31;
  private static final int COLOR_RINGING = 0xFF1E8E3E;
  private static final int COLOR_PANEL = 0xFA1F2023;
  private static final int COLOR_BUTTON = 0xFF3A3C41;
  private static final int COLOR_BUTTON_ON = 0xFFF1F3F4;
  private static final int COLOR_ICON_ON = 0xFF1F2023;
  private static final int COLOR_TEXT_MUTED = 0xFFB4B8BF;
  private static final int COLOR_END = 0xFFD93025;
  private static final int COLOR_ANSWER = 0xFF1E8E3E;

  private static int startedActivities = 0;
  private static boolean appVisible = true;
  private static boolean tracking = false;

  private static WindowManager windowManager;
  private static FrameLayout root;
  private static WindowManager.LayoutParams params;
  private static boolean expanded = false;
  private static boolean keypadOpen = false;
  private static String shownCallId;

  /** Bubble position: which edge it is snapped to, and its top in pixels. */
  private static boolean onRight = false;

  private static int bubbleY = -1;

  // Labels, replaceable with setLabels and setLabel for other languages.
  private static final Map<String, String> labels = new HashMap<>();

  static {
    labels.put("answer", "Answer");
    labels.put("decline", "Decline");
    labels.put("mute", "Mute");
    labels.put("unmute", "Unmute");
    labels.put("speaker", "Speaker");
    labels.put("end", "End");
    labels.put("open", "Open");
    labels.put("hold", "Hold");
    labels.put("resume", "Resume");
    labels.put("bluetooth", "Bluetooth");
    labels.put("swap", "Swap");
    labels.put("keypad", "Keypad");
    labels.put("endAndAnswer", "End & answer");
    labels.put("incoming", "Incoming call");
    labels.put("onHold", "On hold");
    labels.put("calling", "Calling…");
  }

  private static String label(String key) {
    String value = labels.get(key);
    return value == null ? key : value;
  }

  private static SharedPreferences prefs(Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
  }

  // ---------------------------------------------------------------------------
  // Settings (called from Dart)
  // ---------------------------------------------------------------------------

  /** Whether the bubble is shown when the app leaves the screen during a call. */
  public static boolean isEnabled(Context context) {
    return prefs(context).getBoolean("enabled", false);
  }

  /** Turns the bubble on or off. Saved, so it also applies after a restart. */
  public static void setEnabled(Context context, boolean enabled) {
    prefs(context).edit().putBoolean("enabled", enabled).apply();
    Context app = context.getApplicationContext();
    trackAppVisibility(app);
    runOnMain(() -> update(app));
  }

  /** Whether the bubble is on screen now. */
  public static boolean isShowing() {
    return root != null;
  }

  /** Replaces the main button labels, for example with translations. */
  public static void setLabels(
      String answer,
      String decline,
      String mute,
      String unmute,
      String speaker,
      String end,
      String open) {
    labels.put("answer", answer);
    labels.put("decline", decline);
    labels.put("mute", mute);
    labels.put("unmute", unmute);
    labels.put("speaker", speaker);
    labels.put("end", end);
    labels.put("open", open);
    runOnMain(CallBubble::refresh);
  }

  /**
   * Replaces one label. Keys: answer, decline, mute, unmute, speaker, end,
   * open, hold, resume, bluetooth, swap, keypad, endAndAnswer, incoming,
   * onHold, calling. Unknown keys are ignored.
   */
  public static void setLabel(String key, String value) {
    if (key == null || value == null || !labels.containsKey(key)) return;
    labels.put(key, value);
    runOnMain(CallBubble::refresh);
  }

  /** Whether the app has an activity on screen, as tracked by the bubble. */
  public static boolean isAppVisible() {
    return appVisible;
  }

  // ---------------------------------------------------------------------------
  // App visibility
  // ---------------------------------------------------------------------------

  /**
   * Starts following the app's activities so the bubble can appear when the
   * last one leaves the screen. Safe to call many times.
   */
  public static synchronized void trackAppVisibility(Context context) {
    if (tracking) return;
    Context app = context.getApplicationContext();
    if (!(app instanceof Application)) return;
    tracking = true;
    appVisible = hasTask(app) && isForeground(app);
    ((Application) app)
        .registerActivityLifecycleCallbacks(
            new Application.ActivityLifecycleCallbacks() {
              @Override
              public void onActivityStarted(Activity activity) {
                startedActivities++;
                CallReturn.onActivityStarted(activity);
                setAppVisible(app, true);
              }

              @Override
              public void onActivityStopped(Activity activity) {
                CallReturn.onActivityStopped(activity);
                // Tracking may start while an activity is already showing, so
                // the count can be one short; never let it go negative.
                startedActivities = Math.max(0, startedActivities - 1);
                // A configuration change stops and restarts the activity.
                if (startedActivities == 0 && !activity.isChangingConfigurations()) {
                  setAppVisible(app, false);
                }
              }

              @Override
              public void onActivityCreated(Activity activity, Bundle state) {}

              @Override
              public void onActivityResumed(Activity activity) {}

              @Override
              public void onActivityPaused(Activity activity) {}

              @Override
              public void onActivitySaveInstanceState(Activity activity, Bundle state) {}

              @Override
              public void onActivityDestroyed(Activity activity) {}
            });
  }

  /**
   * Whether the app has an open task. While Telecom binds the in-call service
   * the process counts as foreground even with no activity.
   */
  private static boolean hasTask(Context context) {
    ActivityManager am = context.getSystemService(ActivityManager.class);
    return am != null && !am.getAppTasks().isEmpty();
  }

  private static boolean isForeground(Context context) {
    ActivityManager.RunningAppProcessInfo info = new ActivityManager.RunningAppProcessInfo();
    ActivityManager.getMyMemoryState(info);
    return info.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
  }

  private static void setAppVisible(Context context, boolean visible) {
    if (appVisible == visible) return;
    appVisible = visible;
    update(context);
  }

  // ---------------------------------------------------------------------------
  // Showing and hiding
  // ---------------------------------------------------------------------------

  /** Shows, refreshes or hides the bubble to match the calls. Main thread. */
  static void update(Context context) {
    if (Looper.myLooper() != Looper.getMainLooper()) {
      main.post(() -> update(context));
      return;
    }
    String callId = currentCallId();
    boolean want =
        callId != null
            && !appVisible
            && isEnabled(context)
            && Settings.canDrawOverlays(context);
    if (!want) {
      hide();
      return;
    }
    if (!callId.equals(shownCallId)) {
      keypadOpen = false;
      dtmfDigits.setLength(0);
    }
    shownCallId = callId;
    if (root == null) create(context.getApplicationContext());
    refresh();
  }

  /** Removes the bubble if it is showing. */
  public static void hide() {
    if (Looper.myLooper() != Looper.getMainLooper()) {
      main.post(CallBubble::hide);
      return;
    }
    if (root != null && windowManager != null) {
      try {
        windowManager.removeView(root);
      } catch (RuntimeException ignored) {
        // Already removed.
      }
    }
    root = null;
    expanded = false;
    keypadOpen = false;
    dtmfDigits.setLength(0);
    shownCallId = null;
  }

  /** The ringing call, else the active one, else any live top level call. */
  private static String currentCallId() {
    String ringing = null, active = null, other = null;
    for (String id : CallManager.getCallIds()) {
      if (!CallManager.getParentId(id).isEmpty()) continue;
      int state = CallManager.getState(id);
      if (state == Call.STATE_RINGING) ringing = id;
      else if (state == Call.STATE_ACTIVE) active = id;
      else if (isLive(state)) other = id;
    }
    if (ringing != null) return ringing;
    if (active != null) return active;
    return other;
  }

  private static boolean isLive(int state) {
    return state != Call.STATE_DISCONNECTED && state != Call.STATE_DISCONNECTING && state != -1;
  }

  /** Whether a top level call other than {@code callId} is live (waiting or held). */
  private static boolean hasOtherCall(String callId) {
    for (String id : CallManager.getCallIds()) {
      if (id.equals(callId) || !CallManager.getParentId(id).isEmpty()) continue;
      if (isLive(CallManager.getState(id))) return true;
    }
    return false;
  }

  private static int dp(Context context, float value) {
    return Math.round(
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics()));
  }

  private static GradientDrawable round(int color, float radius) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(radius);
    return d;
  }

  private static Rect screen(Context context) {
    if (Build.VERSION.SDK_INT >= 30 && windowManager != null) {
      return windowManager.getCurrentWindowMetrics().getBounds();
    }
    DisplayMetrics m = context.getResources().getDisplayMetrics();
    return new Rect(0, 0, m.widthPixels, m.heightPixels);
  }

  @SuppressWarnings("deprecation")
  private static void create(Context context) {
    windowManager = context.getSystemService(WindowManager.class);
    if (windowManager == null) return;

    int type =
        Build.VERSION.SDK_INT >= 26
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;
    params =
        new WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT);
    params.gravity = Gravity.TOP | Gravity.LEFT;
    SharedPreferences p = prefs(context);
    // "x" is the position saved by versions before 0.13.
    onRight = p.getBoolean("right", p.getInt("x", 0) > 0);
    bubbleY = p.getInt("y", dp(context, 160));

    root = new FrameLayout(context);
    // A touch outside the panel, or on the empty part of the window around
    // it, closes the panel.
    root.setOnTouchListener(
        (v, event) -> {
          int action = event.getActionMasked();
          if (expanded
              && (action == MotionEvent.ACTION_OUTSIDE || action == MotionEvent.ACTION_DOWN)) {
            collapse();
            return true;
          }
          return false;
        });
    try {
      windowManager.addView(root, params);
    } catch (RuntimeException e) {
      // Permission revoked between the check and now.
      root = null;
    }
  }

  private static void collapse() {
    expanded = false;
    keypadOpen = false;
    refresh();
  }

  /** Rebuilds the bubble's content for the current call. */
  private static void refresh() {
    FrameLayout layout = root;
    String callId = shownCallId;
    if (layout == null || callId == null || params == null) return;
    Context context = layout.getContext();
    layout.removeAllViews();

    Rect screen = screen(context);
    int margin = dp(context, 8);
    int size = dp(context, 56);
    int block = size + 2 * margin;
    bubbleY = Math.max(0, Math.min(bubbleY, screen.height() - block));

    int state = CallManager.getState(callId);
    boolean ringing = state == Call.STATE_RINGING;
    ImageView bubble = new ImageView(context);
    bubble.setBackground(round(ringing ? COLOR_RINGING : COLOR_BUBBLE, size / 2f));
    bubble.setImageResource(
        ringing ? R.drawable.telephony_kit_ic_call_incoming : R.drawable.telephony_kit_ic_call_ongoing);
    bubble.setImageTintList(ColorStateList.valueOf(Color.WHITE));
    int pad = dp(context, 15);
    bubble.setPadding(pad, pad, pad, pad);
    bubble.setElevation(dp(context, 6));
    bubble.setContentDescription(label("open"));
    bubble.setOnTouchListener(new DragListener(context));

    if (!expanded) {
      params.width = WindowManager.LayoutParams.WRAP_CONTENT;
      params.gravity = Gravity.TOP | (onRight ? Gravity.RIGHT : Gravity.LEFT);
      params.x = 0;
      params.y = bubbleY;
      FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
      lp.setMargins(margin, margin, margin, margin);
      layout.addView(bubble, lp);
    } else {
      View panel = panel(context, callId, state);
      int panelWidth = Math.min(screen.width() - 2 * margin, dp(context, 440));
      panel.measure(
          View.MeasureSpec.makeMeasureSpec(panelWidth, View.MeasureSpec.EXACTLY),
          View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
      int panelHeight = panel.getMeasuredHeight();
      // The panel opens towards the larger free part of the screen.
      boolean above = bubbleY + block / 2 > screen.height() / 2;

      LinearLayout column = new LinearLayout(context);
      column.setOrientation(LinearLayout.VERTICAL);
      int side = onRight ? Gravity.RIGHT : Gravity.LEFT;
      LinearLayout.LayoutParams bubbleLp = new LinearLayout.LayoutParams(size, size);
      bubbleLp.setMargins(margin, margin, margin, margin);
      bubbleLp.gravity = side;
      LinearLayout.LayoutParams panelLp = new LinearLayout.LayoutParams(panelWidth, panelHeight);
      panelLp.gravity = side;
      panelLp.setMargins(margin, above ? margin : 0, margin, above ? 0 : margin);
      if (above) {
        column.addView(panel, panelLp);
        column.addView(bubble, bubbleLp);
      } else {
        column.addView(bubble, bubbleLp);
        column.addView(panel, panelLp);
      }
      layout.addView(
          column,
          new FrameLayout.LayoutParams(
              FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

      int total = block + panelHeight + margin;
      params.width = WindowManager.LayoutParams.MATCH_PARENT;
      params.gravity = Gravity.TOP | Gravity.LEFT;
      params.x = 0;
      params.y = above ? bubbleY - panelHeight - margin : bubbleY;
      params.y = Math.max(0, Math.min(params.y, screen.height() - total));
    }
    if (windowManager != null) {
      try {
        windowManager.updateViewLayout(layout, params);
      } catch (RuntimeException ignored) {
        // Removed meanwhile.
      }
    }
  }

  // ---------------------------------------------------------------------------
  // Panel
  // ---------------------------------------------------------------------------

  private static final StringBuilder dtmfDigits = new StringBuilder();

  private static View panel(Context context, String callId, int state) {
    boolean ringing = state == Call.STATE_RINGING;
    LinearLayout panel = new LinearLayout(context);
    panel.setOrientation(LinearLayout.VERTICAL);
    panel.setBackground(round(COLOR_PANEL, dp(context, 20)));
    int pad = dp(context, 14);
    panel.setPadding(pad, pad, pad, dp(context, 8));
    panel.setElevation(dp(context, 8));
    // Touches on the panel itself must not reach the root and close it.
    panel.setClickable(true);

    TextView name = new TextView(context);
    String caller = CallManager.getDisplayName(callId);
    if (caller.isEmpty()) caller = CallManager.getNumber(callId);
    name.setText(caller);
    name.setTextColor(Color.WHITE);
    name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
    name.setTypeface(Typeface.DEFAULT_BOLD);
    name.setSingleLine(true);
    name.setEllipsize(TextUtils.TruncateAt.END);
    panel.addView(name);

    long connectedAt = CallManager.getConnectTimeMillis(callId);
    if (state == Call.STATE_ACTIVE && connectedAt > 0) {
      Chronometer timer = new Chronometer(context);
      timer.setBase(SystemClock.elapsedRealtime() - (System.currentTimeMillis() - connectedAt));
      timer.setTextColor(COLOR_TEXT_MUTED);
      timer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
      timer.start();
      panel.addView(timer);
    } else {
      TextView status = new TextView(context);
      status.setText(
          ringing
              ? label("incoming")
              : state == Call.STATE_HOLDING ? label("onHold") : label("calling"));
      status.setTextColor(COLOR_TEXT_MUTED);
      status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
      panel.addView(status);
    }

    List<View> buttons = new ArrayList<>();
    if (ringing) {
      buttons.add(
          button(context, R.drawable.telephony_kit_ic_call_end, label("decline"), COLOR_END,
              Color.WHITE, () -> CallManager.reject(callId)));
      if (hasOtherCall(callId)) {
        buttons.add(
            button(context, R.drawable.telephony_kit_ic_swap, label("endAndAnswer"), COLOR_BUTTON,
                Color.WHITE, () -> CallManager.answerAndEndActive(callId)));
      }
      buttons.add(
          button(context, R.drawable.telephony_kit_ic_call, label("answer"), COLOR_ANSWER,
              Color.WHITE, () -> CallManager.answer(callId)));
      buttons.add(openButton(context, callId));
      addRows(context, panel, buttons, 4);
      return panel;
    }

    if (keypadOpen) {
      TextView digits = new TextView(context);
      digits.setText(dtmfDigits);
      digits.setTextColor(Color.WHITE);
      digits.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
      digits.setGravity(Gravity.CENTER);
      digits.setSingleLine(true);
      digits.setEllipsize(TextUtils.TruncateAt.START);
      digits.setMinHeight(dp(context, 32));
      panel.addView(digits);
      List<View> keys = new ArrayList<>();
      for (String key : new String[] {"1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#"}) {
        keys.add(dialKey(context, callId, key, digits));
      }
      addRows(context, panel, keys, 3);
      buttons.add(
          toggle(context, R.drawable.telephony_kit_ic_close, label("keypad"), true,
              () -> keypadOpen = false));
      buttons.add(endButton(context, callId));
      addRows(context, panel, buttons, 4);
      return panel;
    }

    boolean muted = CallManager.isMuted();
    int route = CallManager.getAudioRoute();
    int routes = CallManager.getSupportedAudioRouteMask();
    buttons.add(
        toggle(
            context,
            muted ? R.drawable.telephony_kit_ic_mic_off : R.drawable.telephony_kit_ic_mic,
            muted ? label("unmute") : label("mute"),
            muted,
            () -> CallManager.setMuted(!muted)));
    boolean speaker = route == CallAudioState.ROUTE_SPEAKER;
    buttons.add(
        toggle(context, R.drawable.telephony_kit_ic_speaker, label("speaker"), speaker,
            () -> CallManager.setSpeakerOn(!speaker)));
    if ((routes & CallAudioState.ROUTE_BLUETOOTH) != 0) {
      boolean bluetooth = route == CallAudioState.ROUTE_BLUETOOTH;
      String device =
          bluetooth
              ? CallManager.getBluetoothDeviceName(CallManager.getActiveBluetoothDeviceAddress())
              : "";
      buttons.add(
          toggle(
              context,
              R.drawable.telephony_kit_ic_bluetooth,
              device.isEmpty() ? label("bluetooth") : device,
              bluetooth,
              () -> nextBluetoothRoute(bluetooth)));
    }
    if (state == Call.STATE_ACTIVE || state == Call.STATE_HOLDING) {
      boolean held = state == Call.STATE_HOLDING;
      buttons.add(
          toggle(
              context,
              held ? R.drawable.telephony_kit_ic_play : R.drawable.telephony_kit_ic_pause,
              held ? label("resume") : label("hold"),
              held,
              () -> {
                if (held) CallManager.unhold(callId);
                else CallManager.hold(callId);
              }));
    }
    if (hasOtherCall(callId)) {
      buttons.add(
          toggle(context, R.drawable.telephony_kit_ic_swap, label("swap"), false,
              CallManager::swapCalls));
    }
    if (state == Call.STATE_ACTIVE) {
      buttons.add(
          toggle(context, R.drawable.telephony_kit_ic_dialpad, label("keypad"), false,
              () -> keypadOpen = true));
    }
    buttons.add(openButton(context, callId));
    buttons.add(endButton(context, callId));
    addRows(context, panel, buttons, 4);
    return panel;
  }

  /**
   * Bluetooth on, or the next Bluetooth device when there are several, or
   * back to the earpiece after the last one.
   */
  private static void nextBluetoothRoute(boolean bluetoothOn) {
    if (!bluetoothOn) {
      CallManager.setAudioRoute(CallAudioState.ROUTE_BLUETOOTH);
      return;
    }
    String[] devices = CallManager.getBluetoothDeviceAddresses();
    String active = CallManager.getActiveBluetoothDeviceAddress();
    int index = -1;
    for (int i = 0; i < devices.length; i++) {
      if (devices[i].equals(active)) index = i;
    }
    if (index >= 0 && index < devices.length - 1) {
      CallManager.selectBluetoothDevice(devices[index + 1]);
    } else {
      CallManager.setAudioRoute(CallAudioState.ROUTE_WIRED_OR_EARPIECE);
    }
  }

  private static View openButton(Context context, String callId) {
    return button(context, R.drawable.telephony_kit_ic_open, label("open"), COLOR_BUTTON,
        Color.WHITE, () -> CallManager.requestCallScreen(context, callId));
  }

  private static View endButton(Context context, String callId) {
    return button(context, R.drawable.telephony_kit_ic_call_end, label("end"), COLOR_END,
        Color.WHITE, () -> CallManager.disconnect(callId));
  }

  private static View toggle(Context context, int icon, String text, boolean on, Runnable action) {
    return button(
        context,
        icon,
        text,
        on ? COLOR_BUTTON_ON : COLOR_BUTTON,
        on ? COLOR_ICON_ON : Color.WHITE,
        action);
  }

  /** A round icon button with a label under it. */
  private static View button(
      Context context, int icon, String text, int color, int iconColor, Runnable action) {
    LinearLayout item = new LinearLayout(context);
    item.setOrientation(LinearLayout.VERTICAL);
    item.setGravity(Gravity.CENTER_HORIZONTAL);
    int v = dp(context, 6);
    item.setPadding(0, v, 0, v);

    ImageView circle = new ImageView(context);
    int size = dp(context, 52);
    circle.setBackground(round(color, size / 2f));
    circle.setImageResource(icon);
    circle.setImageTintList(ColorStateList.valueOf(iconColor));
    int pad = dp(context, 14);
    circle.setPadding(pad, pad, pad, pad);
    item.addView(circle, new LinearLayout.LayoutParams(size, size));

    TextView caption = new TextView(context);
    caption.setText(text);
    caption.setTextColor(COLOR_TEXT_MUTED);
    caption.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
    caption.setGravity(Gravity.CENTER);
    caption.setSingleLine(true);
    caption.setEllipsize(TextUtils.TruncateAt.END);
    LinearLayout.LayoutParams captionLp =
        new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    captionLp.topMargin = dp(context, 4);
    item.addView(caption, captionLp);

    item.setContentDescription(text);
    item.setClickable(true);
    item.setOnClickListener(
        v1 -> {
          action.run();
          refresh();
          // Telecom reports the change a moment later; refresh after it.
          main.postDelayed(CallBubble::refresh, 300);
        });
    return item;
  }

  /** A DTMF key: plays the tone while pressed. */
  private static View dialKey(Context context, String callId, String key, TextView digits) {
    TextView b = new TextView(context);
    b.setText(key);
    b.setTextColor(Color.WHITE);
    b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
    b.setGravity(Gravity.CENTER);
    b.setBackground(round(COLOR_BUTTON, dp(context, 14)));
    b.setMinHeight(dp(context, 48));
    b.setContentDescription(key);
    b.setClickable(true);
    b.setOnTouchListener(
        (view, event) -> {
          switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
              CallManager.playDtmfTone(callId, key);
              dtmfDigits.append(key);
              digits.setText(dtmfDigits);
              view.setPressed(true);
              return true;
            case MotionEvent.ACTION_UP:
              view.performClick();
              // Fall through.
            case MotionEvent.ACTION_CANCEL:
              CallManager.stopDtmfTone(callId);
              view.setPressed(false);
              return true;
            default:
              return false;
          }
        });
    return b;
  }

  /** Adds {@code views} in rows of {@code perRow} equal columns. */
  private static void addRows(Context context, LinearLayout panel, List<View> views, int perRow) {
    int gap = dp(context, 4);
    for (int start = 0; start < views.size(); start += perRow) {
      LinearLayout row = new LinearLayout(context);
      row.setOrientation(LinearLayout.HORIZONTAL);
      row.setPadding(0, dp(context, 6), 0, 0);
      for (int i = start; i < start + perRow; i++) {
        View view = i < views.size() ? views.get(i) : new View(context);
        LinearLayout.LayoutParams lp =
            new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(gap, 0, gap, 0);
        row.addView(view, lp);
      }
      panel.addView(row);
    }
  }

  // ---------------------------------------------------------------------------
  // Dragging
  // ---------------------------------------------------------------------------

  /**
   * Drags the collapsed bubble; a tap without movement opens or closes the
   * panel. While the panel is open the bubble does not move.
   */
  private static final class DragListener implements View.OnTouchListener {
    private final Context context;
    private final int slop;
    private float downX, downY;
    private int startX, startY;
    private boolean dragging;

    DragListener(Context context) {
      this.context = context;
      this.slop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    @Override
    public boolean onTouch(View view, MotionEvent event) {
      WindowManager.LayoutParams p = params;
      if (p == null || root == null || windowManager == null) return false;
      switch (event.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
          downX = event.getRawX();
          downY = event.getRawY();
          dragging = false;
          return true;
        case MotionEvent.ACTION_MOVE:
          if (expanded) return true;
          float dx = event.getRawX() - downX, dy = event.getRawY() - downY;
          if (!dragging && Math.hypot(dx, dy) > slop) {
            dragging = true;
            // Switch to left-based coordinates for the drag.
            int width = screen(context).width();
            startX = onRight ? Math.max(0, width - root.getWidth()) : 0;
            startY = p.y;
            p.gravity = Gravity.TOP | Gravity.LEFT;
          }
          if (dragging) {
            p.x = startX + Math.round(dx);
            p.y = Math.max(0, startY + Math.round(dy));
            try {
              windowManager.updateViewLayout(root, p);
            } catch (RuntimeException ignored) {
              // Removed meanwhile.
            }
          }
          return true;
        case MotionEvent.ACTION_UP:
          if (dragging) {
            int width = screen(context).width();
            onRight = p.x + root.getWidth() / 2 > width / 2;
            bubbleY = p.y;
            prefs(context).edit().putBoolean("right", onRight).putInt("y", bubbleY).apply();
            refresh();
          } else {
            view.performClick();
            expanded = !expanded;
            if (!expanded) keypadOpen = false;
            refresh();
          }
          return true;
        case MotionEvent.ACTION_CANCEL:
          if (dragging) refresh();
          return true;
        default:
          return false;
      }
    }
  }

  private static void runOnMain(Runnable r) {
    if (Looper.myLooper() == Looper.getMainLooper()) r.run();
    else main.post(r);
  }
}
