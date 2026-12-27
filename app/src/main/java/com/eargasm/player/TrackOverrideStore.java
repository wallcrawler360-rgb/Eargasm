package com.eargasm.player;

import android.content.Context;
import android.content.SharedPreferences;

public class TrackOverrideStore {
    private static final String PREFS = "eargasm_track_overrides";
    private final SharedPreferences prefs;

    public TrackOverrideStore(Context context) {
        this.prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public void setCustomTitle(String mediaKey, String title) {
        if (title == null || title.trim().isEmpty()) {
            prefs.edit().remove("title_" + mediaKey).apply();
        } else {
            prefs.edit().putString("title_" + mediaKey, title.trim()).apply();
        }
    }

    public String getCustomTitle(String mediaKey) {
        return prefs.getString("title_" + mediaKey, null);
    }

    public void setCustomCoverPath(String mediaKey, String path) {
        if (path == null || path.trim().isEmpty()) {
            prefs.edit().remove("cover_" + mediaKey).apply();
        } else {
            prefs.edit().putString("cover_" + mediaKey, path.trim()).apply();
        }
    }

    public String getCustomCoverPath(String mediaKey) {
        return prefs.getString("cover_" + mediaKey, null);
    }
}
