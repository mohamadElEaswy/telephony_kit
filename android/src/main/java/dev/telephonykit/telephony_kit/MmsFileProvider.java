package dev.telephonykit.telephony_kit;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.UUID;

/**
 * Shares one MMS file at a time with Android's MMS service, which reads the
 * message to send and writes the downloaded one. Not exported: only the
 * system gets access, and only to the file it was given.
 */
public final class MmsFileProvider extends ContentProvider {
  private static final String NAME = "[0-9a-f-]{36}\\.pdu";

  /** Creates a file and returns its uri. {@code data} may be null for an empty one. */
  static Uri create(Context context, byte[] data) throws IOException {
    String name = UUID.randomUUID() + ".pdu";
    File file = new File(folder(context), name);
    try (FileOutputStream out = new FileOutputStream(file)) {
      if (data != null) out.write(data);
    }
    return new Uri.Builder()
        .scheme("content")
        .authority(context.getPackageName() + ".telephony_kit.mms")
        .appendPath(name)
        .build();
  }

  static byte[] read(Context context, Uri uri) throws IOException {
    try (RandomAccessFile file = new RandomAccessFile(file(context, uri), "r")) {
      byte[] data = new byte[(int) file.length()];
      file.readFully(data);
      return data;
    }
  }

  static void remove(Context context, Uri uri) {
    if (uri == null) return;
    try {
      file(context, uri).delete();
    } catch (FileNotFoundException ignored) {
      // Already gone.
    }
  }

  private static File folder(Context context) {
    File folder = new File(context.getCacheDir(), "telephony_kit_mms");
    folder.mkdirs();
    return folder;
  }

  private static File file(Context context, Uri uri) throws FileNotFoundException {
    String name = uri.getLastPathSegment();
    if (name == null || uri.getPathSegments().size() != 1 || !name.matches(NAME)) {
      throw new FileNotFoundException("Unknown file");
    }
    return new File(folder(context), name);
  }

  @Override
  public boolean onCreate() {
    return true;
  }

  @Override
  public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
    return ParcelFileDescriptor.open(
        file(getContext(), uri), ParcelFileDescriptor.parseMode(mode));
  }

  @Override
  public String getType(Uri uri) {
    return "application/vnd.wap.mms-message";
  }

  @Override
  public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) {
    return null;
  }

  @Override
  public Uri insert(Uri uri, ContentValues values) {
    return null;
  }

  @Override
  public int delete(Uri uri, String where, String[] args) {
    return 0;
  }

  @Override
  public int update(Uri uri, ContentValues values, String where, String[] args) {
    return 0;
  }
}
