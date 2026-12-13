package dev.telephonykit.telephony_kit;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds a one-time code (OTP) in a message, for the "Copy code" button on new
 * message notifications. The same rules as {@code extractOneTimeCode} in
 * lib/src/analysis.dart: keep the two in step.
 */
final class OneTimeCodes {
  private OneTimeCodes() {}

  /** Words that mark a message as carrying a code (lower case). */
  private static final String[] KEYWORDS = {
    "code", "otp", "passcode", "password", "pin", "verification", "verify", "one-time",
    "one time", "2fa", "login", "sign in", "sign-in", "authenticat", "security",
    "رمز", "كود", "الكود", "كلمة المرور", "كلمة السر", "التحقق", "تحقق", "تفعيل", "تأكيد",
  };

  /** 4 to 8 digits, or two groups of 3 or 4 joined by a space or dash. */
  private static final Pattern CODE =
      Pattern.compile("(?<![0-9A-Za-z.,])(\\d{3,4}[- ]\\d{3,4}|\\d{4,8})(?![0-9A-Za-z]|[.,]\\d)");

  /** The code in {@code body} without separators, or an empty string. */
  static String find(String body) {
    if (body == null || body.isEmpty()) return "";
    String text = asciiDigits(body);
    String lower = text.toLowerCase(Locale.ROOT);
    int keyword = -1;
    for (String k : KEYWORDS) {
      int at = lower.indexOf(k);
      if (at >= 0 && (keyword < 0 || at < keyword)) keyword = at;
    }
    if (keyword < 0) return "";
    Matcher m = CODE.matcher(text);
    String first = "";
    while (m.find()) {
      String code = m.group(1).replace(" ", "").replace("-", "");
      if (code.length() < 4 || code.length() > 8) continue;
      if (m.start() > 0 && text.charAt(m.start() - 1) == '+') continue; // A phone number.
      if (m.start() >= keyword) return code;
      if (first.isEmpty()) first = code;
    }
    return first;
  }

  /** Arabic-Indic and Persian digits as ASCII digits. */
  static String asciiDigits(String s) {
    StringBuilder b = new StringBuilder(s.length());
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c >= '٠' && c <= '٩') c = (char) ('0' + (c - '٠'));
      else if (c >= '۰' && c <= '۹') c = (char) ('0' + (c - '۰'));
      b.append(c);
    }
    return b.toString();
  }
}
