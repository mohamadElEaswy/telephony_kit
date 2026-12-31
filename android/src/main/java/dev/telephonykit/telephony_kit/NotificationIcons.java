package dev.telephonykit.telephony_kit;

import android.app.Notification;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;

/**
 * Gives each kind of notification its own icon and colour. Several phones
 * (and Android 16) show the app icon where the small icon used to be, so the
 * same symbol is also drawn as a coloured badge for the large icon.
 */
final class NotificationIcons {
  private NotificationIcons() {}

  /** Sets the small icon, colour and large badge of a notification. */
  static void apply(Context context, Notification.Builder b, int drawable, int color) {
    b.setSmallIcon(drawable).setColor(context.getColor(color));
    Icon badge = badge(context, drawable, color);
    if (badge != null) b.setLargeIcon(badge);
  }

  /** The symbol in white on a coloured circle, or null if it cannot be drawn. */
  static Icon badge(Context context, int drawable, int color) {
    Drawable symbol = context.getDrawable(drawable);
    if (symbol == null) return null;
    int size = Math.round(48 * context.getResources().getDisplayMetrics().density);
    Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(bitmap);
    Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    paint.setColor(context.getColor(color));
    canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint);
    int inset = size / 4;
    symbol.setBounds(inset, inset, size - inset, size - inset);
    symbol.draw(canvas);
    return Icon.createWithBitmap(bitmap);
  }
}
