package dev.telephonykit.telephony_kit;

import android.content.ContentProvider;
import android.content.ContentUris;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;

/** A small stand-in for Android's {@code content://mms} and thread ids. */
public class FakeMmsProvider extends ContentProvider {
  static final long THREAD_ID = 7;
  SQLiteDatabase db;

  @Override
  public boolean onCreate() {
    db = SQLiteDatabase.create(null);
    db.execSQL(
        "CREATE TABLE pdu (_id INTEGER PRIMARY KEY AUTOINCREMENT, thread_id INTEGER,"
            + " msg_box INTEGER, m_type INTEGER, v INTEGER, date INTEGER, date_sent INTEGER,"
            + " read INTEGER, seen INTEGER, sub TEXT, sub_cs INTEGER, ct_t TEXT, tr_id TEXT,"
            + " m_id TEXT, ct_l TEXT, exp INTEGER, m_size INTEGER, sub_id INTEGER)");
    db.execSQL(
        "CREATE TABLE addr (_id INTEGER PRIMARY KEY, msg_id INTEGER, address TEXT,"
            + " charset INTEGER, type INTEGER)");
    db.execSQL(
        "CREATE TABLE part (_id INTEGER PRIMARY KEY, mid INTEGER, seq INTEGER, ct TEXT,"
            + " name TEXT, fn TEXT, cid TEXT, cl TEXT, chset INTEGER, text TEXT)");
    return true;
  }

  File partFile(long id) {
    return new File(getContext().getCacheDir(), "part" + id);
  }

  /** {@code [table, extra filter]} for a uri such as {@code content://mms/3/addr}. */
  private static String[] target(Uri uri) {
    List<String> path = uri.getPathSegments();
    if (path.isEmpty()) return new String[] {"pdu", "1"};
    if (path.size() == 1) return new String[] {"pdu", "_id = " + path.get(0)};
    boolean addr = path.get(1).equals("addr");
    return addr
        ? new String[] {"addr", "msg_id = " + path.get(0)}
        : new String[] {"part", "mid = " + path.get(0)};
  }

  private static String where(String[] target, String where) {
    return target[1] + (where == null ? "" : " AND (" + where + ")");
  }

  @Override
  public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) {
    if ("mms-sms".equals(uri.getAuthority())) {
      MatrixCursor c = new MatrixCursor(new String[] {"_id"});
      c.addRow(new Object[] {THREAD_ID});
      return c;
    }
    String[] t = target(uri);
    return db.query(t[0], columns, where(t, where), args, null, null, order);
  }

  @Override
  public Uri insert(Uri uri, ContentValues values) {
    String[] t = target(uri);
    ContentValues v = new ContentValues(values);
    if (t[0].equals("addr")) v.put("msg_id", uri.getPathSegments().get(0));
    if (t[0].equals("part")) v.put("mid", uri.getPathSegments().get(0));
    long id = db.insertOrThrow(t[0], null, v);
    Uri base = t[0].equals("part") ? Uri.parse("content://mms/part") : Uri.parse("content://mms");
    return ContentUris.withAppendedId(base, id);
  }

  @Override
  public int update(Uri uri, ContentValues values, String where, String[] args) {
    String[] t = target(uri);
    return db.update(t[0], values, where(t, where), args);
  }

  @Override
  public int delete(Uri uri, String where, String[] args) {
    String[] t = target(uri);
    return db.delete(t[0], where(t, where), args);
  }

  @Override
  public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
    return ParcelFileDescriptor.open(
        partFile(ContentUris.parseId(uri)), ParcelFileDescriptor.parseMode(mode));
  }

  @Override
  public String getType(Uri uri) {
    return null;
  }
}
