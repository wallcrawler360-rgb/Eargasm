package com.eargasm;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;

public class ThemePrefs {
    private final SharedPreferences prefs;

    public ThemePrefs(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences("eargasm_theme", Context.MODE_PRIVATE);
    }

    public String getWallpaperPath() {
        return prefs.getString("wallpaper_path", null);
    }

    public void setWallpaperPath(String path) {
        prefs.edit().putString("wallpaper_path", path).apply();
    }

    public float getScrimAlpha() {
        return prefs.getFloat("scrim_alpha", 0.72f);
    }

    public void setScrimAlpha(float alpha) {
        prefs.edit().putFloat("scrim_alpha", alpha).apply();
    }

    public boolean isMatchCover() {
        return prefs.getBoolean("match_cover", true);
    }

    public void setMatchCover(boolean match) {
        prefs.edit().putBoolean("match_cover", match).apply();
    }

    public int getAccentColor() {
        return prefs.getInt("accent_color", Color.parseColor("#B91C1C"));
    }

    public void setAccentColor(int color) {
        prefs.edit().putInt("accent_color", color).apply();
    }

    public void reset() {
        prefs.edit().clear().apply();
    }
}
