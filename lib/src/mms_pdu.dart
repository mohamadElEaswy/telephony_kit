import 'dart:convert';
import 'dart:typed_data';

import 'analysis.dart' show asciiDigits;
import 'models.dart';

/// Encodes an MMS in the binary format carriers use (OMA MMS Encapsulation,
/// `M-Send.req`). The reader for received messages is `MmsPdu.java`, because
/// MMS can arrive while Flutter is not running.
///
/// [transactionId] must be ASCII. Throws [ArgumentError] without recipients.
Uint8List encodeMms({
  required List<String> to,
  required String transactionId,
  required DateTime date,
  String subject = '',
  String text = '',
  List<MmsAttachment> attachments = const [],
}) {
  final recipients = {
    for (final r in to) mmsAddress(r),
  }.where((r) => r.isNotEmpty).toList();
  if (recipients.isEmpty) {
    throw ArgumentError.value(to, 'to', 'Add at least one number');
  }
  final parts = _parts(text, attachments);
  final w = _Writer()
    ..bytes([0x8C, 0x80]) // Message type: send request
    ..byte(0x98)
    ..text(transactionId)
    ..bytes([0x8D, 0x92]) // MMS version 1.2
    ..byte(0x85)
    ..longInteger(date.millisecondsSinceEpoch ~/ 1000)
    ..bytes([0x89, 0x01, 0x81]); // From: the carrier fills in the number
  for (final r in recipients) {
    w
      ..byte(0x97)
      ..encodedString(r);
  }
  if (subject.isNotEmpty) {
    w
      ..byte(0x96)
      ..encodedString(subject);
  }
  w
    ..bytes([0x8A, 0x80]) // Class: personal
    ..bytes([0x86, 0x81]) // No delivery report
    ..bytes([0x90, 0x81]) // No read report
    ..byte(0x84)
    // multipart/related, which starts with the SMIL layout.
    ..sized(
      _Writer()
        ..byte(0xB3)
        ..byte(0x8A)
        ..text('<smil>')
        ..byte(0x89)
        ..text('application/smil'),
    )
    ..uintvar(parts.length);
  for (final p in parts) {
    final headers = _Writer()..contentType(p.contentType, p.name, p.isText);
    headers
      ..byte(0xC0) // Content id, a quoted string
      ..byte(0x22)
      ..text('<${p.id}>')
      ..byte(0x8E) // Content location
      ..text(p.name);
    w
      ..uintvar(headers.length)
      ..uintvar(p.data.length)
      ..bytes(headers.take())
      ..bytes(p.data);
  }
  return w.take();
}

/// A recipient as MMS needs it: `+20 100` becomes `+20100/TYPE=PLMN`, and an
/// email address stays the same. Empty if there is nothing to dial.
String mmsAddress(String recipient) {
  final value = recipient.trim();
  if (value.contains('@')) return value;
  final digits = asciiDigits(value).replaceAll(RegExp(r'[^0-9+*#]'), '');
  return digits.isEmpty ? '' : '$digits/TYPE=PLMN';
}

class _Part {
  _Part(this.id, this.name, this.contentType, this.data);

  final String id;
  final String name;
  final String contentType;
  final List<int> data;

  bool get isText => contentType == 'text/plain';
}

List<_Part> _parts(String text, List<MmsAttachment> attachments) {
  final names = <String>{'smil.xml', 'text.txt'};
  final parts = [
    if (text.isNotEmpty)
      _Part('text', 'text.txt', 'text/plain', utf8.encode(text)),
    for (final (i, a) in attachments.indexed)
      _Part(
        'part$i',
        _uniqueName(a, i, names),
        a.contentType.trim().toLowerCase(),
        a.data,
      ),
  ];
  return [
    _Part('smil', 'smil.xml', 'application/smil', utf8.encode(_smil(parts))),
    ...parts,
  ];
}

/// Many phones only accept plain ASCII file names.
String _uniqueName(MmsAttachment a, int index, Set<String> used) {
  var name = a.name.replaceAll(RegExp(r'[^A-Za-z0-9._-]+'), '_');
  if (name.isEmpty || name.startsWith('.') || !used.add(name)) {
    final dot = name.lastIndexOf('.');
    final extension = dot >= 0
        ? name.substring(dot)
        : '.${a.contentType.split('/').last.replaceAll(RegExp('[^A-Za-z0-9]'), '')}';
    name = 'part$index$extension';
    used.add(name);
  }
  return name;
}

/// The layout: one page for each picture or file, with the text on the first.
String _smil(List<_Part> parts) {
  final text = parts.where((p) => p.id == 'text').firstOrNull;
  final media = [
    for (final p in parts)
      if (p.id != 'text')
        if (p.contentType.split('/').first case final kind
            when const {'image', 'video', 'audio', 'text'}.contains(kind))
          '<${kind == 'image' ? 'img' : kind} src="${p.name}"'
              '${kind == 'audio' ? '' : ' region="${kind == 'text' ? 'Text' : 'Image'}"'}/>'
        else
          '<ref src="${p.name}"/>',
  ];
  final textTag = text == null
      ? ''
      : '<text src="${text.name}" region="Text"/>';
  final pages = media.isEmpty ? [''] : media;
  return '<smil><head><layout><root-layout/>'
      '<region id="Image" top="0" left="0" height="80%" width="100%" fit="meet"/>'
      '<region id="Text" top="80%" left="0" height="20%" width="100%" fit="scroll"/>'
      '</layout></head><body>'
      '${[for (final (i, m) in pages.indexed) '<par dur="5000ms">$m${i == 0 ? textTag : ''}</par>'].join()}'
      '</body></smil>';
}

/// Writes WSP values.
class _Writer {
  final _out = BytesBuilder();

  int get length => _out.length;

  Uint8List take() => _out.takeBytes();

  void byte(int value) => _out.addByte(value);

  void bytes(List<int> values) => _out.add(values);

  /// Text that ends with a zero byte.
  void text(String value) {
    final encoded = utf8.encode(value.replaceAll('\u0000', ''));
    // A first byte above 0x7f would read as a number, so quote it.
    if (encoded.isNotEmpty && encoded.first > 0x7f) byte(0x7f);
    bytes(encoded);
    byte(0);
  }

  void uintvar(int value) {
    final groups = [value & 0x7f];
    for (var v = value >> 7; v > 0; v >>= 7) {
      groups.add((v & 0x7f) | 0x80);
    }
    bytes(groups.reversed.toList());
  }

  void longInteger(int value) {
    final big = <int>[];
    for (var v = value; v > 0; v >>= 8) {
      big.add(v & 0xff);
    }
    if (big.isEmpty) big.add(0);
    byte(big.length);
    bytes(big.reversed.toList());
  }

  /// A value with its length in front.
  void sized(_Writer value) {
    if (value.length <= 30) {
      byte(value.length);
    } else {
      byte(31);
      uintvar(value.length);
    }
    bytes(value.take());
  }

  /// ASCII as plain text, anything else as UTF-8 with its character set.
  void encodedString(String value) {
    if (value.codeUnits.every((c) => c > 0x1f && c < 0x7f)) {
      text(value);
    } else {
      sized(
        _Writer()
          ..byte(0xEA) // UTF-8
          ..text(value),
      );
    }
  }

  void contentType(String type, String name, bool isText) {
    final value = _Writer();
    final known = _knownTypes[type];
    known == null ? value.text(type) : value.byte(0x80 | known);
    if (isText) value.bytes([0x81, 0xEA]); // Character set: UTF-8
    value
      ..byte(0x85) // Name
      ..text(name);
    sized(value);
  }
}

/// The WSP numbers of common types. Other types are written as text.
const _knownTypes = {
  'text/plain': 0x03,
  'image/gif': 0x1D,
  'image/jpeg': 0x1E,
  'image/png': 0x20,
};

/// Android keeps some MMS texts (subjects, file names) as UTF-8 bytes
/// written as Latin-1 characters. This returns the real text.
String decodeMmsProviderText(String value) {
  if (value.codeUnits.any((c) => c > 0xff)) return value;
  try {
    return utf8.decode(latin1.encode(value));
  } on FormatException {
    return value;
  }
}
