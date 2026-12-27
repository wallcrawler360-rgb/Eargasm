package com.eargasm.player;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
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
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private static final String PREFS_NAME = "eargasm_theme";
    private static final String KEY_WALLPAPER = "wallpaper_path";
    private static final String KEY_SCRIM = "scrim_alpha";
    private static final String KEY_ACCENT = "accent_color";
    private static final String KEY_MATCH_COVER = "match_cover";

    private ExoPlayer player;
    private RecyclerView trackList;
    private TextView trackCountText, dockTitle, dockArtist, tabSongs;
    private EditText searchInput;
    private ImageButton searchToggleButton, sortIconButton, themeButton;
    private ImageButton shuffleButton, playPauseButton;
    private ImageView wallpaperView, dockCover;
    private View scrimView, miniDock;

    private SharedPreferences prefs;
    private ActivityResultLauncher<String> wallpaperPicker;
    private ActivityResultLauncher<String> audioPermissionLauncher;
    private Bitmap lastLoadedCover;
    private int activeAccent = Color.parseColor("#E50914");

    private final List<TrackItem> allTracks = new ArrayList<>();
    private final List<TrackItem> visibleTracks = new ArrayList<>();
    private TrackAdapter adapter;
    private boolean sortByTitle = false;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private AlertDialog nowPlayingDialog;
    private SeekBar npSeekBar;
    private TextView npElapsed, npDuration, npTitle, npArtist;
    private ImageView npCover;
    private ImageButton npPlayPause;
    private boolean npScrubbing = false;

    private final Runnable progressRunnable = new Runnable() {
        @Override
        public void run() {
            if (player != null && nowPlayingDialog != null && nowPlayingDialog.isShowing() && !npScrubbing) {
                long dur = Math.max(0L, player.getDuration());
                long pos = Math.max(0L, player.getCurrentPosition());
                npSeekBar.setMax((int) Math.min(dur, Integer.MAX_VALUE));
                npSeekBar.setProgress((int) Math.min(pos, Integer.MAX_VALUE));
                npElapsed.setText(formatMs(pos));
                npDuration.setText(formatMs(dur));
            }
            uiHandler.postDelayed(this, 500L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window w = getWindow();
        w.setStatusBarColor(Color.parseColor("#0A0808"));
        w.setNavigationBarColor(Color.parseColor("#0A0808"));

        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        wallpaperView = findViewById(R.id.wallpaperView);
        scrimView = findViewById(R.id.scrimView);
        miniDock = findViewById(R.id.miniDock);
        dockCover = findViewById(R.id.dockCover);
        tabSongs = findViewById(R.id.tabSongs);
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

        wallpaperPicker = registerForActivityResult(
                new ActivityResultContracts.GetContent(),
                uri -> {
                    if (uri == null) return;
                    String savedPath = copyWallpaperToInternal(uri);
                    if (savedPath != null) {
                        prefs.edit().putString(KEY_WALLPAPER, savedPath).apply();
                        applyThemeAppearance(lastLoadedCover);
                    }
                });

        audioPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> {
                    if (granted) loadTracks();
                    else trackCountText.setText("Allow audio permission");
                });

        trackList.setLayoutManager(new LinearLayoutManager(this));
        adapter = new TrackAdapter(visibleTracks, this::playTrack, this::showTrackOptions);
        trackList.setAdapter(adapter);

        player = new ExoPlayer.Builder(this).build();
        player.addListener(new Player.Listener() {
            @Override
            public void onMediaItemTransition(MediaItem mediaItem, int reason) {
                int idx = player.getCurrentMediaItemIndex();
                if (idx >= 0 && idx < allTracks.size()) {
                    updateNowPlaying(allTracks.get(idx));
                }
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                int res = isPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play;
                playPauseButton.setImageResource(res);
                if (npPlayPause != null) npPlayPause.setImageResource(res);
            }

            @Override
            public void onShuffleModeEnabledChanged(boolean shuffleModeEnabled) {
                shuffleButton.setImageTintList(ColorStateList.valueOf(
                        shuffleModeEnabled ? activeAccent : Color.WHITE));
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
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                applyFilterAndSort();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        sortIconButton.setOnClickListener(v -> {
            sortByTitle = !sortByTitle;
            applyFilterAndSort();
        });

        themeButton.setOnClickListener(v -> showThemeDialog());
        miniDock.setOnClickListener(v -> showNowPlayingSheet());

        shuffleButton.setOnClickListener(v -> {
            if (player != null) player.setShuffleModeEnabled(!player.getShuffleModeEnabled());
        });

        playPauseButton.setOnClickListener(v -> {
            if (player == null) return;
            if (player.isPlaying()) player.pause();
            else player.play();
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
        allTracks.clear();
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
                collection, projection, MediaStore.Audio.Media.IS_MUSIC + " != 0",
                null, MediaStore.Audio.Media.DATE_ADDED + " DESC")) {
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
                            id,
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
            Collections.sort(visibleTracks, Comparator.comparing(t -> t.title.toLowerCase(Locale.ROOT)));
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
        String[] opts = {"Play now", "Share audio", "Track info"};
        new AlertDialog.Builder(this)
                .setTitle(item.title)
                .setItems(opts, (d, which) -> {
                    if (which == 0) {
                        playTrack(item);
                    } else if (which == 1) {
                        Intent share = new Intent(Intent.ACTION_SEND);
                        share.setType("audio/*");
                        share.putExtra(Intent.EXTRA_STREAM, item.uri);
                        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(share, "Share track"));
                    } else {
                        new AlertDialog.Builder(this)
                                .setTitle("Track Info")
                                .setMessage("Title: " + item.title + "\nArtist: " + item.artist)
                                .setPositiveButton("OK", null)
                                .show();
                    }
                })
                .show();
    }

    private void showNowPlayingSheet() {
        View view = getLayoutInflater().inflate(R.layout.dialog_now_playing, null);
        npCover = view.findViewById(R.id.npCover);
        npTitle = view.findViewById(R.id.npTitle);
        npArtist = view.findViewById(R.id.npArtist);
        npSeekBar = view.findViewById(R.id.npSeekBar);
        npElapsed = view.findViewById(R.id.npElapsed);
        npDuration = view.findViewById(R.id.npDuration);
        npPlayPause = view.findViewById(R.id.npPlayPause);
        ImageButton npPrev = view.findViewById(R.id.npPrev);
        ImageButton npNext = view.findViewById(R.id.npNext);
        ImageButton npMore = view.findViewById(R.id.npMoreButton);

        int idx = Math.max(0, player.getCurrentMediaItemIndex());
        if (!allTracks.isEmpty() && idx < allTracks.size()) {
            TrackItem cur = allTracks.get(idx);
            npTitle.setText(cur.title);
            npArtist.setText(cur.artist);
            if (lastLoadedCover != null) npCover.setImageBitmap(lastLoadedCover);
            npMore.setOnClickListener(v -> showTrackOptions(cur));
        }

        npPlayPause.setImageResource(
                player.isPlaying() ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play);
        npPlayPause.setOnClickListener(v -> {
            if (player.isPlaying()) player.pause();
            else player.play();
        });
        npPrev.setOnClickListener(v -> { if (player.hasPreviousMediaItem()) player.seekToPrevious(); });
        npNext.setOnClickListener(v -> { if (player.hasNextMediaItem()) player.seekToNext(); });

        npSeekBar.setProgressTintList(ColorStateList.valueOf(activeAccent));
        npSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser && player != null) {
                    player.seekTo(p);
                    npElapsed.setText(formatMs(p));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) { npScrubbing = true; }
            @Override public void onStopTrackingTouch(SeekBar s) { npScrubbing = false; }
        });

        nowPlayingDialog = new AlertDialog.Builder(this)
                .setView(view)
                .create();
        nowPlayingDialog.show();
        if (nowPlayingDialog.getWindow() != null) {
            nowPlayingDialog.getWindow().setLayout(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT
            );
        }
    }

    private void updateNowPlaying(TrackItem item) {
        dockTitle.setText(item.title);
        dockArtist.setText(item.artist);
        Bitmap cover = loadCoverBitmap(item.albumArtUri);
        lastLoadedCover = cover;
        dockCover.setImageBitmap(cover);
        if (nowPlayingDialog != null && nowPlayingDialog.isShowing()) {
            npTitle.setText(item.title);
            npArtist.setText(item.artist);
            npCover.setImageBitmap(cover);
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

    private int extractAccentFromCover(Bitmap cover, int fallback) {
        if (cover == null) return fallback;
        Bitmap scaled = Bitmap.createScaledBitmap(cover, 16, 16, true);
        long rSum = 0, gSum = 0, bSum = 0;
        int count = 0;
        float[] hsv = new float[3];
        for (int y = 0; y < scaled.getHeight(); y++) {
            for (int x = 0; x < scaled.getWidth(); x++) {
                int c = scaled.getPixel(x, y);
                Color.colorToHSV(c, hsv);
                if (hsv[1] > 0.25f && hsv[2] > 0.20f) {
                    rSum += Color.red(c);
                    gSum += Color.green(c);
                    bSum += Color.blue(c);
                    count++;
                }
            }
        }
        if (count == 0) return fallback;
        return Color.rgb((int) (rSum / count), (int) (gSum / count), (int) (bSum / count));
    }

    private void applyThemeAppearance(Bitmap currentCover) {
        String wp = prefs.getString(KEY_WALLPAPER, null);
        if (wp != null && new File(wp).exists()) {
            wallpaperView.setImageBitmap(BitmapFactory.decodeFile(wp));
        } else {
            wallpaperView.setImageDrawable(null);
        }

        float scrim = prefs.getFloat(KEY_SCRIM, 0.62f);
        scrimView.setAlpha(scrim);

        int savedAccent = prefs.getInt(KEY_ACCENT, Color.parseColor("#E50914"));
        boolean matchCover = prefs.getBoolean(KEY_MATCH_COVER, false);
        activeAccent = matchCover ? extractAccentFromCover(currentCover, savedAccent) : savedAccent;

        GradientDrawable pill = new GradientDrawable();
        pill.setColor(activeAccent);
        pill.setCornerRadius(999f * getResources().getDisplayMetrics().density);
        tabSongs.setBackground(pill);

        shuffleButton.setImageTintList(ColorStateList.valueOf(
                player != null && player.getShuffleModeEnabled() ? activeAccent : Color.WHITE));
        if (npSeekBar != null) npSeekBar.setProgressTintList(ColorStateList.valueOf(activeAccent));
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
        scrimBar.setProgress((int) (prefs.getFloat(KEY_SCRIM, 0.62f) * 100));
        scrimBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                float val = Math.max(0.15f, p / 100f);
                prefs.edit().putFloat(KEY_SCRIM, val).apply();
                scrimView.setAlpha(val);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        box.addView(scrimBar);

        CheckBox matchCover = new CheckBox(this);
        matchCover.setText("Match accent to song cover");
        matchCover.setChecked(prefs.getBoolean(KEY_MATCH_COVER, false));
        matchCover.setOnCheckedChangeListener((b, checked) -> {
            prefs.edit().putBoolean(KEY_MATCH_COVER, checked).apply();
            applyThemeAppearance(lastLoadedCover);
        });
        box.addView(matchCover);

        String[] names = {"Crimson", "Silver", "Cobalt", "Emerald", "Amethyst", "Ember"};
        int[] colors = {0xFFE50914, 0xFFD4D4D8, 0xFF2563EB, 0xFF16A34A, 0xFFA855F7, 0xFFEA580C};
        LinearLayout swatches = new LinearLayout(this);
        swatches.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < colors.length; i++) {
            final int c = colors[i];
            Button sw = new Button(this);
            sw.setText(names[i].substring(0, 1));
            sw.setBackgroundTintList(ColorStateList.valueOf(c));
            sw.setOnClickListener(v -> {
                prefs.edit().putBoolean(KEY_MATCH_COVER, false).putInt(KEY_ACCENT, c).apply();
                matchCover.setChecked(false);
                applyThemeAppearance(lastLoadedCover);
            });
            swatches.addView(sw);
        }
        box.addView(swatches);

        new AlertDialog.Builder(this)
                .setTitle("Appearance")
                .setView(box)
                .setNeutralButton("Reset", (d, w) -> {
                    prefs.edit().clear().apply();
                    applyThemeAppearance(lastLoadedCover);
                })
                .setPositiveButton("Done", null)
                .show();
    }

    private static String formatMs(long ms) {
        long sec = Math.max(0L, ms / 1000L);
        return (sec / 60L) + ":" + String.format(Locale.US, "%02d", sec % 60L);
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacks(progressRunnable);
        if (nowPlayingDialog != null) nowPlayingDialog.dismiss();
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroy();
    }

    static class TrackItem {
        final long id;
        final String title, artist;
        final Uri uri, albumArtUri;

        TrackItem(long id, String title, String artist, Uri uri, Uri albumArtUri) {
            this.id = id;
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
