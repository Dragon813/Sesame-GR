package io.github.Dragon813.sesame.ui.home;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import io.github.Dragon813.sesame.R;

/* JADX INFO: loaded from: classes.dex */
final class HomeArtwork {
    private static Bitmap backdrop;
    private static Bitmap reference;

    private HomeArtwork() {
    }

    private static Bitmap decode(Resources resources, int i) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inScaled = false;
        return BitmapFactory.decodeResource(resources, i, options);
    }

    static Bitmap reference(Resources resources) {
        if (reference == null) {
            reference = decode(resources, R.drawable.home_panel_art);
        }
        return reference;
    }

    static Bitmap backdrop(Resources resources) {
        if (backdrop == null) {
            backdrop = decode(resources, R.drawable.home_sky_texture);
        }
        return backdrop;
    }

    static void draw(Canvas canvas, Bitmap bitmap, Rect rect, RectF rectF, Paint paint) {
        canvas.drawBitmap(bitmap, rect, rectF, paint);
    }
}
