package com.wholesale.pos;

import android.content.Context;
import android.graphics.*;
import android.media.ExifInterface;
import android.net.Uri;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import java.io.*;
import java.util.EnumMap;
import java.util.Map;

/** Product photos, receipt logo, QR code and printer raster images. */
public class Images {
    public static File dir(Context c) {
        File d = new File(c.getFilesDir(), "images");
        d.mkdirs();
        return d;
    }
    public static File product(Context c, long id) { return new File(dir(c), "p" + id + ".jpg"); }
    public static File logo(Context c) { return new File(dir(c), "logo.png"); }

    /** Reads a picked or captured photo, scaled down and turned the right way up. */
    public static Bitmap load(Context c, Uri uri, int max) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(in, null, o); }
        o.inSampleSize = 1;
        while (Math.max(o.outWidth, o.outHeight) / o.inSampleSize > max * 2) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        Bitmap b;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) { b = BitmapFactory.decodeStream(in, null, o); }
        if (b == null) throw new IOException("Not a picture");
        int turn = 0;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            int v = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
            turn = v == 6 ? 90 : v == 3 ? 180 : v == 8 ? 270 : 0;
        }
        float scale = Math.min(1f, (float) max / Math.max(b.getWidth(), b.getHeight()));
        Matrix m = new Matrix();
        m.postScale(scale, scale);
        m.postRotate(turn);
        return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
    }

    public static void save(Bitmap b, File f, Bitmap.CompressFormat format) throws IOException {
        try (OutputStream out = new FileOutputStream(f)) { b.compress(format, 85, out); }
    }

    public static Bitmap qr(String text) throws WriterException {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        hints.put(EncodeHintType.MARGIN, 4);
        BitMatrix m = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints);
        int s = Math.max(3, Math.min(6, 500 / m.getWidth()));
        int size = m.getWidth() * s;
        int[] px = new int[size * size];
        for (int y = 0; y < size; y++)
            for (int x = 0; x < size; x++) px[y * size + x] = m.get(x / s, y / s) ? Color.BLACK : Color.WHITE;
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888);
    }

    /** ESC/POS "GS v 0" raster image; transparent areas print as white. */
    public static void raster(Bitmap b, ByteArrayOutputStream out) {
        int w = Math.min(b.getWidth(), 576), h = b.getHeight(), row = (w + 7) / 8;
        for (int top = 0; top < h; top += 128) {
            int rows = Math.min(128, h - top);
            out.write(0x1D); out.write('v'); out.write('0'); out.write(0);
            out.write(row & 255); out.write(row >> 8);
            out.write(rows & 255); out.write(rows >> 8);
            for (int y = top; y < top + rows; y++)
                for (int x = 0; x < row; x++) {
                    int bits = 0;
                    for (int i = 0; i < 8; i++) {
                        int px = x * 8 + i;
                        if (px >= w) continue;
                        int c = b.getPixel(px, y);
                        int light = (Color.red(c) * 30 + Color.green(c) * 59 + Color.blue(c) * 11) / 100;
                        if (Color.alpha(c) > 127 && light < 150) bits |= 0x80 >> i;
                    }
                    out.write(bits);
                }
        }
    }
}
