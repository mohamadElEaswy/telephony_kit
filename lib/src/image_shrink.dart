import 'dart:isolate';
import 'dart:math' as math;
import 'dart:typed_data';

import 'package:jni/jni.dart';

import 'bindings.g.dart' as android;

/// Makes a picture smaller until it is at most [maxBytes], as a JPEG that is
/// the right way up. Returns null if Android cannot read the picture or it
/// cannot get that small.
Uint8List? shrinkImage(Uint8List image, int maxBytes) {
  final source = image.toJByteArray();
  final bounds = android.BitmapFactory$Options()..inJustDecodeBounds = true;
  android.BitmapFactory.decodeByteArray$1(source, 0, image.length, bounds);
  final largest = math.max(bounds.outWidth, bounds.outHeight);
  if (largest <= 0) return null;

  // Read large photos at 1/2, 1/4... size to save memory.
  var sample = 1;
  while (largest ~/ (sample * 2) >= _maxSide) {
    sample *= 2;
  }
  final options = android.BitmapFactory$Options()..inSampleSize = sample;
  final bitmap = android.BitmapFactory.decodeByteArray$1(
    source,
    0,
    image.length,
    options,
  );
  if (bitmap == null) return null;
  final rotation = _rotation(source);
  try {
    var side = math.min(math.max(bitmap.width, bitmap.height), _maxSide);
    while (side >= 160) {
      final scaled = _transform(bitmap, side, rotation);
      if (scaled == null) return null;
      try {
        for (final quality in const [85, 70, 55]) {
          final out = _jpeg(scaled, quality);
          if (out != null && out.length <= maxBytes) return out;
        }
      } finally {
        // createBitmap returns the same object when nothing changes.
        if (scaled != bitmap) scaled.recycle();
      }
      side = side * 3 ~/ 4;
    }
    return null;
  } finally {
    bitmap.recycle();
  }
}

/// [shrinkImage] in the background, so the app does not freeze.
Future<Uint8List?> shrinkImageInBackground(Uint8List image, int maxBytes) =>
    Isolate.run(() => shrinkImage(image, maxBytes));

const _maxSide = 1600;

android.Bitmap? _transform(android.Bitmap bitmap, int side, int rotation) {
  final width = bitmap.width;
  final height = bitmap.height;
  final scale = side / math.max(width, height);
  final matrix = android.Matrix();
  if (scale < 1) matrix.postScale(scale, scale);
  if (rotation != 0) matrix.postRotate(rotation.toDouble());
  return android.Bitmap.createBitmap$2(
    bitmap,
    0,
    0,
    width,
    height,
    matrix,
    true,
  );
}

Uint8List? _jpeg(android.Bitmap bitmap, int quality) {
  final stream = android.ByteArrayOutputStream();
  final ok = bitmap.compress(
    android.Bitmap$CompressFormat.JPEG,
    quality,
    stream.as(android.OutputStream.type),
  );
  return ok ? stream.toByteArray()?.toUint8List() : null;
}

/// How many degrees to turn the photo, from its EXIF data.
int _rotation(JByteArray source) {
  try {
    final exif = android.ExifInterface.new$2(
      android.ByteArrayInputStream(source).as(android.InputStream.type),
    );
    return switch (exif.getAttributeInt('Orientation'.toJString(), 1)) {
      3 => 180,
      6 => 90,
      8 => 270,
      _ => 0,
    };
  } on JThrowable {
    return 0; // No EXIF data.
  }
}

/// Copies bytes between Dart and Java.
extension BytesToJava on Uint8List {
  JByteArray toJByteArray() => JByteArray(length)..setRange(0, length, this);
}

/// Copies bytes between Java and Dart, and releases the Java array.
extension BytesToDart on JByteArray {
  Uint8List toUint8List() {
    try {
      if (length == 0) return Uint8List(0);
      final signed = getRange(0, length);
      return Uint8List.fromList(
        signed.buffer.asUint8List(signed.offsetInBytes, signed.length),
      );
    } finally {
      release();
    }
  }
}
