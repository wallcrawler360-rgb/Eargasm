package com.eargasm.player;

import android.Manifest;
import android.content.ComponentName;
import android.content.ContentUris;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.common.util.concurrent.ListenableFuture;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class MainActivity extends AppCompatActivity {
    private enum SortMode { RECENT, AZ, ZA }

    private SortMode sortMode = SortMode.RECENT;
    private final List<Track> tracks = new ArrayList<>();
    private TrackOverrideStore overrideStore;
    private TrackAdapter adapter;

    private ListenableFuture<MediaController> controllerFuture;
    private MediaController controller;

    private TextView countText, nowTitle, nowArtist;
    private ImageView nowCover;
    private MaterialButton sortBtn, shuffleBtn, prevBtn, playPauseBtn, nextBtn;
    private SeekBar seekBar;
    private Track editingTrack;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable seekTicker = new Runnable() {
        @Override
        public void run() {
            if (controller != null && controller.isPlaying()) {
                long dur = Math.max(1L, controller.getDuration());
                int pos = (int) ((controller.getCurrentPosition() * 100L) / dur);
                seekBar.setProgress(Math.max(0, Math.min(100, pos)));
            }
            uiHandler.postDelayed(this, 500);
        }
    };

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> loadTracks());

    private final ActivityResultLauncher<String> pickCoverLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri == null || editingTrack == null) return;
                String savedPath = copyCoverToAppStorage(uri, editingTrack.mediaKey);
                if (savedPath != null) {
                    editingTrack.customCoverPath = savedPath;
                    overrideStore.setCustomCoverPath(editingTrack.mediaKey, savedPath);
                    adapter.notifyDataSetChanged();
                    refreshNowPlaying();
                    Toast.makeText(this, "Cover updated", Toast.LENGTH_SHORT).show();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        overrideStore = new TrackOverrideStore(this);
        countText = findViewById(R.id.countText);
        nowTitle = findViewById(R.id.nowTitle);
        nowArtist = findViewById(R.id.nowArtist);
        nowCover = findViewById(R.id.nowCover);
        sortBtn = findViewById(R.id.sortBtn);
        shuffleBtn = findViewById(R.id.shuffleBtn);
        prevBtn = findViewById(R.id.prevBtn);
        playPauseBtn = findViewById(R.id.playPauseBtn);
        nextBtn = findViewById(R.id.nextBtn);
        seekBar = findViewById(R.id.seekBar);

        RecyclerView recycler = findViewById(R.id.tracksRecycler);
        recycler.setLayoutManager(new LinearLayoutManager(this));
        adapter = new TrackAdapter();
        recycler.setAdapter(adapter);

        sortBtn.setOnClickListener(v -> cycleSort());
        shuffleBtn.setOnClickListener(v -> toggleShuffle());
        prevBtn.setOnClickListener(v -> { if (controller != null) controller.seekToPrevious(); });
        nextBtn.setOnClickListener(v -> { if (controller != null) controller.seekToNext(); });
        playPauseBtn.setOnClickListener(v -> {
            if (controller == null) return;
            if (controller.isPlaying()) controller.pause();
            else controller.play();
        });

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && controller != null && controller.getDuration() > 0) {
                    controller.seekTo((controller.getDuration() * progress) / 100L);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });

        requestAudioPermissionAndLoad();
        connectController();
    }

    private void requestAudioPermissionAndLoad() {
        String perm = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? Manifest.permission.READ_MEDIA_AUDIO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) {
            loadTracks();
        } else {
            permissionLauncher.launch(new String[]{perm});
        }
    }

    private void loadTracks() {
        tracks.clear();
        Uri collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        String[] projection = {
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DATE_ADDED
        };
        String selection = MediaStore.Audio.Media.IS_MUSIC + " != 0";

        try (Cursor c = getContentResolver().query(collection, projection, selection, null, null)) {
            if (c != null) {
                int idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID);
                int titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE);
                int artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST);
                int durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION);
                int dateCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED);

                while (c.moveToNext()) {
                    long id = c.getLong(idCol);
                    Uri uri = ContentUris.withAppendedId(collection, id);
                    Track t = new Track(id, uri, c.getString(titleCol), c.getString(artistCol), c.getLong(durCol), c.getLong(dateCol));
                    t.customTitle = overrideStore.getCustomTitle(t.mediaKey);
                    t.customCoverPath = overrideStore.getCustomCoverPath(t.mediaKey);
                    tracks.add(t);
                }
            }
        }
        applySortAndSyncQueue(false);
    }

    private void cycleSort() {
        if (sortMode == SortMode.RECENT) sortMode = SortMode.AZ;
        else if (sortMode == SortMode.AZ) sortMode = SortMode.ZA;
        else sortMode = SortMode.RECENT;
        applySortAndSyncQueue(false);
    }

    private void applySortAndSyncQueue(boolean autoPlayFirst) {
        if (sortMode == SortMode.RECENT) {
            sortBtn.setText("Sort: Recent");
            Collections.sort(tracks, (a, b) -> Long.compare(b.dateAddedSec, a.dateAddedSec));
        } else if (sortMode == SortMode.AZ) {
            sortBtn.setText("Sort: A-Z");
            Collections.sort(tracks, Comparator.comparing(t -> t.getDisplayTitle().toLowerCase()));
        } else {
            sortBtn.setText("Sort: Z-A");
            Collections.sort(tracks, (a, b) -> b.getDisplayTitle().toLowerCase().compareTo(a.getDisplayTitle().toLowerCase()));
        }
        countText.setText(tracks.size() + " tracks");
        adapter.notifyDataSetChanged();

        if (controller != null && !tracks.isEmpty()) {
            List<MediaItem> items = new ArrayList<>();
            for (Track t : tracks) items.add(MediaItem.fromUri(t.contentUri));
            controller.setMediaItems(items, false);
            controller.prepare();
            if (autoPlayFirst) controller.play();
        }
    }

    private void toggleShuffle() {
        if (controller == null) return;
        boolean next = !controller.getShuffleModeEnabled();
        controller.setShuffleModeEnabled(next);
        shuffleBtn.setText(next ? "Shuffle ON" : "Shuffle OFF");
    }

    private void playTrackAt(int index) {
        if (controller == null || tracks.isEmpty()) return;
        if (controller.getMediaItemCount() != tracks.size()) {
            List<MediaItem> items = new ArrayList<>();
            for (Track t : tracks) items.add(MediaItem.fromUri(t.contentUri));
            controller.setMediaItems(items, index, 0L);
        } else {
            controller.seekTo(index, 0L);
        }
        controller.prepare();
        controller.play();
        refreshNowPlaying();
    }

    private void openEditDialog(Track track) {
        editingTrack = track;
        EditText input = new EditText(this);
        input.setText(track.getDisplayTitle());
        input.setHint("Custom song title");

        new AlertDialog.Builder(this)
                .setTitle("Edit Track")
                .setView(input)
                .setPositiveButton("Save Title", (d, w) -> {
                    String newTitle = input.getText().toString().trim();
                    track.customTitle = newTitle.isEmpty() ? null : newTitle;
                    overrideStore.setCustomTitle(track.mediaKey, track.customTitle);
                    adapter.notifyDataSetChanged();
                    refreshNowPlaying();
                })
                .setNeutralButton("Change Cover", (d, w) -> pickCoverLauncher.launch("image/*"))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private String copyCoverToAppStorage(Uri uri, String mediaKey) {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            Bitmap bmp = BitmapFactory.decodeStream(in);
            if (bmp == null) return null;
            File dir = new File(getFilesDir(), "covers");
            if (!dir.exists()) dir.mkdirs();
            File outFile = new File(dir, mediaKey + ".png");
            try (FileOutputStream out = new FileOutputStream(outFile)) {
                bmp.compress(Bitmap.CompressFormat.PNG, 92, out);
            }
            return outFile.getAbsolutePath();
        } catch (Exception e) {
            return null;
        }
    }

    private void connectController() {
        SessionToken token = new SessionToken(this, new ComponentName(this, PlaybackService.class));
        controllerFuture = new MediaController.Builder(this, token).buildAsync();
        controllerFuture.addListener(() -> {
            try {
                controller = controllerFuture.get();
                controller.addListener(new Player.Listener() {
                    @Override public void onIsPlayingChanged(boolean isPlaying) { refreshNowPlaying(); }
                    @Override public void onMediaItemTransition(MediaItem mediaItem, int reason) { refreshNowPlaying(); }
                });
                applySortAndSyncQueue(false);
                refreshNowPlaying();
                uiHandler.post(seekTicker);
            } catch (Exception ignored) {}
        }, ContextCompat.getMainExecutor(this));
    }

    private void refreshNowPlaying() {
        if (controller == null) return;
        playPauseBtn.setText(controller.isPlaying() ? "Pause" : "Play");
        shuffleBtn.setText(controller.getShuffleModeEnabled() ? "Shuffle ON" : "Shuffle OFF");
        int idx = controller.getCurrentMediaItemIndex();
        if (idx >= 0 && idx < tracks.size()) {
            Track t = tracks.get(idx);
            nowTitle.setText(t.getDisplayTitle());
            nowArtist.setText(t.artist);
            bindCover(nowCover, t.customCoverPath);
        }
    }

    private void bindCover(ImageView view, String path) {
        if (path != null && new File(path).exists()) {
            view.setImageBitmap(BitmapFactory.decodeFile(path));
        } else {
            view.setImageResource(android.R.drawable.ic_media_play);
        }
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacks(seekTicker);
        if (controllerFuture != null) MediaController.releaseFuture(controllerFuture);
        super.onDestroy();
    }

    private class TrackAdapter extends RecyclerView.Adapter<TrackAdapter.VH> {
        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_track, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            Track t = tracks.get(position);
            h.title.setText(t.getDisplayTitle());
            long sec = t.durationMs / 1000;
            h.meta.setText(t.artist + " · " + (sec / 60) + ":" + String.format("%02d", sec % 60));
            bindCover(h.cover, t.customCoverPath);
            h.itemView.setOnClickListener(v -> playTrackAt(h.getBindingAdapterPosition()));
            h.editBtn.setOnClickListener(v -> openEditDialog(t));
        }

        @Override
        public int getItemCount() {
            return tracks.size();
        }

        class VH extends RecyclerView.ViewHolder {
            ImageView cover;
            TextView title, meta;
            ImageButton editBtn;
            VH(View itemView) {
                super(itemView);
                cover = itemView.findViewById(R.id.trackCover);
                title = itemView.findViewById(R.id.trackTitle);
                meta = itemView.findViewById(R.id.trackMeta);
                editBtn = itemView.findViewById(R.id.editBtn);
            }
        }
    }
}
