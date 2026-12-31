# Dart finds these classes by name through JNI. R8 cannot see that, so it
# would remove or rename them in release builds.
-keep class dev.telephonykit.telephony_kit.** { *; }
