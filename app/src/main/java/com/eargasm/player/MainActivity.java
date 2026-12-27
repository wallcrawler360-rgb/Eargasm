package com.eargasm.player;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.eargasm.CoverAccentExtractor;
import com.eargasm.ThemePrefs;
import com.google.android.material.button.MaterialButton;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private ExoPlayer player;
    private RecyclerView trackList;
    private TextView trackCountText, dockTitle, dockArtist;
    private MaterialButton themeButton, sortButton;
    private ImageButton shuffleButton, prevButton, playPauseButton, nextButton;
    private SeekBar seekBar;

    private ThemePrefs themePrefs;
    private ImageView wallpaperView, dockCover;
    private View scrimView, miniDock;
    private ActivityResultLauncher<String> wallpaperPicker;
    private ActivityResultLauncher<String> audioPermissionLauncher;
    private Bitmap lastLoadedCover;
    private int activeAccent = Color.parseColor("#B91C1C");

    private final List<TrackItem> tracks = new ArrayList<>();
    private TrackAdapter adapter;
    private boolean sortByTitle = false;
    private boolean userScrubbing = false;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private final Runnable progressRunnable = new Runnable() {
        @Override
        public void run() {
            if (player != null && !userScrubbing) {
                long dur = Math.max(0L, player.getDuration());
                long pos = Math.max(0L, player.getCurrentPosition());
                seekBar.setMax((int) Math.min(dur, Integer.MAX_VALUE));
                seekBar.setProgress((int) Math.min(pos, Integer.MAX_VALUE));
            }
            uiHandler.postDelayed(this, 500L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window w = getWindow();
        w.setStatusBarColor(Color.parseColor("#0A0A0D"));
        w.setNavigationBarColor(Color.parseColor("#0A0A0D"));

        setContentView(R.layout.activity_main);

        themePrefs = new ThemePrefs(this);
        wallpaperView = findViewById(R.id.wallpaperView);
        scrimView = findViewById(R.id.scrimView);
        miniDock = findViewById(R.id.miniDock);
        dockCover = findViewById(R.id.dockCover);
        themeButton = findViewById(R.id.themeButton);
        sortButton = findViewById(R.id.sortButton);
        trackCountText = findViewById(R.id.trackCountText);
        trackList = findViewById(R.id.trackList);
        dockTitle = findViewById(R.id.dockTitle);
        dockArtist = findViewById(R.id.dockArtist);
        seekBar = findViewById(R.id.seekBar);
        shuffleButton = findViewById(R.id.shuffleButton);
        prevButton = findViewById(R.id.prevButton);
        playPauseButton = findViewById(R.id.playPauseButton);
        nextButton = findViewById(R.id.nextButton);

        wallpaperPicker = registerForActivityResult(
                new ActivityResultContracts.GetContent(),
                uri -> {
                    if (uri == null) return;
                    String savedPath = copyWallpaperToInternal(uri);
                    if (savedPath != null) {
                        themePrefs.setWallpaperPath(savedPath);
                        applyThemeAppearance(lastLoadedCover);
                    }
                });

        audioPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> {
                    if (granted) {
                        loadTracks();
                    } else {
                        trackCountText.setText("Allow audio permission to load songs");
                    }
                });

        trackList.setLayoutManager(new LinearLayoutManager(this));
        adapter = new TrackAdapter(tracks, this::playTrackAt);
        trackList.setAdapter(adapter);

        player = new ExoPlayer.Builder(this).build();
        player.addListener(new Player.Listener() {
            @Override
            public void onMediaItemTransition(MediaItem mediaItem, int reason) {
                updateNowPlaying(player.getCurrentMediaItemIndex());
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                playPauseButton.setImageResource(
                        isPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play
                );
            }

            @Override
            public void onShuffleModeEnabledChanged(boolean shuffleModeEnabled) {
                applyThemeAppearance(lastLoadedCover);
            }
        });

        themeButton.setOnClickListener(v -> showThemeDialog());
        sortButton.setOnClickListener(v -> toggleSort());
        shuffleButton.setOnClickListener(v -> {
            if (player != null) {
                player.setShuffleModeEnabled(!player.getShuffleModeEnabled());
            }
        });
        prevButton.setOnClickListener(v -> {
            if (player != null && player.hasPreviousMediaItem()) player.seekToPrevious();
        });
        playPauseButton.setOnClickListener(v -> {
            if (player == null) return;
            if (player.isPlaying()) player.pause();
            else player.play();
        });
        nextButton.setOnClickListener(v -> {
            if (player != null && player.hasNextMediaItem()) player.seekToNext();
        });

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser && player != null) player.seekTo(p);
            }
            @Override public void onStartTrackingTouch(SeekBar s) { userScrubbing = true; }
            @Override public void onStopTrackingTouch(SeekBar s) { userScrubbing = false; }
        });

        applyThemeAppearance(null);
        ensureAudioPermissionAndLoad();
        uiHandler.post(progressRunnable);
    }

    private void ensureAudioPermissionAndLoad() {
        String perm = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? Manifest.permission.READ_MEDIA_AUDIO
                : Manifest.permission.READ_EXTERNAL_STORAGE;

        if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) {
            loadTracks();
        } else {
            audioPermissionLauncher.launch(perm);
        }
    }

    private void loadTracks() {
        tracks.clear();
        ContentResolver resolver = getContentResolver();
        Uri collection = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
                : MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;

        String[] projection = {
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM_ID
        };

        try (Cursor c = resolver.query(
                collection,
                projection,
                MediaStore.Audio.Media.IS_MUSIC + " != 0",
                null,
                MediaStore.Audio.Media.DATE_ADDED + " DESC"
        )) {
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
                    Uri albumArtUri = ContentUris.withAppendedId(
                            Uri.parse("content://media/external/audio/albumart"), albumId);
                    tracks.add(new TrackItem(
                            id,
                            title != null ? title : "Unknown",
                            artist != null ? artist : "Unknown Artist",
                            contentUri,
                            albumArtUri
                    ));
                }
            }
        } catch (Exception ignored) {
        }

        trackCountText.setText(tracks.size() + " tracks");
        adapter.notifyDataSetChanged();

        List<MediaItem> items = new ArrayList<>();
        for (TrackItem t : tracks) items.add(MediaItem.fromUri(t.uri));
        player.setMediaItems(items);
        player.prepare();
        if (!tracks.isEmpty()) updateNowPlaying(0);
    }

    private void toggleSort() {
        sortByTitle = !sortByTitle;
        if (sortByTitle) {
            Collections.sort(tracks, Comparator.comparing(t -> t.title.toLowerCase()));
            sortButton.setText("Sort: A-Z");
        } else {
            loadTracks();
            sortButton.setText("Sort: Recent");
            return;
        }
        adapter.notifyDataSetChanged();
    }

    private void playTrackAt(int index) {
        if (index < 0 || index >= tracks.size()) return;
        player.seekTo(index, 0L);
        player.play();
        updateNowPlaying(index);
    }

    private void updateNowPlaying(int index) {
        if (index < 0 || index >= tracks.size()) return;
        TrackItem item = tracks.get(index);
        dockTitle.setText(item.title);
        dockArtist.setText(item.artist);
        Bitmap cover = loadCoverBitmap(item.albumArtUri);
        lastLoadedCover = cover;
        if (cover != null) {
            dockCover.setImageBitmap(cover);
        } else {
            dockCover.setImageDrawable(null);
        }
        applyThemeAppearance(cover);
    }

    private Bitmap loadCoverBitmap(Uri artUri) {
        if (artUri == null) return null;
        try (InputStream in = getContentResolver().openInputStream(artUri)) {
            return in != null ? BitmapFactory.decodeStream(in) : null;
        } catch (Exception e) {
            return null;
        }
    }

    private String copyWallpaperToInternal(Uri uri) {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            File outFile = new File(getFilesDir(), "wallpaper.jpg");
            try (FileOutputStream out = new FileOutputStream(outFile)) {
                byte[] buf = new byte[8192];
                int len;
                while ((len = in.read(buf)) != -1) out.write(buf, 0, len);
            }
            return outFile.getAbsolutePath();
        } catch (Exception e) {
            return null;
        }
    }

    private void applyThemeAppearance(Bitmap currentCover) {
        String wp = themePrefs.getWallpaperPath();
        if (wp != null && new File(wp).exists()) {
            wallpaperView.setImageBitmap(BitmapFactory.decodeFile(wp));
        } else {
            wallpaperView.setImageDrawable(null);
        }

        scrimView.setAlpha(themePrefs.getScrimAlpha());

        if (themePrefs.isMatchCover() && currentCover != null) {
            activeAccent = CoverAccentExtractor.extractMoodyAccent(
                    currentCover, themePrefs.getAccentColor());
        } else {
            activeAccent = themePrefs.getAccentColor();
        }

        ColorStateList accentTint = ColorStateList.valueOf(activeAccent);
        seekBar.setProgressTintList(accentTint);
        themeButton.setBackgroundTintList(accentTint);
        sortButton.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#26FFFFFF")));
        playPauseButton.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        shuffleButton.setImageTintList(ColorStateList.valueOf(
                player != null && player.getShuffleModeEnabled()
                        ? activeAccent
                        : Color.parseColor("#B8FFFFFF")));
    }

    private void showThemeDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (18 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);

        Button pickWp = new Button(this);
        pickWp.setText("Choose wallpaper");
        pickWp.setOnClickListener(v -> wallpaperPicker.launch("image/*"));
        box.addView(pickWp);

        TextView scrimLabel = new TextView(this);
        scrimLabel.setText("Dark scrim");
        box.addView(scrimLabel);

        SeekBar scrimBar = new SeekBar(this);
        scrimBar.setMax(95);
        scrimBar.setProgress((int) (themePrefs.getScrimAlpha() * 100));
        scrimBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                themePrefs.setScrimAlpha(Math.max(0.15f, p / 100f));
                scrimView.setAlpha(themePrefs.getScrimAlpha());
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        box.addView(scrimBar);

        CheckBox matchCover = new CheckBox(this);
        matchCover.setText("Match buttons to song cover");
        matchCover.setChecked(themePrefs.isMatchCover());
        matchCover.setOnCheckedChangeListener((b, checked) -> {
            themePrefs.setMatchCover(checked);
            applyThemeAppearance(lastLoadedCover);
        });
        box.addView(matchCover);

        String[] names = {"Crimson", "Silver", "Cobalt", "Emerald", "Amethyst", "Ember"};
        int[] colors = {0xFFB91C1C, 0xFFD4D4D8, 0xFF2563EB, 0xFF16A34A, 0xFFA855F7, 0xFFEA580C};
        LinearLayout swatches = new LinearLayout(this);
        swatches.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < colors.length; i++) {
            final int c = colors[i];
            Button sw = new Button(this);
            sw.setText(names[i].substring(0, 1));
            sw.setBackgroundTintList(ColorStateList.valueOf(c));
            sw.setOnClickListener(v -> {
                themePrefs.setMatchCover(false);
                matchCover.setChecked(false);
                themePrefs.setAccentColor(c);
                applyThemeAppearance(lastLoadedCover);
            });
            swatches.addView(sw);
        }
        box.addView(swatches);

        new AlertDialog.Builder(this)
                .setTitle("Appearance")
                .setView(box)
                .setNeutralButton("Reset", (d, w) -> {
                    themePrefs.reset();
                    applyThemeAppearance(lastLoadedCover);
                })
                .setPositiveButton("Done", null)
                .show();
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacks(progressRunnable);
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroy();
    }

    static class TrackItem {
        final long id;
        final String title;
        final String artist;
        final Uri uri;
        final Uri albumArtUri;

        TrackItem(long id, String title, String artist, Uri uri, Uri albumArtUri) {
            this.id = id;
            this.title = title;
            this.artist = artist;
            this.uri = uri;
            this.albumArtUri = albumArtUri;
        }
    }

    interface OnTrackClick {
        void onClick(int position);
    }

    static class TrackAdapter extends RecyclerView.Adapter<TrackAdapter.VH> {
        private final List<TrackItem> items;
        private final OnTrackClick listener;

        TrackAdapter(List<TrackItem> items, OnTrackClick listener) {
            this.items = items;
            this.listener = listener;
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
                if (in != null) h.cover.setImageBitmap(BitmapFactory.decodeStream(in));
                else h.cover.setImageDrawable(null);
            } catch (Exception e) {
                h.cover.setImageDrawable(null);
            }
            h.itemView.setOnClickListener(v -> listener.onClick(h.getBindingAdapterPosition()));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class VH extends RecyclerView.ViewHolder {
            final ImageView cover;
            final TextView title, subtitle;

            VH(View v) {
                super(v);
                cover = v.findViewById(R.id.trackCover);
                title = v.findViewById(R.id.trackTitle);
                subtitle = v.findViewById(R.id.trackSubtitle);
            }
        }
    }
}
