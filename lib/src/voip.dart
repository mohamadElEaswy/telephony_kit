import 'dart:async';

import 'package:jni/jni.dart';
import 'package:jni_flutter/jni_flutter.dart' as jni_flutter;

import 'bindings.g.dart' as android;
import 'models.dart';

/// Shows your app's own internet calls (VoIP) in the phone's call screen,
/// next to normal calls. Get it from `TelephonyKit.instance.voip`.
///
/// Android shows the call and its buttons. Your app carries the sound, for
/// example with WebRTC, and connects to the other side:
///
/// 1. [registerAccount] once. The user turns the account on in the system
///    settings ([openAccountSettings]).
/// 2. [reportIncomingCall] when your server says that someone is calling,
///    or [startCall] to call someone.
/// 3. Listen to [events] and do what the user asks. Tell Android what
///    happens with [VoipCall.setActive] and [VoipCall.end].
///
/// The app must declare `TelephonyKitConnectionService` in its manifest (see
/// the README).
class TelephonyVoip {
  /// Use `TelephonyKit.instance.voip` instead.
  TelephonyVoip.internal();

  static const _service =
      'dev.telephonykit.telephony_kit.TelephonyKitConnectionService';

  /// The account id when you do not pass one.
  static const defaultAccountId = 'voip';

  android.Context get _context =>
      jni_flutter.androidApplicationContext.as(android.Context.type);

  android.TelecomManager get _telecom {
    final service = _context.getSystemService$1(
      android.Context.TELECOM_SERVICE,
    );
    if (service == null) {
      throw TelephonyException('This device cannot make calls.');
    }
    return service.as(android.TelecomManager.type, releaseOriginal: true);
  }

  static R _guard<R>(String action, R Function() body) {
    try {
      return body();
    } on JThrowable catch (e) {
      throw TelephonyException('$action failed: ${e.message}');
    }
  }

  android.PhoneAccountHandle _handle(String accountId) =>
      android.PhoneAccountHandle(
        android.ComponentName.new$1(_context, _service.toJString()),
        accountId.toJString(),
      );

  // ---------------------------------------------------------------------------
  // Account
  // ---------------------------------------------------------------------------

  /// Adds your app to the phone's calling accounts, or updates it. The
  /// system shows [label] and [description], and your app's icon.
  ///
  /// [address] is the user's own number or SIP address, if they have one.
  /// Android turns new accounts off: check [isAccountEnabled] and send the
  /// user to [openAccountSettings].
  void registerAccount({
    required String label,
    String description = '',
    String address = '',
    String accountId = defaultAccountId,
  }) => _guard('Registering the VoIP account', () {
    final builder = android.PhoneAccount$Builder.new$1(
      _handle(accountId),
      label.toJString().as(android.CharSequence.type),
    );
    builder.setCapabilities(android.PhoneAccount.CAPABILITY_CALL_PROVIDER);
    if (description.isNotEmpty) {
      builder.setShortDescription(
        description.toJString().as(android.CharSequence.type),
      );
    }
    if (address.isNotEmpty) builder.setAddress(_uri(address));
    for (final scheme in const ['tel', 'sip']) {
      builder.addSupportedUriScheme(scheme.toJString());
    }
    final icon = _context.applicationInfo?.icon ?? 0;
    if (icon != 0) {
      builder.setIcon(android.Icon.createWithResource(_context, icon));
    }
    _telecom.registerPhoneAccount(builder.build());
  });

  /// Removes the account, for example when the user signs out.
  void unregisterAccount({String accountId = defaultAccountId}) => _guard(
    'Removing the VoIP account',
    () => _telecom.unregisterPhoneAccount(_handle(accountId)),
  );

  /// Whether the user turned the account on in the system settings. Calls
  /// only work when it is on.
  bool isAccountEnabled({String accountId = defaultAccountId}) => _guard(
    'Reading the VoIP account',
    () => _telecom.getPhoneAccount(_handle(accountId))?.isEnabled ?? false,
  );

  /// Opens the system screen where the user turns calling accounts on.
  /// Returns false if the phone has no such screen.
  bool openAccountSettings() {
    try {
      final intent = android.Intent.new$3(
        android.TelecomManager.ACTION_CHANGE_PHONE_ACCOUNTS,
      );
      intent.addFlags(android.Intent.FLAG_ACTIVITY_NEW_TASK);
      _context.startActivity(intent);
      return true;
    } on JThrowable {
      return false;
    }
  }

  // ---------------------------------------------------------------------------
  // Calls
  // ---------------------------------------------------------------------------

  /// Rings the phone for a call that comes in through your server.
  ///
  /// [callId] is your own id for the call. [address] is a phone number or a
  /// SIP address such as `user@example.com`, and [name] is shown instead of
  /// it. Wait for [VoipCallAnswered] or [VoipCallEnded].
  ///
  /// Throws a [TelephonyException] if the account is not enabled. Sends
  /// [VoipCallRefused] if Android cannot take the call now.
  void reportIncomingCall({
    required String callId,
    required String address,
    String name = '',
    String accountId = defaultAccountId,
  }) => _guard('Reporting the call', () {
    _checkNewCall(callId, accountId);
    final extras = _extras(callId, name)
      ..putParcelable(
        android.TelecomManager.EXTRA_INCOMING_CALL_ADDRESS,
        _uri(address).as(android.Parcelable.type),
      );
    _telecom.addNewIncomingCall(_handle(accountId), extras);
  });

  /// Calls [address] through your app. Connect to the other side, then call
  /// [VoipCall.setActive] when they answer.
  ///
  /// Needs `TelephonyPermission.callPhone`. Throws a [TelephonyException] if
  /// the account is not enabled. Android sends emergency numbers to the SIM
  /// instead.
  void startCall({
    required String callId,
    required String address,
    String name = '',
    String accountId = defaultAccountId,
  }) => _guard('Starting the call', () {
    _checkNewCall(callId, accountId);
    final extras = android.Bundle()
      ..putParcelable(
        android.TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE,
        _handle(accountId).as(android.Parcelable.type),
      )
      ..putBundle(
        android.TelecomManager.EXTRA_OUTGOING_CALL_EXTRAS,
        _extras(callId, name),
      );
    _telecom.placeCall(_uri(address), extras);
  });

  void _checkNewCall(String callId, String accountId) {
    if (callId.isEmpty) throw TelephonyException('The call needs an id.');
    if (call(callId) != null) {
      throw TelephonyException('There already is a call with id $callId.');
    }
    if (!isAccountEnabled(accountId: accountId)) {
      throw TelephonyException(
        'The calling account is off. Call registerAccount, then ask the user '
        'to turn it on (openAccountSettings).',
      );
    }
  }

  static android.Bundle _extras(String callId, String name) => android.Bundle()
    ..putString(android.VoipCalls.EXTRA_ID, callId.toJString())
    ..putString(android.VoipCalls.EXTRA_NAME, name.toJString());

  static android.Uri _uri(String address) => android.Uri.fromParts(
    (address.contains('@') ? 'sip' : 'tel').toJString(),
    address.toJString(),
    null,
  )!;

  /// The app's current VoIP calls, oldest first.
  List<VoipCall> get calls => _guard('Reading VoIP calls', () {
    final ids = android.VoipCalls.ids;
    if (ids == null) return const [];
    return [
      for (var i = 0; i < ids.length; i++) ?call(ids[i]?.toDartString() ?? ''),
    ];
  });

  /// The call with this id as it is now, or null when it is over.
  VoipCall? call(String callId) => _guard('Reading a VoIP call', () {
    final row = android.VoipCalls.getInfo(callId.toJString());
    if (row == null) return null;
    return VoipCall.fromRow(callId, [
      for (var i = 0; i < row.length; i++) row[i]?.toDartString() ?? '',
    ]);
  });

  StreamController<VoipEvent>? _events;
  android.VoipEventListener? _listener;

  /// What happens with VoIP calls: the user answers, hangs up, mutes and so
  /// on. Start listening when the app starts. Events from before that are
  /// kept and sent first, for example when another app dialed a number
  /// through your account and Android opened your app.
  Stream<VoipEvent> get events {
    final existing = _events;
    if (existing != null) return existing.stream;
    late final StreamController<VoipEvent> controller;
    controller = StreamController<VoipEvent>.broadcast(
      onListen: () {
        final listener = android.VoipEventListener.implement(
          android.$VoipEventListener(
            onVoipEvent: (id, type, value) {
              final event = VoipEvent.fromAndroid(
                id?.toDartString() ?? '',
                type,
                value?.toDartString() ?? '',
              );
              if (event != null) controller.add(event);
            },
            onVoipEvent$async: true,
          ),
        );
        _listener = listener;
        android.VoipCalls.listener = listener;
      },
      onCancel: () {
        android.VoipCalls.listener = null;
        _listener?.release();
        _listener = null;
      },
    );
    _events = controller;
    return controller.stream;
  }
}

/// One of the app's own internet calls. See [TelephonyVoip].
///
/// The values are from when you read it. Get new ones with
/// [TelephonyVoip.call]. The methods return false when the call is over.
class VoipCall {
  const VoipCall({
    required this.id,
    required this.address,
    required this.name,
    required this.isIncoming,
    required this.state,
    required this.isMuted,
    required this.audioRoute,
  });

  /// Reads the values that `VoipCalls.getInfo` returns.
  factory VoipCall.fromRow(String id, List<String> row) => VoipCall(
    id: id,
    address: row[0],
    name: row[1],
    isIncoming: row[2] == '1',
    state: VoipCallState.fromValue(int.tryParse(row[3]) ?? -1),
    isMuted: row[4] == '1',
    audioRoute: AudioRoute.fromValue(int.tryParse(row[5]) ?? -1),
  );

  /// The id you gave the call, or one from the package when the user dialed
  /// in another app.
  final String id;

  /// The phone number or SIP address of the other side.
  final String address;

  /// The name on the call screen, or an empty string.
  final String name;

  /// Whether the other side called.
  final bool isIncoming;

  /// Ringing, active and so on.
  final VoipCallState state;

  /// Whether the user turned the microphone off. Stop sending sound.
  final bool isMuted;

  /// Where Android plays the sound.
  final AudioRoute audioRoute;

  /// Tells Android that both sides are connected. Call it when the other
  /// side answers, or after [VoipCallAnswered] when the sound works. Android
  /// ends an answered call with an error after 30 seconds without this.
  bool setActive() => android.VoipCalls.setActive(id.toJString());

  /// Tells Android that the call is on hold, or no longer on hold.
  bool setOnHold(bool hold) =>
      android.VoipCalls.setOnHold(id.toJString(), hold);

  /// Changes the name on the call screen.
  bool setName(String name) =>
      android.VoipCalls.setName(id.toJString(), name.toJString());

  /// Ends the call. Say why, so the call log is right: for example
  /// [VoipEndReason.missed] when the caller gave up while it was ringing.
  bool end([VoipEndReason reason = VoipEndReason.remote]) =>
      android.VoipCalls.end(id.toJString(), reason.value);

  @override
  String toString() => 'VoipCall($id, $state)';
}
