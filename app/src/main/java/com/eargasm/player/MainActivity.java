package com.eargasm.player;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.Window;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private static final int REQ_AUDIO = 101;

    private ExoPlayer player;
    private RecyclerView trackList;
    private TextView trackCountText, dockTitle, dockArtist;
    private EditText searchInput;
    private ImageButton searchToggleButton, sortIconButton, themeButton;
    private ImageButton shuffleButton, playPauseButton;
    private ImageView dockCover;
    private View miniDock;

    private final List<TrackItem> allTracks = new ArrayList<>();
    private final List<TrackItem> visibleTracks = new ArrayList<>();
    private TrackAdapter adapter;
    private boolean sortByTitle = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window w = getWindow();
        w.setStatusBarColor(Color.parseColor("#0A0808"));
        w.setNavigationBarColor(Color.parseColor("#0A0808"));

        setContentView(R.layout.activity_main);

        miniDock = findViewById(R.id.miniDock);
        dockCover = findViewById(R.id.dockCover);
        searchInput = findViewById(R.id.searchInput);
        searchToggleButton = findViewById(R.id.searchToggleButton);
        sortIconButton = findViewById(R.id.sortIconButton);
        themeButton = findViewById(R.id.themeButton);
        trackCountText = findViewById(R.id.trackCountText);
        trackList = findViewById(R.id.trackList);
        dockTitle = findViewById(R.id.dockTitle);
        dockArtist = findViewById(R.id.dockArtist);
        shuffleButton = findViewById(R.id.shuffleButton);
        playPauseButton = findViewById(R.id.playPauseButton);

        trackList.setLayoutManager(new LinearLayoutManager(this));
        adapter = new TrackAdapter(visibleTracks, this::playTrack, this::showTrackOptions);
        trackList.setAdapter(adapter);

        player = new ExoPlayer.Builder(this).build();
        player.addListener(new Player.Listener() {
            @Override
            public void onMediaItemTransition(MediaItem mediaItem, int reason) {
                int idx = player.getCurrentMediaItemIndex();
                if (idx >= 0 && idx < allTracks.size()) updateNowPlaying(allTracks.get(idx));
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                playPauseButton.setImageResource(
                        isPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play);
            }
        });

        searchToggleButton.setOnClickListener(v -> {
            if (searchInput.getVisibility() == View.VISIBLE) {
                searchInput.setText("");
                searchInput.setVisibility(View.GONE);
            } else {
                searchInput.setVisibility(View.VISIBLE);
                searchInput.requestFocus();
            }
        });

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { applyFilterAndSort(); }
            @Override public void afterTextChanged(Editable s) {}
        });

        sortIconButton.setOnClickListener(v -> {
            sortByTitle = !sortByTitle;
            applyFilterAndSort();
        });

        themeButton.setOnClickListener(v ->
                new AlertDialog.Builder(this)
                        .setTitle("Theme")
                        .setMessage("Baseline build is green—we can add wallpaper & accents next.")
                        .setPositiveButton("OK", null)
                        .show());

        miniDock.setOnClickListener(v -> {
            int idx = player.getCurrentMediaItemIndex();
            if (idx >= 0 && idx < allTracks.size()) showTrackOptions(allTracks.get(idx));
        });

        shuffleButton.setOnClickListener(v ->
                player.setShuffleModeEnabled(!player.getShuffleModeEnabled()));

        playPauseButton.setOnClickListener(v -> {
            if (player.isPlaying()) player.pause();
            else player.play();
        });

        ensureAudioPermissionAndLoad();
    }

    private void ensureAudioPermissionAndLoad() {
        String perm = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? Manifest.permission.READ_MEDIA_AUDIO
                : Manifest.permission.READ_EXTERNAL_STORAGE;

        if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) {
            loadTracks();
        } else {
            ActivityCompat.requestPermissions(this, new String[]{perm}, REQ_AUDIO);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_AUDIO && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            loadTracks();
        } else {
            trackCountText.setText("Allow audio permission");
        }
    }

    private void loadTracks() {
        allTracks.clear();
        ContentResolver resolver = getContentResolver();
        Uri collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;

        String[] projection = {
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM_ID
        };

        try (Cursor c = resolver.query(
                collection, projection, null, null, MediaStore.Audio.Media.DATE_ADDED + " DESC")) {
            if (c != null) {
                int idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID);
                int titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE);
                int artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST);
                int albumCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID);
                while (c.moveToNext()) {
                    long id = c.getLong(idCol);
                    String title = c.getString(titleCol);
                    String artist = c.getString(artistCol);
                    long albumId = c.getLong(albumCol);
                    Uri contentUri = ContentUris.withAppendedId(collection, id);
                    Uri artUri = ContentUris.withAppendedId(
                            Uri.parse("content://media/external/audio/albumart"), albumId);
                    allTracks.add(new TrackItem(
                            title != null ? title : "Unknown",
                            artist != null ? artist : "Unknown Artist",
                            contentUri,
                            artUri
                    ));
                }
            }
        } catch (Exception ignored) {
        }

        List<MediaItem> items = new ArrayList<>();
        for (TrackItem t : allTracks) items.add(MediaItem.fromUri(t.uri));
        player.setMediaItems(items);
        player.prepare();

        applyFilterAndSort();
        if (!allTracks.isEmpty()) updateNowPlaying(allTracks.get(0));
    }

    private void applyFilterAndSort() {
        String q = searchInput.getText().toString().trim().toLowerCase(Locale.ROOT);
        visibleTracks.clear();
        for (TrackItem t : allTracks) {
            if (q.isEmpty()
                    || t.title.toLowerCase(Locale.ROOT).contains(q)
                    || t.artist.toLowerCase(Locale.ROOT).contains(q)) {
                visibleTracks.add(t);
            }
        }
        if (sortByTitle) {
            Collections.sort(visibleTracks, new Comparator<TrackItem>() {
                @Override
                public int compare(TrackItem a, TrackItem b) {
                    return a.title.toLowerCase(Locale.ROOT).compareTo(b.title.toLowerCase(Locale.ROOT));
                }
            });
        }
        trackCountText.setText(visibleTracks.size() + " tracks");
        adapter.notifyDataSetChanged();
    }

    private void playTrack(TrackItem item) {
        int idx = allTracks.indexOf(item);
        if (idx < 0) return;
        player.seekTo(idx, 0L);
        player.play();
        updateNowPlaying(item);
    }

    private void showTrackOptions(TrackItem item) {
        new AlertDialog.Builder(this)
                .setTitle(item.title)
                .setMessage("Artist: " + item.artist)
                .setPositiveButton("Play", (d, w) -> playTrack(item))
                .setNegativeButton("Close", null)
                .show();
    }

    private void updateNowPlaying(TrackItem item) {
        dockTitle.setText(item.title);
        dockArtist.setText(item.artist);
        try (InputStream in = getContentResolver().openInputStream(item.albumArtUri)) {
            dockCover.setImageBitmap(in != null ? BitmapFactory.decodeStream(in) : null);
        } catch (Exception e) {
            dockCover.setImageDrawable(null);
        }
    }

    @Override
    protected void onDestroy() {
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroy();
    }

    static class TrackItem {
        final String title, artist;
        final Uri uri, albumArtUri;

        TrackItem(String title, String artist, Uri uri, Uri albumArtUri) {
            this.title = title;
            this.artist = artist;
            this.uri = uri;
            this.albumArtUri = albumArtUri;
        }
    }

    interface OnTrackClick { void onClick(TrackItem item); }
    interface OnTrackMore { void onMore(TrackItem item); }

    static class TrackAdapter extends RecyclerView.Adapter<TrackAdapter.VH> {
        private final List<TrackItem> items;
        private final OnTrackClick onClick;
        private final OnTrackMore onMore;

        TrackAdapter(List<TrackItem> items, OnTrackClick onClick, OnTrackMore onMore) {
            this.items = items;
            this.onClick = onClick;
            this.onMore = onMore;
        }

        @Override
        public VH onCreateViewHolder(android.view.ViewGroup parent, int viewType) {
            View v = android.view.LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_track, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(VH h, int position) {
            TrackItem item = items.get(position);
            h.title.setText(item.title);
            h.subtitle.setText(item.artist);
            try (InputStream in = h.itemView.getContext().getContentResolver()
                    .openInputStream(item.albumArtUri)) {
                h.cover.setImageBitmap(in != null ? BitmapFactory.decodeStream(in) : null);
            } catch (Exception e) {
                h.cover.setImageDrawable(null);
            }
            h.itemView.setOnClickListener(v -> onClick.onClick(item));
            h.more.setOnClickListener(v -> onMore.onMore(item));
        }

        @Override
        public int getItemCount() { return items.size(); }

        static class VH extends RecyclerView.ViewHolder {
            final ImageView cover;
            final TextView title, subtitle;
            final ImageButton more;

            VH(View v) {
                super(v);
                cover = v.findViewById(R.id.trackCover);
                title = v.findViewById(R.id.trackTitle);
                subtitle = v.findViewById(R.id.trackSubtitle);
                more = v.findViewById(R.id.moreButton);
            }
        }
    }
}
