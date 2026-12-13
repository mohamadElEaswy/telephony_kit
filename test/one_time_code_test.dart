import 'package:flutter_test/flutter_test.dart';
import 'package:telephony_kit/telephony_kit.dart';

void main() {
  group('extractOneTimeCode', () {
    test('finds a code after a keyword', () {
      expect(extractOneTimeCode('Your verification code is 482913.'), '482913');
      expect(
        extractOneTimeCode('G-123456 is your Google verification code.'),
        '123456',
      );
      expect(extractOneTimeCode('OTP: 4821 valid for 5 minutes'), '4821');
    });

    test('joins split codes', () {
      expect(extractOneTimeCode('Your code: 123-456'), '123456');
      expect(extractOneTimeCode('Login code 123 456'), '123456');
    });

    test('reads Arabic messages and digits', () {
      expect(extractOneTimeCode('رمز التحقق الخاص بك هو ٤٨٢٩١٣'), '482913');
      expect(extractOneTimeCode('كود التفعيل: 5521'), '5521');
    });

    test('ignores messages without a keyword', () {
      expect(extractOneTimeCode('You paid 1500 EGP at 2024 store'), isNull);
      expect(extractOneTimeCode('See you at 1830'), isNull);
      expect(extractOneTimeCode(''), isNull);
    });

    test('skips amounts, decimals and phone numbers', () {
      expect(
        extractOneTimeCode('Code 7731. Call +201012345678 for help'),
        '7731',
      );
      expect(
        extractOneTimeCode('Security alert: 1,250.00 spent. PIN 9087'),
        '9087',
      );
      expect(extractOneTimeCode('Your code is 12'), isNull);
    });

    test('asciiDigits converts Eastern digits', () {
      expect(asciiDigits('٠١٢٣٤٥٦٧٨٩ ۰۹'), '0123456789 09');
    });
  });
}
