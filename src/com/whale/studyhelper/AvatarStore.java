package com.whale.studyhelper;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** 头像存取：从相册选图 → 存到应用私有文件；提供圆形裁剪与默认头像绘制。 */
final class AvatarStore {
    private static final String FILE = "avatar.png";
    private static final int AVATAR_SIZE = 256;

    private AvatarStore() {}

    static File file(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    static boolean has(Context c) {
        File f = file(c);
        return f.isFile() && f.length() > 0;
    }

    static Bitmap load(Context c) {
        try {
            File f = file(c);
            if (!f.isFile()) return null;
            return BitmapFactory.decodeFile(f.getAbsolutePath());
        } catch (Throwable t) {
            return null;
        }
    }

    /** 把相册 Uri 的图片缩放裁成 256×256 存为 avatar.png。 */
    static boolean saveFromUri(Context c, Uri uri) {
        InputStream is = null;
        FileOutputStream fos = null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            is = c.getContentResolver().openInputStream(uri);
            if (is == null) return false;
            BitmapFactory.decodeStream(is, null, bounds);
            is.close();
            is = null;
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false;
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= AVATAR_SIZE
                    && bounds.outHeight / (sample * 2) >= AVATAR_SIZE) {
                sample *= 2;
            }
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sample;
            is = c.getContentResolver().openInputStream(uri);
            if (is == null) return false;
            Bitmap src = BitmapFactory.decodeStream(is, null, opt);
            if (src == null) return false;
            int side = Math.min(src.getWidth(), src.getHeight());
            Bitmap square = Bitmap.createBitmap(src, (src.getWidth() - side) / 2,
                    (src.getHeight() - side) / 2, side, side);
            Bitmap out = Bitmap.createScaledBitmap(square, AVATAR_SIZE, AVATAR_SIZE, true);
            fos = new FileOutputStream(file(c));
            out.compress(Bitmap.CompressFormat.PNG, 100, fos);
            fos.flush();
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            try { if (is != null) is.close(); } catch (Throwable ignored) {}
            try { if (fos != null) fos.close(); } catch (Throwable ignored) {}
        }
    }

    static void clear(Context c) {
        try { file(c).delete(); } catch (Throwable ignored) {}
    }

    /** 把方形位图裁成圆形。 */
    static Bitmap circle(Bitmap src, int size) {
        if (src == null || size <= 0) return null;
        try {
            Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(out);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            BitmapShader shader = new BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix m = new Matrix();
            float scale = size / (float) Math.min(src.getWidth(), src.getHeight());
            m.setScale(scale, scale);
            shader.setLocalMatrix(m);
            p.setShader(shader);
            cv.drawCircle(size / 2f, size / 2f, size / 2f, p);
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 默认头像：实心圆 + 一个居中的字。 */
    static Bitmap defaultAvatar(int size, int bg, int fg, String text) {
        try {
            Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(out);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(bg);
            cv.drawCircle(size / 2f, size / 2f, size / 2f, p);
            Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
            t.setColor(fg);
            t.setTextAlign(Paint.Align.CENTER);
            t.setTextSize(size * 0.42f);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            Paint.FontMetrics fm = t.getFontMetrics();
            float baseY = size / 2f - (fm.ascent + fm.descent) / 2f;
            cv.drawText(text == null ? "鲸" : text, size / 2f, baseY, t);
            return out;
        } catch (Throwable t) {
            return null;
        }
    }
}
