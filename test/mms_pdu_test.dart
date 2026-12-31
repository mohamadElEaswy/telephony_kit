import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:telephony_kit/src/mms_pdu.dart';
import 'package:telephony_kit/telephony_kit.dart';

/// The message that MmsPduTest.java reads. If the format changes on purpose,
/// run `UPDATE_FIXTURE=1 flutter test test/mms_pdu_test.dart`.
Uint8List fixture() => encodeMms(
  to: ['+20 100 123 4567', 'friend@example.com'],
  transactionId: 'T1',
  date: DateTime.fromMillisecondsSinceEpoch(1700000000000),
  subject: 'صورة',
  text: 'مرحبا 👋',
  attachments: [
    MmsAttachment(
      contentType: 'image/jpeg',
      name: 'my photo.jpg',
      data: Uint8List.fromList(List.generate(300, (i) => i & 0xff)),
    ),
    MmsAttachment(
      contentType: 'text/x-vcard',
      data: utf8.encode('BEGIN:VCARD'),
    ),
  ],
);

void main() {
  test('encodes the message that the Java reader expects', () {
    final file = File('android/src/test/resources/mms_send_req.hex');
    final hex = [
      for (final b in fixture()) b.toRadixString(16).padLeft(2, '0'),
    ].join();
    if (Platform.environment['UPDATE_FIXTURE'] != null) {
      file.writeAsStringSync('$hex\n');
    }
    expect(hex, file.readAsStringSync().trim());
  });

  test('starts with the headers carriers require', () {
    final pdu = encodeMms(
      to: ['0100'],
      transactionId: 'T',
      date: DateTime.fromMillisecondsSinceEpoch(1700000000000),
      text: 'Hi',
    );
    expect(pdu.take(18), [
      0x8C, 0x80, // Send request
      0x98, 0x54, 0x00, // Transaction id "T"
      0x8D, 0x92, // Version 1.2
      0x85, 0x04, 0x65, 0x53, 0xF1, 0x00, // Date
      0x89, 0x01, 0x81, // From: filled in by the carrier
      0x97, 0x30, // To "0..."
    ]);
  });

  test('writes addresses', () {
    expect(mmsAddress('+20 (100) 123-4567'), '+201001234567/TYPE=PLMN');
    expect(mmsAddress('٠١٠٠'), '0100/TYPE=PLMN');
    expect(mmsAddress('a@b.com'), 'a@b.com');
    expect(mmsAddress('  '), '');
  });

  test('sends to each number once', () {
    final pdu = encodeMms(
      to: ['0100', '01 00'],
      transactionId: 'T',
      date: DateTime(2026),
    );
    final text = latin1.decode(pdu);
    expect('0100/TYPE=PLMN'.allMatches(text), hasLength(1));
  });

  test('needs a recipient', () {
    expect(
      () => encodeMms(to: [' '], transactionId: 'T', date: DateTime(2026)),
      throwsArgumentError,
    );
  });

  test('gives every attachment its own ASCII name', () {
    MmsAttachment file(String name) =>
        MmsAttachment(contentType: 'image/png', name: name, data: Uint8List(1));
    final text = latin1.decode(
      encodeMms(
        to: ['1'],
        transactionId: 'T',
        date: DateTime(2026),
        attachments: [file('a.png'), file('a.png'), file('صورة.png'), file('')],
      ),
    );
    for (final name in ['a.png', 'part1.png', '_.png', 'part3.png']) {
      expect(text, contains('src="$name"'));
    }
  });

  test('reads provider text', () {
    expect(decodeMmsProviderText(latin1.decode(utf8.encode('صورة'))), 'صورة');
    expect(decodeMmsProviderText('صورة'), 'صورة');
    expect(decodeMmsProviderText('Hello'), 'Hello');
    // Plain Latin-1 that is not UTF-8 stays as it is.
    expect(decodeMmsProviderText('caf\u00e9'), 'caf\u00e9');
  });
}
