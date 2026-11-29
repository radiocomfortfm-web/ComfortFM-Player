package by.comfortfm.player;

import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.CommandButton;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionResult;
import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

public class RadioService extends MediaSessionService {

    public static final String STREAM_URL = "https://comfortfm.by/play/stream.php";
    public static final String TRACK_URL = "https://comfortfm.by/tree/online-1.txt";
    public static final String CMD_STOP = "BY_COMFORTFM_STOP";

    public static ExoPlayer player;
    public static Equalizer equalizer;
    public static BassBoost bassBoost;
    public static String currentTrack = "Прямой эфир ComfortFM";
    public static float internalVolume = 1.0f;

    private MediaSession mediaSession;
    private byte[] logoBytes;
    private final Handler trackHandler = new Handler(Looper.getMainLooper());

    @OptIn(markerClass = UnstableApi.class)
    @Override
    public void onCreate() {
        super.onCreate();
        SharedPreferences prefs = getSharedPreferences("ComfortFMPrefs", MODE_PRIVATE);
        internalVolume = prefs.getFloat("volume", 1.0f);

        try {
            Bitmap bmp = BitmapFactory.decodeResource(getResources(), R.drawable.ic_launcher);
            if (bmp != null) {
                ByteArrayOutputStream stream = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.PNG, 90, stream);
                logoBytes = stream.toByteArray();
            }
        } catch (Exception ignored) {}

        AudioAttributes audioAttributes = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build();

        player = new ExoPlayer.Builder(this)
                .setAudioAttributes(audioAttributes, true)
                .setHandleAudioBecomingNoisy(true)
                .build();

        player.setVolume(internalVolume);

        try {
            int sessionId = player.getAudioSessionId();
            equalizer = new Equalizer(0, sessionId);
            equalizer.setEnabled(true);
            short bands = equalizer.getNumberOfBands();
            for (short i = 0; i < bands; i++) {
                if (prefs.contains("eq_" + i)) {
                    equalizer.setBandLevel(i, (short) prefs.getInt("eq_" + i, 0));
                }
            }
            bassBoost = new BassBoost(0, sessionId);
            bassBoost.setEnabled(true);
            bassBoost.setStrength((short) prefs.getInt("bass", 0));
        } catch (Exception ignored) {}

        player.setMediaItem(buildMediaItem(currentTrack));
        player.prepare();

        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent sessionActivity = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        CommandButton stopBtn = new CommandButton.Builder()
                .setDisplayName("Стоп")
                .setIconResId(android.R.drawable.ic_media_pause)
                .setSessionCommand(new SessionCommand(CMD_STOP, Bundle.EMPTY))
                .build();

        mediaSession = new MediaSession.Builder(this, player)
                .setSessionActivity(sessionActivity)
                .setCustomLayout(ImmutableList.of(stopBtn))
                .setCallback(new MediaSession.Callback() {
                    @Override
                    public MediaSession.ConnectionResult onConnect(
                            MediaSession session, MediaSession.ControllerInfo controller) {
                        MediaSession.ConnectionResult res =
                                MediaSession.Callback.super.onConnect(session, controller);
                        return MediaSession.ConnectionResult.accept(
                                res.availableSessionCommands.buildUpon()
                                        .add(new SessionCommand(CMD_STOP, Bundle.EMPTY))
                                        .build(),
                                res.availablePlayerCommands);
                    }

                    @Override
                    public ListenableFuture<SessionResult> onCustomCommand(
                            MediaSession session, MediaSession.ControllerInfo controller,
                            SessionCommand customCommand, Bundle args) {
                        if (CMD_STOP.equals(customCommand.customAction) && player != null) {
                            player.stop();
                            stopForeground(STOP_FOREGROUND_REMOVE);
                            stopSelf();
                        }
                        return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
                    }
                })
                .build();

        trackHandler.post(trackFetcher);
    }

    private MediaItem buildMediaItem(String trackTitle) {
        MediaMetadata.Builder meta = new MediaMetadata.Builder()
                .setTitle(trackTitle)
                .setArtist("ComfortFM");
        if (logoBytes != null) {
            meta.setArtworkData(logoBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER);
        }
        return new MediaItem.Builder()
                .setUri(STREAM_URL)
                .setMediaMetadata(meta.build())
                .build();
    }

    private final Runnable trackFetcher = new Runnable() {
        @Override
        public void run() {
            new Thread(() -> {
                try {
                    URL url = new URL(TRACK_URL + "?t=" + System.currentTimeMillis());
                    HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(2500);
                    conn.setReadTimeout(2500);
                    InputStream is = conn.getInputStream();
                    ByteArrayOutputStream buf = new ByteArrayOutputStream();
                    byte[] data = new byte[1024];
                    int n;
                    while ((n = is.read(data)) != -1) buf.write(data, 0, n);
                    is.close();
                    byte[] raw = buf.toByteArray();
                    String text = new String(raw, StandardCharsets.UTF_8).trim();
                    if (text.contains("\uFFFD")) {
                        text = new String(raw, Charset.forName("Windows-1251")).trim();
                    }
                    if (!text.isEmpty() && !text.equals(currentTrack)) {
                        currentTrack = text;
                        trackHandler.post(() -> {
                            if (player != null && player.getCurrentMediaItem() != null) {
                                player.replaceMediaItem(0, buildMediaItem(currentTrack));
                            }
                        });
                    }
                } catch (Exception ignored) {}
            }).start();
            trackHandler.postDelayed(this, 3000);
        }
    };

    @Override
    public MediaSession onGetSession(MediaSession.ControllerInfo controllerInfo) {
        return mediaSession;
    }

    @Override
    public void onDestroy() {
        trackHandler.removeCallbacks(trackFetcher);
        if (equalizer != null) { equalizer.release(); equalizer = null; }
        if (bassBoost != null) { bassBoost.release(); bassBoost = null; }
        if (mediaSession != null) { mediaSession.release(); mediaSession = null; }
        if (player != null) { player.release(); player = null; }
        super.onDestroy();
    }
}
