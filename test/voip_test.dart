import 'package:flutter_test/flutter_test.dart';
import 'package:telephony_kit/telephony_kit.dart';

void main() {
  test('reads events from Java', () {
    VoipEvent? event(int type, [String value = '']) =>
        VoipEvent.fromAndroid('a', type, value);

    expect(
      event(0, '1'),
      isA<VoipCallAdded>()
          .having((e) => e.callId, 'callId', 'a')
          .having((e) => e.isIncoming, 'isIncoming', isTrue),
    );
    expect(
      event(1, '4'),
      isA<VoipCallStateChanged>().having(
        (e) => e.state,
        'state',
        VoipCallState.active,
      ),
    );
    expect(event(2), isA<VoipCallAnswered>());
    expect(
      event(3, '6'),
      isA<VoipCallEnded>().having(
        (e) => e.reason,
        'reason',
        VoipEndReason.rejected,
      ),
    );
    expect(
      event(4, '#'),
      isA<VoipDigitPressed>().having((e) => e.digit, 'digit', '#'),
    );
    expect(
      event(5, '1'),
      isA<VoipMuteChanged>().having((e) => e.isMuted, 'isMuted', isTrue),
    );
    expect(
      event(6, '8'),
      isA<VoipAudioRouteChanged>().having(
        (e) => e.route,
        'route',
        AudioRoute.speaker,
      ),
    );
    expect(event(7), isA<VoipCallRefused>());
    expect(event(99), isNull);
  });

  test('reads a call from Java', () {
    final call = VoipCall.fromRow('a', ['+2010', 'Mona', '1', '2', '0', '1']);
    expect(call.address, '+2010');
    expect(call.name, 'Mona');
    expect(call.isIncoming, isTrue);
    expect(call.state, VoipCallState.ringing);
    expect(call.isMuted, isFalse);
    expect(call.audioRoute, AudioRoute.earpiece);
  });

  test('maps unknown values', () {
    expect(VoipCallState.fromValue(1), VoipCallState.connecting);
    expect(VoipCallState.fromValue(42), VoipCallState.unknown);
    expect(VoipEndReason.fromValue(42), VoipEndReason.other);
  });
}
