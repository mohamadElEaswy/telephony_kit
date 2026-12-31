// Runs VoIP calls through Android's call service on an emulator. Run it with
// tool/run_emulator_tests.sh, which turns the calling account on and makes
// the app the default phone app, so the test can press the call buttons.
import 'dart:async';

import 'package:flutter_test/flutter_test.dart';
import 'package:integration_test/integration_test.dart';
import 'package:telephony_kit/telephony_kit.dart';

const _account = 'emulator-test';

Future<void> until(
  bool Function() done,
  String what, {
  int seconds = 20,
}) async {
  for (var i = 0; i < seconds * 10; i++) {
    if (done()) return;
    await Future<void>.delayed(const Duration(milliseconds: 100));
  }
  fail('Timed out: $what');
}

void main() {
  IntegrationTestWidgetsFlutterBinding.ensureInitialized();
  final t = TelephonyKit.instance;
  final voip = t.voip;
  final events = <VoipEvent>[];
  late StreamSubscription<VoipEvent> subscription;
  var ready = false;

  setUpAll(() async {
    subscription = voip.events.listen(events.add);
    t.launchAppOnIncomingCall = false;
    if (!t.isDefaultDialer) return;
    voip.registerAccount(label: 'Test VoIP', accountId: _account);
    await until(
      () => voip.isAccountEnabled(accountId: _account),
      'the account is turned on',
      seconds: 30,
    );
    ready = true;
  });

  setUp(events.clear);

  tearDownAll(() async {
    for (final c in voip.calls) {
      c.end();
    }
    voip.unregisterAccount(accountId: _account);
    await subscription.cancel();
  });

  PhoneCall phoneCall(String number) =>
      t.calls.singleWhere((c) => c.number == number);

  testWidgets('answer, hold and hang up an incoming call', (tester) async {
    if (!ready) return markTestSkipped('Not the default phone app');
    await tester.runAsync(() async {
      voip.reportIncomingCall(
        callId: 'in',
        address: '+15550003333',
        name: 'Mona',
        accountId: _account,
      );
      await until(
        () => t.calls.any((c) => c.state == CallState.ringing),
        'the phone rings',
      );
      expect(voip.call('in')?.state, VoipCallState.ringing);
      expect(voip.call('in')?.name, 'Mona');

      phoneCall('+15550003333').answer();
      await until(
        () => events.any((e) => e is VoipCallAnswered),
        'the app hears about the answer',
      );
      expect(voip.call('in')!.setActive(), isTrue);
      await until(
        () => phoneCall('+15550003333').state == CallState.active,
        'the call is active',
      );

      phoneCall('+15550003333').hold();
      await until(
        () => voip.call('in')?.state == VoipCallState.onHold,
        'the call is on hold',
      );
      phoneCall('+15550003333').unhold();
      await until(
        () => voip.call('in')?.state == VoipCallState.active,
        'the call goes on',
      );

      phoneCall('+15550003333').hangUp();
      await until(() => voip.calls.isEmpty, 'the call is over');
      await until(() => events.any((e) => e is VoipCallEnded), 'end event');
      expect(
        events.whereType<VoipCallEnded>().single.reason,
        VoipEndReason.local,
      );
      await until(() => t.calls.isEmpty, 'Android removed the call');
    });
  });

  testWidgets('decline an incoming call', (tester) async {
    if (!ready) return markTestSkipped('Not the default phone app');
    await tester.runAsync(() async {
      voip.reportIncomingCall(
        callId: 'declined',
        address: 'mona@example.com',
        accountId: _account,
      );
      await until(
        () => t.calls.any((c) => c.state == CallState.ringing),
        'the phone rings',
      );
      t.calls.single.reject();
      await until(() => events.any((e) => e is VoipCallEnded), 'end event');
      expect(
        events.whereType<VoipCallEnded>().single.reason,
        VoipEndReason.rejected,
      );
      await until(() => t.calls.isEmpty, 'Android removed the call');
    });
  });

  testWidgets('start a call that the other side answers and ends', (
    tester,
  ) async {
    if (!ready) return markTestSkipped('Not the default phone app');
    await tester.runAsync(() async {
      voip.startCall(
        callId: 'out',
        address: '+15550004444',
        accountId: _account,
      );
      await until(
        () => voip.call('out')?.state == VoipCallState.dialing,
        'the call starts',
      );
      expect(events.whereType<VoipCallAdded>().single.isIncoming, isFalse);
      voip.call('out')!.setActive();
      await until(
        () => phoneCall('+15550004444').state == CallState.active,
        'the call is active',
      );
      voip.call('out')!.end();
      await until(() => t.calls.isEmpty, 'the call is over');
      expect(voip.calls, isEmpty);
    });
  });

  testWidgets('explains that the account is off', (tester) async {
    expect(
      () => voip.reportIncomingCall(
        callId: 'x',
        address: '1',
        accountId: 'not-registered',
      ),
      throwsA(isA<TelephonyException>()),
    );
  });
}
