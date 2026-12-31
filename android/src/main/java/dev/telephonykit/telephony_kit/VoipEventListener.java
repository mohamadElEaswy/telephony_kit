package dev.telephonykit.telephony_kit;

/**
 * Receives what the user does with VoIP calls in the system call screen.
 *
 * <p>Implemented from Dart through jnigen. Callbacks arrive on the Android
 * main thread and must return quickly.
 */
public interface VoipEventListener {
  /**
   * {@code type} is one of {@code VoipCalls.EVENT_*}. {@code value} depends
   * on it: a state, a digit, a disconnect code, "1" or "0" for muted, or an
   * audio route.
   */
  void onVoipEvent(String callId, int type, String value);
}
