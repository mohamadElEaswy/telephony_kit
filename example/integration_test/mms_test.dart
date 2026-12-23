// Stores and reads an MMS on a device or emulator. Run it with
// tool/run_emulator_tests.sh, which makes the app the default SMS app.
//
// The emulator has no MMS server, so the message ends as "failed" there. The
// test only checks that it is stored correctly.
import 'dart:typed_data';
import 'dart:ui' as ui;

import 'package:flutter_test/flutter_test.dart';
import 'package:integration_test/integration_test.dart';
import 'package:telephony_kit/telephony_kit.dart';

/// A PNG of random-looking pixels, which cannot be compressed well.
Future<Uint8List> noisyPicture(int width, int height) async {
  final pixels = Uint8List(width * height * 4);
  var seed = 1;
  for (var i = 0; i < pixels.length; i++) {
    seed = (seed * 1103515245 + 12345) & 0x7fffffff;
    pixels[i] = i % 4 == 3 ? 255 : seed >> 16 & 0xff;
  }
  final buffer = await ui.ImmutableBuffer.fromUint8List(pixels);
  final codec = await ui.ImageDescriptor.raw(
    buffer,
    width: width,
    height: height,
    pixelFormat: ui.PixelFormat.rgba8888,
  ).instantiateCodec();
  final image = (await codec.getNextFrame()).image;
  final data = await image.toByteData(format: ui.ImageByteFormat.png);
  return data!.buffer.asUint8List();
}

void main() {
  IntegrationTestWidgetsFlutterBinding.ensureInitialized();
  final t = TelephonyKit.instance;

  testWidgets('stores a sent MMS and shrinks its picture', (tester) async {
    if (!t.isDefaultSmsApp) {
      markTestSkipped('Not the default SMS app');
      return;
    }
    final before = {for (final m in t.getMmsMessages(limit: 500)) m.id};

    await tester.runAsync(() async {
      final picture = await noisyPicture(1400, 900);
      expect(picture.length, greaterThan(t.mmsMaxMessageSize()));
      var error = '';
      final sending = t
          .sendMms(
            ['+15550001111', '+15550002222'],
            subject: 'صورة',
            text: 'مرحبا 👋',
            attachments: [
              MmsAttachment(
                contentType: 'image/png',
                name: 'photo.png',
                data: picture,
              ),
            ],
          )
          .catchError((Object e) => error = '$e');

      MmsMessage? stored;
      for (var i = 0; i < 100 && stored == null; i++) {
        await Future<void>.delayed(const Duration(milliseconds: 200));
        stored = t
            .getMmsMessages(limit: 10)
            .where((m) => !before.contains(m.id) && m.parts.length == 2)
            .firstOrNull;
      }
      expect(stored, isNotNull, reason: error);
      final message = stored!;
      expect(message.subject, 'صورة');
      expect(message.text, 'مرحبا 👋');
      expect(message.isIncoming, isFalse);
      expect(message.isDownloaded, isTrue);
      expect(message.addresses, ['+15550001111', '+15550002222']);

      final part = message.parts.singleWhere((p) => p.isImage);
      expect(part.contentType, 'image/jpeg');
      expect(part.name, 'photo.jpg');
      final data = t.getMmsPartData(part.id);
      // Read the limit again: it can change when Android loads the carrier's
      // settings.
      expect(data.length, inInclusiveRange(1000, t.mmsMaxMessageSize()));
      final codec = await ui.instantiateImageCodec(data);
      final image = (await codec.getNextFrame()).image;
      expect(image.width / image.height, closeTo(1400 / 900, 0.02));

      final threads = t.getSmsThreads(mmsLimit: 10);
      expect(threads.map((x) => x.threadId), contains(message.threadId));

      // Android can take minutes to give up without an MMS server.
      await sending.timeout(const Duration(seconds: 20), onTimeout: () {});
      // ignore: avoid_print
      print('MMS result: ${error.isEmpty ? 'sent or still sending' : error}');

      expect(t.deleteSmsThread(message.threadId), greaterThan(0));
    });
  });

  testWidgets('refuses a message that cannot be sent', (tester) async {
    await expectLater(
      t.sendMms(const [''], text: 'x'),
      throwsA(isA<TelephonyException>()),
    );
    await expectLater(
      t.sendMms(const ['123']),
      throwsA(isA<TelephonyException>()),
    );
    await expectLater(
      t.sendMms(
        const ['123'],
        attachments: [
          MmsAttachment(
            contentType: 'video/3gpp',
            data: Uint8List(t.mmsMaxMessageSize() + 1),
          ),
        ],
      ),
      throwsA(isA<TelephonyException>()),
    );
  });
}
