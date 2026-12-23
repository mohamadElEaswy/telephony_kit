package dev.telephonykit.telephony_kit;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Reads MMS messages in the binary format used by carriers (OMA MMS
 * Encapsulation, WAP-230 WSP). This is Java, not Dart, because MMS arrive
 * while Flutter is not running. The writer for messages the user sends is
 * lib/src/mms_pdu.dart.
 */
final class MmsPdu {
  static final int SEND_REQ = 128;
  static final int SEND_CONF = 129;
  static final int NOTIFICATION_IND = 130;
  static final int RETRIEVE_CONF = 132;

  /** Response and retrieve status for "OK". */
  static final int STATUS_OK = 128;

  /** Values of the status header in {@link #notifyResponse}. */
  static final int RETRIEVED = 129;
  static final int DEFERRED = 131;

  private static final int UTF_8 = 106;

  /** One text or attachment of a message. */
  static final class Part {
    String contentType = "application/octet-stream";
    String name = "";
    String contentId = "";
    String contentLocation = "";
    int charset;
    byte[] data = new byte[0];

    boolean isText() {
      return "text/plain".equals(contentType);
    }

    String text() {
      return decode(data, charset == 0 ? UTF_8 : charset);
    }
  }

  int type;
  int version;
  String transactionId = "";
  String messageId = "";
  String contentLocation = "";
  String contentType = "";
  String from = "";
  final List<String> to = new ArrayList<>();
  final List<String> cc = new ArrayList<>();
  String subject = "";

  /** Seconds since 1970, or 0. */
  long date;

  /** Seconds since 1970, or 0. */
  long expiry;

  long size;

  /** The response status (send-conf) or retrieve status (retrieve-conf), or 0. */
  int status;

  final List<Part> parts = new ArrayList<>();

  private final byte[] in;
  private int pos;

  private MmsPdu(byte[] bytes) {
    in = bytes;
  }

  /** Parses a message, or returns null if the bytes are not a valid one. */
  static MmsPdu parse(byte[] bytes, long nowSeconds) {
    if (bytes == null || bytes.length == 0) return null;
    MmsPdu pdu = new MmsPdu(bytes);
    try {
      pdu.readHeaders(nowSeconds);
    } catch (RuntimeException e) {
      return null; // Cut off or malformed.
    }
    return pdu.type == 0 ? null : pdu;
  }

  /** All text parts, joined with line breaks. */
  String text() {
    StringBuilder out = new StringBuilder();
    for (Part part : parts) {
      if (!part.isText()) continue;
      if (out.length() > 0) out.append('\n');
      out.append(part.text());
    }
    return out.toString();
  }

  // ---------------------------------------------------------------------------
  // Replies to the carrier
  // ---------------------------------------------------------------------------

  /** Tells the carrier that the message was downloaded, or will be later. */
  static byte[] notifyResponse(String transactionId, int status) {
    ByteArrayOutputStream out = reply(131, transactionId);
    out.write(0x95); // Status
    out.write(status);
    return out.toByteArray();
  }

  /** Confirms a message that the user downloaded by hand. */
  static byte[] acknowledge(String transactionId) {
    return reply(133, transactionId).toByteArray();
  }

  private static ByteArrayOutputStream reply(int type, String transactionId) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.write(0x8C); // Message type
    out.write(type);
    out.write(0x98); // Transaction id
    byte[] id = transactionId.getBytes(StandardCharsets.UTF_8);
    out.write(id, 0, id.length);
    out.write(0);
    out.write(0x8D); // Version 1.2
    out.write(0x92);
    return out;
  }

  // ---------------------------------------------------------------------------
  // Message headers
  // ---------------------------------------------------------------------------

  private void readHeaders(long now) {
    while (pos < in.length) {
      int field = next();
      if (field < 0x80) {
        // An application header: a text name and a text value.
        pos--;
        textString();
        textString();
        continue;
      }
      switch (field) {
        case 0x81: // Bcc
          encodedString();
          break;
        case 0x82:
          cc.add(address(encodedString()));
          break;
        case 0x83:
          contentLocation = textString();
          break;
        case 0x84: // Content type: always last, the body follows.
          Part header = new Part();
          readContentType(header);
          contentType = header.contentType;
          if (contentType.contains("multipart")) {
            readParts();
          } else if (pos < in.length) {
            header.data = bytes(in.length - pos);
            parts.add(header);
          }
          return;
        case 0x85:
          date = longInteger();
          break;
        case 0x88:
          expiry = expiry(now);
          break;
        case 0x89:
          from = from();
          break;
        case 0x8B:
          messageId = textString();
          break;
        case 0x8C:
          type = next();
          break;
        case 0x8D:
          version = next() & 0x7f;
          break;
        case 0x8E:
          size = longInteger();
          break;
        case 0x92: // Response status
        case 0x99: // Retrieve status
          status = next();
          break;
        case 0x96:
          subject = encodedString();
          break;
        case 0x97:
          to.add(address(encodedString()));
          break;
        case 0x98:
          transactionId = textString();
          break;
        default:
          skipValue();
      }
    }
  }

  private String from() {
    int end = valueLength();
    end += pos;
    // 0x80: an address follows. 0x81: the carrier fills in the address.
    String value = next() == 0x80 ? address(encodedString()) : "";
    pos = end;
    return value;
  }

  private long expiry(long now) {
    int end = valueLength();
    end += pos;
    boolean absolute = next() == 0x80;
    long value = longInteger();
    pos = end;
    return absolute ? value : now + value;
  }

  /** Removes the address type: {@code +2010/TYPE=PLMN} becomes {@code +2010}. */
  static String address(String value) {
    int slash = value.toUpperCase(Locale.ROOT).indexOf("/TYPE=");
    return slash < 0 ? value : value.substring(0, slash);
  }

  // ---------------------------------------------------------------------------
  // Body
  // ---------------------------------------------------------------------------

  private void readParts() {
    if (pos >= in.length) return;
    long count = uintvar();
    for (long i = 0; i < count && pos < in.length; i++) {
      int headerLength = (int) uintvar();
      int dataLength = (int) uintvar();
      int headerEnd = checked(headerLength);
      Part part = new Part();
      readContentType(part);
      while (pos < headerEnd) readPartHeader(part);
      pos = headerEnd;
      part.data = bytes(dataLength);
      if (part.contentType.contains("multipart.alternative")
          || part.contentType.contains("multipart/alternative")) {
        // Several versions of the same content: take the first.
        MmsPdu nested = new MmsPdu(part.data);
        nested.readParts();
        if (!nested.parts.isEmpty()) part = nested.parts.get(0);
      }
      parts.add(part);
    }
  }

  private void readPartHeader(Part part) {
    int field = next();
    if (field < 0x80) {
      pos--;
      textString();
      textString();
      return;
    }
    switch (field) {
      case 0x8E:
        part.contentLocation = textString();
        break;
      case 0xC0: {
        String id = textString();
        if (id.startsWith("\"")) id = id.substring(1);
        part.contentId = id;
        break;
      }
      case 0xAE: // Content disposition (old and new code)
      case 0xC5: {
        int length = valueLength();
        int end = checked(length);
        if (peek() >= 0x80) pos++;
        else textString();
        while (pos < end) {
          int param = next();
          if (param == 0x86 || param == 0x98) part.name = textString();
          else skipParameterValue(param);
        }
        pos = end;
        break;
      }
      default:
        skipValue();
    }
  }

  private void readContentType(Part part) {
    int first = peek();
    if (first >= 0x80) {
      part.contentType = knownType(next() & 0x7f);
      return;
    }
    if (first >= 0x20) {
      part.contentType = textString().toLowerCase(Locale.ROOT);
      return;
    }
    int length = valueLength();
    int end = checked(length);
    part.contentType =
        peek() >= 0x80 ? knownType(next() & 0x7f) : textString().toLowerCase(Locale.ROOT);
    while (pos < end) {
      int param = next();
      switch (param) {
        case 0x81:
          part.charset = charset();
          break;
        case 0x85: // Name (old and new code)
        case 0x97:
          part.name = textString();
          break;
        default:
          skipParameterValue(param);
      }
    }
    pos = end;
  }

  private void skipParameterValue(int param) {
    if (param < 0x80) {
      pos--;
      textString();
    }
    skipValue();
  }

  private int charset() {
    int first = peek();
    if (first >= 0x80) return next() & 0x7f;
    if (first < 0x20) return (int) longInteger();
    return "utf-8".equalsIgnoreCase(textString()) ? UTF_8 : 0;
  }

  // ---------------------------------------------------------------------------
  // WSP values
  // ---------------------------------------------------------------------------

  private int next() {
    return in[pos++] & 0xff;
  }

  private int peek() {
    return in[pos] & 0xff;
  }

  /** The position {@code length} bytes ahead, which must be inside the data. */
  private int checked(int length) {
    if (length < 0 || length > in.length - pos) throw new IllegalArgumentException("Bad length");
    return pos + length;
  }

  private byte[] bytes(int length) {
    int end = checked(length);
    byte[] out = java.util.Arrays.copyOfRange(in, pos, end);
    pos = end;
    return out;
  }

  private long uintvar() {
    long value = 0;
    for (int i = 0; i < 5; i++) {
      int b = next();
      value = (value << 7) | (b & 0x7f);
      if ((b & 0x80) == 0) return value;
    }
    throw new IllegalArgumentException("Bad uintvar");
  }

  private int valueLength() {
    int first = next();
    if (first <= 30) return first;
    if (first == 31) return (int) uintvar();
    throw new IllegalArgumentException("Bad value length");
  }

  /** A long integer: a length byte and big endian bytes. Also accepts a short one. */
  private long longInteger() {
    int length = next();
    if (length >= 0x80) return length & 0x7f;
    if (length > 8) throw new IllegalArgumentException("Bad integer");
    long value = 0;
    for (int i = 0; i < length; i++) value = (value << 8) | next();
    return value;
  }

  private byte[] textBytes() {
    // 0x7f quotes a text that starts with a byte above 0x7f.
    if (peek() == 0x7f) pos++;
    int start = pos;
    while (in[pos] != 0) pos++;
    byte[] out = java.util.Arrays.copyOfRange(in, start, pos);
    pos++;
    return out;
  }

  private String textString() {
    return new String(textBytes(), StandardCharsets.UTF_8);
  }

  private String encodedString() {
    int first = peek();
    if (first > 31) return textString();
    int length = valueLength();
    int end = checked(length);
    int charset = charset();
    String value = decode(textBytes(), charset);
    pos = end;
    return value;
  }

  private void skipValue() {
    int first = peek();
    if (first >= 0x80) pos++;
    else if (first > 31) textString();
    else pos = checked(valueLength());
  }

  /** Decodes text in the character set with this IANA number. */
  static String decode(byte[] bytes, int charset) {
    String name;
    switch (charset) {
      case 4:
        name = "ISO-8859-1";
        break;
      case 9:
        name = "ISO-8859-6"; // Arabic
        break;
      case 17:
        name = "Shift_JIS";
        break;
      case 1000:
      case 1015:
        name = "UTF-16";
        break;
      case 1013:
        name = "UTF-16BE";
        break;
      case 1014:
        name = "UTF-16LE";
        break;
      case 2026:
        name = "Big5";
        break;
      case 2256:
        name = "windows-1256"; // Arabic
        break;
      default:
        return new String(bytes, StandardCharsets.UTF_8);
    }
    try {
      return new String(bytes, Charset.forName(name));
    } catch (RuntimeException e) {
      return new String(bytes, StandardCharsets.UTF_8);
    }
  }

  /** The WSP number of common types. The rest are sent as text. */
  private static String knownType(int code) {
    switch (code) {
      case 0x02:
        return "text/html";
      case 0x03:
        return "text/plain";
      case 0x06:
        return "text/x-vcalendar";
      case 0x07:
        return "text/x-vcard";
      case 0x0C:
        return "multipart/mixed";
      case 0x0F:
        return "multipart/alternative";
      case 0x1D:
        return "image/gif";
      case 0x1E:
        return "image/jpeg";
      case 0x1F:
        return "image/tiff";
      case 0x20:
        return "image/png";
      case 0x21:
        return "image/vnd.wap.wbmp";
      case 0x23:
        return "application/vnd.wap.multipart.mixed";
      case 0x26:
        return "application/vnd.wap.multipart.alternative";
      case 0x27:
        return "application/xml";
      case 0x28:
        return "text/xml";
      case 0x33:
        return "application/vnd.wap.multipart.related";
      default:
        return "application/octet-stream";
    }
  }
}
