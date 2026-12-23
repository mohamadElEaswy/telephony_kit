package dev.telephonykit.telephony_kit;

import android.telecom.Connection;
import android.telecom.ConnectionRequest;
import android.telecom.ConnectionService;
import android.telecom.PhoneAccountHandle;

/**
 * Puts the app's own VoIP calls in the system call screen. Android starts it
 * for each call on an account registered with {@code registerVoipAccount}.
 * Declared by the app, protected by {@code BIND_TELECOM_CONNECTION_SERVICE}.
 */
public final class TelephonyKitConnectionService extends ConnectionService {
  @Override
  public Connection onCreateIncomingConnection(
      PhoneAccountHandle account, ConnectionRequest request) {
    return VoipCalls.create(this, request, true);
  }

  @Override
  public Connection onCreateOutgoingConnection(
      PhoneAccountHandle account, ConnectionRequest request) {
    return VoipCalls.create(this, request, false);
  }

  @Override
  public void onCreateIncomingConnectionFailed(
      PhoneAccountHandle account, ConnectionRequest request) {
    VoipCalls.refused(request);
  }

  @Override
  public void onCreateOutgoingConnectionFailed(
      PhoneAccountHandle account, ConnectionRequest request) {
    VoipCalls.refused(request);
  }
}
