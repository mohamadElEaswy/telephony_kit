package dev.telephonykit.telephony_kit;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.Telephony;
import android.telephony.PhoneNumberUtils;
import android.telephony.TelephonyManager;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Writes MMS to Android's message provider. Only the default SMS app may do
 * this, and it must: Android stores nothing for that app.
 */
final class MmsStore {
  private MmsStore() {}

  private static final int UTF_8 = 106;
  private static final int ADDRESS_FROM = 137;
  private static final int ADDRESS_TO = 151;
  private static final int ADDRESS_CC = 130;

  /**
   * Stores a message with its addresses and parts in {@code box} ({@code
   * Telephony.Mms.MESSAGE_BOX_*}). Returns its uri, or null if it could not
   * be stored.
   */
  static Uri save(Context context, MmsPdu pdu, int box, int subId) {
    boolean incoming = box == Telephony.Mms.MESSAGE_BOX_INBOX;
    long now = System.currentTimeMillis() / 1000;
    ContentValues v = new ContentValues();
    v.put(Telephony.Mms.MESSAGE_BOX, box);
    v.put(Telephony.Mms.MESSAGE_TYPE, pdu.type);
    v.put(Telephony.Mms.MMS_VERSION, pdu.version == 0 ? 0x12 : pdu.version);
    v.put(Telephony.Mms.DATE, now);
    v.put(Telephony.Mms.DATE_SENT, pdu.date);
    v.put(Telephony.Mms.READ, incoming ? 0 : 1);
    v.put(Telephony.Mms.SEEN, incoming ? 0 : 1);
    if (!pdu.subject.isEmpty()) {
      v.put(Telephony.Mms.SUBJECT, providerText(pdu.subject));
      v.put(Telephony.Mms.SUBJECT_CHARSET, UTF_8);
    }
    if (!pdu.contentType.isEmpty()) v.put(Telephony.Mms.CONTENT_TYPE, pdu.contentType);
    if (!pdu.transactionId.isEmpty()) v.put(Telephony.Mms.TRANSACTION_ID, pdu.transactionId);
    if (!pdu.messageId.isEmpty()) v.put(Telephony.Mms.MESSAGE_ID, pdu.messageId);
    if (!pdu.contentLocation.isEmpty()) {
      v.put(Telephony.Mms.CONTENT_LOCATION, pdu.contentLocation);
    }
    if (pdu.expiry > 0) v.put(Telephony.Mms.EXPIRY, pdu.expiry);
    if (pdu.size > 0) v.put(Telephony.Mms.MESSAGE_SIZE, pdu.size);
    if (subId >= 0) v.put(Telephony.Mms.SUBSCRIPTION_ID, subId);

    ContentResolver resolver = context.getContentResolver();
    Uri message = null;
    try {
      v.put(Telephony.Mms.THREAD_ID, threadId(context, pdu, incoming));
      message = resolver.insert(Telephony.Mms.CONTENT_URI, v);
      if (message == null) return null;
      Uri root =
          ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, ContentUris.parseId(message));
      if (!pdu.from.isEmpty()) saveAddress(resolver, root, pdu.from, ADDRESS_FROM);
      for (String a : pdu.to) saveAddress(resolver, root, a, ADDRESS_TO);
      for (String a : pdu.cc) saveAddress(resolver, root, a, ADDRESS_CC);
      for (int i = 0; i < pdu.parts.size(); i++) savePart(resolver, root, pdu.parts.get(i), i);
      return root;
    } catch (IOException | RuntimeException e) {
      // No permission, no space or a provider error: leave no half message.
      if (message != null) delete(context, message);
      return null;
    }
  }

  private static void saveAddress(ContentResolver resolver, Uri message, String address, int type) {
    ContentValues v = new ContentValues();
    v.put(Telephony.Mms.Addr.ADDRESS, address);
    v.put(Telephony.Mms.Addr.CHARSET, UTF_8);
    v.put(Telephony.Mms.Addr.TYPE, type);
    resolver.insert(Uri.withAppendedPath(message, "addr"), v);
  }

  private static void savePart(ContentResolver resolver, Uri message, MmsPdu.Part part, int index)
      throws IOException {
    boolean smil = "application/smil".equals(part.contentType);
    boolean asText = part.isText() || smil;
    ContentValues v = new ContentValues();
    v.put(Telephony.Mms.Part.SEQ, smil ? -1 : index);
    v.put(Telephony.Mms.Part.CONTENT_TYPE, part.contentType);
    if (!part.name.isEmpty()) {
      v.put(Telephony.Mms.Part.NAME, providerText(part.name));
      v.put(Telephony.Mms.Part.FILENAME, providerText(part.name));
    }
    if (!part.contentId.isEmpty()) v.put(Telephony.Mms.Part.CONTENT_ID, part.contentId);
    if (!part.contentLocation.isEmpty()) {
      v.put(Telephony.Mms.Part.CONTENT_LOCATION, providerText(part.contentLocation));
    }
    if (asText) {
      v.put(Telephony.Mms.Part.CHARSET, UTF_8);
      v.put(Telephony.Mms.Part.TEXT, part.text());
    }
    Uri uri = resolver.insert(Uri.withAppendedPath(message, "part"), v);
    if (uri == null) throw new IOException("Part was not stored");
    if (asText) return;
    try (OutputStream out = resolver.openOutputStream(uri)) {
      if (out == null) throw new IOException("Part is not writable");
      out.write(part.data);
    }
  }

  /** Moves a message to another box, such as sent or failed. */
  static void move(Context context, Uri message, int box) {
    if (message == null) return;
    ContentValues v = new ContentValues();
    v.put(Telephony.Mms.MESSAGE_BOX, box);
    try {
      context.getContentResolver().update(message, v, null, null);
    } catch (RuntimeException ignored) {
      // The role was lost while sending.
    }
  }

  static void delete(Context context, Uri message) {
    if (message == null) return;
    try {
      context.getContentResolver().delete(message, null, null);
    } catch (RuntimeException ignored) {
      // The role was lost.
    }
  }

  /** The stored message of this type with this download address, or null. */
  static Uri find(Context context, String contentLocation, int type) {
    try (Cursor c =
        context
            .getContentResolver()
            .query(
                Telephony.Mms.CONTENT_URI,
                new String[] {"_id"},
                "ct_l = ? AND m_type = ?",
                new String[] {contentLocation, String.valueOf(type)},
                null)) {
      if (c == null || !c.moveToFirst()) return null;
      return ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, c.getLong(0));
    } catch (RuntimeException e) {
      return null;
    }
  }

  private static long threadId(Context context, MmsPdu pdu, boolean incoming) {
    Set<String> people = new LinkedHashSet<>();
    if (incoming) {
      if (!pdu.from.isEmpty()) people.add(pdu.from);
      // A group message lists every recipient, this phone included.
      if (pdu.to.size() + pdu.cc.size() > 1) {
        String own = ownNumber(context);
        for (String a : pdu.to) addOther(people, a, own);
        for (String a : pdu.cc) addOther(people, a, own);
      }
    } else {
      people.addAll(pdu.to);
      people.addAll(pdu.cc);
    }
    if (people.isEmpty()) people.add("Unknown");
    return Telephony.Threads.getOrCreateThreadId(context, people);
  }

  private static void addOther(Set<String> people, String address, String own) {
    if (address.isEmpty()) return;
    if (!own.isEmpty() && PhoneNumberUtils.compare(address, own)) return;
    people.add(address);
  }

  @SuppressWarnings("deprecation")
  private static String ownNumber(Context context) {
    TelephonyManager tm = context.getSystemService(TelephonyManager.class);
    if (tm == null) return "";
    try {
      String number = tm.getLine1Number();
      return number == null ? "" : number;
    } catch (RuntimeException e) {
      return ""; // READ_PHONE_NUMBERS not granted.
    }
  }

  /**
   * Android keeps some MMS texts as UTF-8 bytes written as Latin-1
   * characters, and other apps expect that.
   */
  static String providerText(String value) {
    return new String(value.getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1);
  }
}
