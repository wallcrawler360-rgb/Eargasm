package com.eargasm.player;

import android.net.Uri;

public class Track {
    public final long id;
    public final String mediaKey;
    public final Uri contentUri;
    public final String originalTitle;
    public final String artist;
    public final long durationMs;
    public final long dateAddedSec;
    public String customTitle;
    public String customCoverPath;

    public Track(long id, Uri contentUri, String originalTitle, String artist, long durationMs, long dateAddedSec) {
        this.id = id;
        this.mediaKey = "audio_" + id;
        this.contentUri = contentUri;
        this.originalTitle = originalTitle != null && !originalTitle.isEmpty() ? originalTitle : "Untitled";
        this.artist = artist != null && !artist.isEmpty() ? artist : "Unknown Artist";
        this.durationMs = durationMs;
        this.dateAddedSec = dateAddedSec;
    }

    public String getDisplayTitle() {
        return (customTitle != null && !customTitle.trim().isEmpty()) ? customTitle.trim() : originalTitle;
    }
}
