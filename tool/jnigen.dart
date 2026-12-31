// Regenerates the JNI bindings in lib/src/bindings.g.dart.
//
// Usage (from the package root, with ANDROID_SDK_ROOT set):
//   flutter pub get
//   dart run tool/jnigen.dart

import 'dart:io';

import 'package:jnigen/jnigen.dart';

/// Android framework members that the package uses. Everything else on these
/// classes is left out so the bindings stay small and only expose public,
/// stable APIs.
const _androidAllowList = <String, Set<String>>{
  'android.content.Context': {
    'getSystemService',
    'getContentResolver',
    'getPackageName',
    'getApplicationInfo',
    'checkSelfPermission',
    'startActivity',
    'TELECOM_SERVICE',
    'TELEPHONY_SERVICE',
    'TELEPHONY_SUBSCRIPTION_SERVICE',
    'ROLE_SERVICE',
  },
  'android.app.Activity': {'startActivityForResult'},
  'android.content.Intent': {
    '<init>',
    'addFlags',
    'putExtra',
    'ACTION_DIAL',
    'FLAG_ACTIVITY_NEW_TASK',
  },
  'android.net.Uri': {'parse', 'fromParts'},
  'android.os.Build\$VERSION': {'SDK_INT'},
  'android.app.role.RoleManager': {
    'isRoleAvailable',
    'isRoleHeld',
    'createRequestRoleIntent',
    'ROLE_DIALER',
    'ROLE_CALL_SCREENING',
  },
  'android.telecom.TelecomManager': {
    'placeCall',
    'getDefaultDialerPackage',
    'isInCall',
    'endCall',
    'getCallCapablePhoneAccounts',
    'silenceRinger',
    'acceptRingingCall',
    'registerPhoneAccount',
    'unregisterPhoneAccount',
    'getPhoneAccount',
    'addNewIncomingCall',
    'ACTION_CHANGE_PHONE_ACCOUNTS',
    'EXTRA_INCOMING_CALL_ADDRESS',
    'EXTRA_OUTGOING_CALL_EXTRAS',
    'ACTION_CHANGE_DEFAULT_DIALER',
    'EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME',
    'EXTRA_PHONE_ACCOUNT_HANDLE',
  },
  'android.telephony.TelephonyManager': {
    'getNetworkOperatorName',
    'getNetworkOperator',
    'getNetworkCountryIso',
    'getSimOperatorName',
    'getSimCountryIso',
    'getSimState',
    'getPhoneType',
    'isNetworkRoaming',
    'isVoiceCapable',
    'getPhoneCount',
    'getActiveModemCount',
    'getVoiceMailNumber',
  },
  'android.telephony.SubscriptionManager': {'getActiveSubscriptionInfoList'},
  'android.telephony.SubscriptionInfo': {
    'getSubscriptionId',
    'getSimSlotIndex',
    'getDisplayName',
    'getCarrierName',
    'getCountryIso',
    'isEmbedded',
  },
  'android.content.ContentResolver': {
    'query',
    'insert',
    'delete',
    'update',
    'openInputStream',
  },
  // Pictures in MMS: scale, turn and compress them.
  'android.graphics.BitmapFactory': {'decodeByteArray'},
  'android.graphics.BitmapFactory\$Options': {
    '<init>',
    'inJustDecodeBounds',
    'inSampleSize',
    'outWidth',
    'outHeight',
  },
  'android.graphics.Bitmap': {
    'createBitmap',
    'compress',
    'getWidth',
    'getHeight',
    'recycle',
  },
  'android.graphics.Bitmap\$CompressFormat': {'JPEG'},
  'android.graphics.Matrix': {'<init>', 'postScale', 'postRotate'},
  'android.media.ExifInterface': {'<init>', 'getAttributeInt'},
  'java.io.InputStream': {'read', 'close'},
  'java.io.OutputStream': <String>{},
  'java.io.ByteArrayInputStream': {'<init>'},
  'java.io.ByteArrayOutputStream': {'<init>', 'toByteArray'},
  'android.content.ContentValues': {'<init>', 'put'},
  'android.provider.BlockedNumberContract': {
    'canCurrentUserBlockNumbers',
    'isBlocked',
    'unblock',
  },
  'android.database.Cursor': {
    'moveToNext',
    'getColumnIndex',
    'getString',
    'getLong',
    'getInt',
    'isNull',
    'close',
  },
  'android.provider.CallLog\$Calls': {
    'CONTENT_URI',
    'NUMBER',
    'CACHED_NAME',
    'TYPE',
    'DATE',
    'DURATION',
    'INCOMING_TYPE',
    'OUTGOING_TYPE',
    'MISSED_TYPE',
    'VOICEMAIL_TYPE',
    'REJECTED_TYPE',
    'BLOCKED_TYPE',
    'DEFAULT_SORT_ORDER',
  },
  'android.telecom.PhoneAccountHandle': {'<init>', 'getId'},
  // VoIP accounts.
  'android.telecom.PhoneAccount': {'isEnabled', 'CAPABILITY_CALL_PROVIDER'},
  'android.telecom.PhoneAccount\$Builder': {
    '<init>',
    'setAddress',
    'setCapabilities',
    'setShortDescription',
    'setIcon',
    'addSupportedUriScheme',
    'build',
  },
  'android.content.ComponentName': {'<init>'},
  'android.content.pm.ApplicationInfo': <String>{},
  'android.content.pm.PackageItemInfo': {'icon'},
  'android.os.BaseBundle': {'putString'},
  'android.graphics.drawable.Icon': {'createWithResource'},
  'android.os.Bundle': {'<init>', 'putParcelable', 'putBundle'},
  'android.os.Parcelable': <String>{},
  'android.provider.Settings': {
    'canDrawOverlays',
    'ACTION_MANAGE_OVERLAY_PERMISSION',
  },
  'android.text.format.DateFormat': {'is24HourFormat'},
  'android.telephony.PhoneNumberUtils': {
    'formatNumber',
    'formatNumberToE164',
    'normalizeNumber',
    'areSamePhoneNumber',
    'isGlobalPhoneNumber',
  },
  // As-you-type formatting: the watcher wraps Android's own libphonenumber
  // AsYouTypeFormatter, which is not public on its own.
  'android.telephony.PhoneNumberFormattingTextWatcher': {
    '<init>',
    'afterTextChanged',
  },
  'android.text.SpannableStringBuilder': {'<init>'},
  'android.text.Selection': {'setSelection'},
  'android.media.RingtoneManager': {
    '<init>',
    'setType',
    'getCursor',
    'getRingtoneUri',
    'getActualDefaultRingtoneUri',
    'getRingtone',
    'TYPE_RINGTONE',
    'TITLE_COLUMN_INDEX',
  },
  'android.media.Ringtone': {'getTitle', 'play', 'stop', 'isPlaying'},
  'java.util.TimeZone': {
    'getDefault',
    'getID',
    'getDisplayName',
    'getOffset',
    'getRawOffset',
    'useDaylightTime',
    'SHORT',
    'LONG',
  },
};

const _ownPackage = 'dev.telephonykit.telephony_kit.';

/// Classes in the package that only Android calls, so they get no bindings.
const _systemOnly = {
  '${_ownPackage}TelephonyKitInCallService',
  '${_ownPackage}TelephonyKitCallScreeningService',
  '${_ownPackage}CallActionReceiver',
  '${_ownPackage}TelephonyKitMissedCallReceiver',
  '${_ownPackage}CallActionActivity',
  '${_ownPackage}CallReturn',
  '${_ownPackage}NotificationIcons',
  '${_ownPackage}TelephonyKitSmsDeliverReceiver',
  '${_ownPackage}TelephonyKitMmsReceiver',
  '${_ownPackage}MmsFileProvider',
  '${_ownPackage}MmsResultReceiver',
  '${_ownPackage}TelephonyKitConnectionService',
  '${_ownPackage}TelephonyKitRespondViaMessageService',
};

final class _AllowListVisitor extends Visitor {
  _AllowListVisitor() : super.base();

  Set<String>? _allowed;

  @override
  void visitClass(ClassDecl c) {
    if (_systemOnly.contains(c.binaryName)) {
      // Only the system talks to these; Dart uses CallManager and friends.
      c.isIncluded = false;
      _allowed = const {};
      return;
    }
    if (c.binaryName.startsWith(_ownPackage)) {
      _allowed = null; // Bind everything public in our own classes.
      return;
    }
    final allowed = _androidAllowList[c.binaryName];
    if (allowed == null) {
      // Nested or helper classes pulled in by an outer class (for example
      // Build.VERSION_CODES) are not needed.
      c.isIncluded = false;
      _allowed = const {};
      return;
    }
    _allowed = allowed;
  }

  @override
  void visitMethod(Method method) {
    final allowed = _allowed;
    if (allowed == null) return;
    final key = method.isConstructor ? '<init>' : method.originalName;
    method.isIncluded = allowed.contains(key);
  }

  @override
  void visitField(Field field) {
    final allowed = _allowed;
    if (allowed == null) return;
    field.isIncluded = allowed.contains(field.originalName);
  }
}

Uri _sdkRoot() {
  final env = Platform.environment;
  final path = env['ANDROID_SDK_ROOT'] ?? env['ANDROID_HOME'];
  if (path == null || path.isEmpty) {
    stderr.writeln(
      'Set ANDROID_SDK_ROOT (or ANDROID_HOME) to your Android SDK.',
    );
    exit(1);
  }
  return Uri.directory(path);
}

void main() async {
  final packageRoot = Platform.script.resolve('../');

  final generator = JniGenerator(
    input: Input(
      classes: [
        'dev.telephonykit.telephony_kit',
        'android.content.Context',
        'android.app.Activity',
        'android.content.Intent',
        'android.net.Uri',
        'android.os.Build',
        'android.os.Bundle',
        'android.os.Parcelable',
        'android.app.role.RoleManager',
        'android.telecom.TelecomManager',
        'android.telecom.PhoneAccountHandle',
        'android.telecom.PhoneAccount',
        'android.content.ComponentName',
        'android.content.pm.ApplicationInfo',
        'android.content.pm.PackageItemInfo',
        'android.os.BaseBundle',
        'android.graphics.drawable.Icon',
        'android.telephony.TelephonyManager',
        'android.telephony.SubscriptionManager',
        'android.telephony.SubscriptionInfo',
        'android.content.ContentResolver',
        'android.database.Cursor',
        'android.provider.CallLog',
        'android.content.ContentValues',
        'android.provider.BlockedNumberContract',
        'android.provider.Settings',
        'android.text.format.DateFormat',
        'android.telephony.PhoneNumberUtils',
        'android.telephony.PhoneNumberFormattingTextWatcher',
        'android.text.SpannableStringBuilder',
        'android.text.Selection',
        'android.media.RingtoneManager',
        'android.media.Ringtone',
        'android.media.ExifInterface',
        'android.graphics.BitmapFactory',
        'android.graphics.Bitmap',
        'android.graphics.Matrix',
        'java.io.InputStream',
        'java.io.OutputStream',
        'java.io.ByteArrayInputStream',
        'java.io.ByteArrayOutputStream',
        'java.util.TimeZone',
      ],
      sourcePath: [packageRoot.resolve('android/src/main/java/')],
      androidSdk: AndroidSdk(versions: [36, 35], sdkRoot: _sdkRoot()),
    ),
    output: Output(
      dart: DartOutput(
        path: packageRoot.resolve('lib/src/bindings.g.dart'),
        structure: OutputStructure.singleFile,
      ),
      preamble:
          '// Generated by tool/jnigen.dart. Do not edit by hand.\n'
          '// ignore_for_file: type=lint, unused_element, unused_field, '
          'unused_import\n',
    ),
    visitors: [_AllowListVisitor()],
  );

  await generator.generate();
}
