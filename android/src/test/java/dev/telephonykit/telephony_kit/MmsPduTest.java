package dev.telephonykit.telephony_kit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

public class MmsPduTest {
  static final long NOW = 1_700_000_000L;

  static byte[] hex(String text) {
    String s = text.replaceAll("\\s", "");
    byte[] out = new byte[s.length() / 2];
    for (int i = 0; i < out.length; i++) {
      out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
    }
    return out;
  }

  static byte[] ascii(String text) {
    return text.getBytes(StandardCharsets.US_ASCII);
  }

  static byte[] join(byte[]... chunks) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    for (byte[] c : chunks) out.write(c, 0, c.length);
    return out.toByteArray();
  }

  /** The announcement a carrier sends for a new message. */
  static byte[] announcement(String transactionId, String url) {
    return join(
        hex("8C82 98"), ascii(transactionId + "\0"),
        hex("8D92 89"), // From
        hex("15 80"), ascii("+201001234567/TYPE=PLMN\0".substring(0, 19) + "\0"),
        hex("8A80 8E02 1000"), // Personal, 4096 bytes
        hex("88 05 81 03 03F480"), // Expires in 259200 seconds
        hex("83"), ascii(url + "\0"));
  }

  /** A downloaded message with one text and one tiny picture. */
  static byte[] retrieved(String text) {
    byte[] body = text.getBytes(StandardCharsets.UTF_8);
    return join(
        hex("8C84 98"), ascii("D1\0"),
        hex("8B"), ascii("id-1\0"),
        hex("8D92 85 04 6553F100"),
        hex("89 0B 80"), ascii("+20100123\0"),
        hex("97"), ascii("+20111/TYPE=PLMN\0"),
        hex("96"), ascii("Trip\0"),
        hex("84 A3 02"), // multipart.mixed, two parts
        hex("04"), new byte[] {(byte) body.length}, hex("03 83 81 EA"), body,
        hex("01 03 9E"), new byte[] {1, 2, 3});
  }

  @Test
  public void readsWhatTheDartWriterSends() throws IOException {
    byte[] pdu;
    try (InputStream in = getClass().getResourceAsStream("/mms_send_req.hex")) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buffer = new byte[4096];
      for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
      pdu = hex(new String(out.toByteArray(), StandardCharsets.US_ASCII));
    }
    MmsPdu m = MmsPdu.parse(pdu, NOW);
    assertEquals(MmsPdu.SEND_REQ, m.type);
    assertEquals("T1", m.transactionId);
    assertEquals(NOW, m.date);
    assertEquals(Arrays.asList("+201001234567", "friend@example.com"), m.to);
    assertEquals("صورة", m.subject);
    assertEquals("application/vnd.wap.multipart.related", m.contentType);
    assertEquals(4, m.parts.size());

    assertEquals("application/smil", m.parts.get(0).contentType);
    assertEquals("<smil>", m.parts.get(0).contentId);
    assertTrue(m.parts.get(0).text().startsWith("<smil>"));
    assertEquals("مرحبا 👋", m.text());

    MmsPdu.Part photo = m.parts.get(2);
    assertEquals("image/jpeg", photo.contentType);
    assertEquals("my_photo.jpg", photo.name);
    assertEquals("my_photo.jpg", photo.contentLocation);
    assertEquals(300, photo.data.length);
    assertEquals((byte) 200, photo.data[200]);
    assertEquals("text/x-vcard", m.parts.get(3).contentType);
  }

  @Test
  public void readsAnAnnouncement() {
    MmsPdu m = MmsPdu.parse(announcement("T9", "http://mmsc/abc"), NOW);
    assertEquals(MmsPdu.NOTIFICATION_IND, m.type);
    assertEquals("T9", m.transactionId);
    assertEquals("http://mmsc/abc", m.contentLocation);
    assertEquals("+201001234567", m.from);
    assertEquals(4096, m.size);
    assertEquals(NOW + 259200, m.expiry);
  }

  @Test
  public void readsADownloadedMessage() {
    MmsPdu m = MmsPdu.parse(retrieved("Hé!"), NOW);
    assertEquals(MmsPdu.RETRIEVE_CONF, m.type);
    assertEquals("+20100123", m.from);
    assertEquals(Collections.singletonList("+20111"), m.to);
    assertEquals("Trip", m.subject);
    assertEquals("id-1", m.messageId);
    assertEquals("Hé!", m.text());
    assertEquals("image/jpeg", m.parts.get(1).contentType);
    assertArrayEquals(new byte[] {1, 2, 3}, m.parts.get(1).data);
  }

  @Test
  public void rejectsBrokenData() {
    assertNull(MmsPdu.parse(null, NOW));
    assertNull(MmsPdu.parse(new byte[0], NOW));
    byte[] good = retrieved("Hello");
    // Cut off anywhere: null or a partial message, but never a crash.
    for (int i = 0; i < good.length; i++) MmsPdu.parse(Arrays.copyOf(good, i), NOW);
    // A part that claims to be larger than the message.
    assertNull(MmsPdu.parse(hex("8C84 84A3 01 01 FFFF7F 83 41"), NOW));
  }

  @Test
  public void writesRepliesToTheCarrier() {
    assertArrayEquals(
        hex("8C83 985400 8D92 9581"), MmsPdu.notifyResponse("T", MmsPdu.RETRIEVED));
    assertArrayEquals(hex("8C85 985400 8D92"), MmsPdu.acknowledge("T"));
  }
}
