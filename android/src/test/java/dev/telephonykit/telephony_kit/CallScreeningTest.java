package dev.telephonykit.telephony_kit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

@RunWith(RobolectricTestRunner.class)
public class CallScreeningTest {
  private Context context;

  @Before
  public void setUp() {
    context = RuntimeEnvironment.getApplication();
  }

  private void expectDecision(String number, int action, String reason) {
    assertArrayEquals(new Object[] {action, reason}, CallScreening.evaluate(context, number));
  }

  @Test
  public void allowsByDefault() {
    expectDecision("+201001234567", CallScreening.ACTION_ALLOW, "allowed");
    expectDecision("", CallScreening.ACTION_ALLOW, "allowed");
  }

  @Test
  public void blocksANumberInAnyFormat() {
    CallScreening.addBlockedNumber(context, "0100 123 4567");
    expectDecision("+201001234567", CallScreening.ACTION_REJECT, "blocked_number");
    expectDecision("01001234567", CallScreening.ACTION_REJECT, "blocked_number");
    expectDecision("01001234568", CallScreening.ACTION_ALLOW, "allowed");

    CallScreening.removeBlockedNumber(context, "01001234567");
    expectDecision("+201001234567", CallScreening.ACTION_ALLOW, "allowed");
  }

  @Test
  public void blocksAPrefix() {
    CallScreening.addBlockedPrefix(context, "+20900");
    CallScreening.setBlockedNumberAction(context, CallScreening.ACTION_SILENCE);
    expectDecision("+209001234", CallScreening.ACTION_SILENCE, "blocked_prefix");
    expectDecision("+201001234567", CallScreening.ACTION_ALLOW, "allowed");
  }

  @Test
  public void appliesTheHiddenNumberRule() {
    CallScreening.setHiddenNumberAction(context, CallScreening.ACTION_REJECT);
    expectDecision("", CallScreening.ACTION_REJECT, "hidden_number");
    expectDecision(null, CallScreening.ACTION_REJECT, "hidden_number");
  }

  @Test
  public void allowsUnknownCallersWithoutTheContactsPermission() {
    // Contacts can't be read, so nobody can be called "unknown".
    CallScreening.setUnknownCallerAction(context, CallScreening.ACTION_REJECT);
    expectDecision("+201001234567", CallScreening.ACTION_ALLOW, "allowed");
  }

  @Test
  public void doesNothingWhenTurnedOff() {
    CallScreening.addBlockedNumber(context, "01001234567");
    CallScreening.setEnabled(context, false);
    expectDecision("01001234567", CallScreening.ACTION_ALLOW, "disabled");
  }

  @Test
  public void comparesNumbers() {
    assertTrue(CallScreening.sameNumber("01001234567", "201001234567"));
    assertFalse(CallScreening.sameNumber("4567", "01001234567"));
    assertFalse(CallScreening.sameNumber("01001234567", "01001234568"));
    assertEquals("201001234567", CallScreening.digits("+20 (100) 123-4567"));
  }
}
