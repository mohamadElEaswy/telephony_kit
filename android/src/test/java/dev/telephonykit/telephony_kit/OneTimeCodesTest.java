package dev.telephonykit.telephony_kit;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Keep the cases in step with test/one_time_code_test.dart. */
public class OneTimeCodesTest {
  @Test
  public void findsCodesNextToAKeyword() {
    assertEquals("123456", OneTimeCodes.find("Your code is 123456."));
    assertEquals("123456", OneTimeCodes.find("123-456 is your verification code"));
    assertEquals("4821", OneTimeCodes.find("OTP: 4821. Do not share it."));
  }

  @Test
  public void readsArabicTextAndDigits() {
    assertEquals("482913", OneTimeCodes.find("رمز التحقق الخاص بك هو ٤٨٢٩١٣"));
  }

  @Test
  public void ignoresMessagesWithoutACode() {
    assertEquals("", OneTimeCodes.find(null));
    assertEquals("", OneTimeCodes.find(""));
    assertEquals("", OneTimeCodes.find("See you at 1830"));
    assertEquals("", OneTimeCodes.find("Your code is on its way"));
    assertEquals("", OneTimeCodes.find("Security alert: call +20100123"));
  }
}
