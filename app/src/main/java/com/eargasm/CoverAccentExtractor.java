package com.eargasm;

import android.graphics.Bitmap;
import android.graphics.Color;

public class CoverAccentExtractor {

    public static int extractMoodyAccent(Bitmap bitmap, int fallbackColor) {
        if (bitmap == null || bitmap.getWidth() == 0 || bitmap.getHeight() == 0) {
            return fallbackColor;
        }

        int stepX = Math.max(1, bitmap.getWidth() / 24);
        int stepY = Math.max(1, bitmap.getHeight() / 24);

        long sumR = 0, sumG = 0, sumB = 0;
        int count = 0;

        float[] hsv = new float[3];
        for (int y = 0; y < bitmap.getHeight(); y += stepY) {
            for (int x = 0; x < bitmap.getWidth(); x += stepX) {
                int pixel = bitmap.getPixel(x, y);
                if (Color.alpha(pixel) < 128) continue;

                Color.colorToHSV(pixel, hsv);
                // Skip near-black and near-white noise so the accent has character
                if (hsv[2] < 0.14f || (hsv[1] < 0.12f && hsv[2] > 0.85f)) continue;

                int weight = (hsv[1] > 0.35f) ? 3 : 1;
                sumR += Color.red(pixel) * weight;
                sumG += Color.green(pixel) * weight;
                sumB += Color.blue(pixel) * weight;
                count += weight;
            }
        }

        if (count == 0) return fallbackColor;

        int avgColor = Color.rgb(
                (int) (sumR / count),
                (int) (sumG / count),
                (int) (sumB / count)
        );

        Color.colorToHSV(avgColor, hsv);
        hsv[1] = Math.min(0.82f, Math.max(0.35f, hsv[1]));
        hsv[2] = Math.min(0.78f, Math.max(0.38f, hsv[2]));
        return Color.HSVToColor(hsv);
    }
}
