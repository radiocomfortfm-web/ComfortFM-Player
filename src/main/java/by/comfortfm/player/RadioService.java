package by.comfortfm.player;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.OptIn;
import androidx.core.app.NotificationCompat;
import androidx.core.graphics.drawable.IconCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.CommandButton;
import androidx.media3.session.MediaNotification;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;
import androidx.media3.session.MediaStyleNotificationHelper;
import com.google.common.collect.ImmutableList;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

@OptIn(markerClass = UnstableApi.class)
public class RadioService extends MediaSessionService {

    public static final String STREAM_URL = "https://comfortfm.by/play/stream.php";
    public static final String TRACK_URL = "https://comfortfm.by/trekonline-1.txt";
    public static final String PING_URL = "https://comfortfm.by/play/online.php?ping=1";
    private long lastPingTime = 0;
    public static final String ACTION_STOP_SERVICE = "BY_COMFORTFM_ACTION_STOP";
    private static final String CHANNEL_ID = "comfortfm_radio_channel";

    public static ExoPlayer player;
    public static Equalizer equalizer;
    public static BassBoost bassBoost;
    public static String currentTrack = "Прямой эфир ComfortFM";
    public static String currentTrackHtml = "Прямой эфир ComfortFM";
    public static float internalVolume = 1.0f;

    private MediaSession mediaSession;
    private Bitmap logoBitmap;
    private final Handler trackHandler = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();

        SharedPreferences prefs = getSharedPreferences("ComfortFMPrefs", MODE_PRIVATE);
        internalVolume = prefs.getFloat("volume", 1.0f);
        logoBitmap = BitmapFactory.decodeResource(getResources(), R.drawable.ic_launcher);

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
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent sessionActivity = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        mediaSession = new MediaSession.Builder(this, player)
                .setSessionActivity(sessionActivity)
                .build();

        setMediaNotificationProvider(new MediaNotification.Provider() {
            @Override
            public MediaNotification createNotification(
                    MediaSession session,
                    ImmutableList<CommandButton> customLayout,
                    MediaNotification.ActionFactory actionFactory,
                    Callback onNotificationChangedCallback) {

                boolean isPlaying = session.getPlayer().isPlaying();
                NotificationCompat.Action playPauseAction = actionFactory.createMediaAction(
                        session,
                        IconCompat.createWithResource(
                                RadioService.this,
                                isPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play),
                        isPlaying ? "Пауза" : "Играть",
                        Player.COMMAND_PLAY_PAUSE);

                Intent stopIntent = new Intent(RadioService.this, RadioService.class);
                stopIntent.setAction(ACTION_STOP_SERVICE);
                PendingIntent stopPending = PendingIntent.getService(
                        RadioService.this, 1, stopIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

                NotificationCompat.Builder builder = new NotificationCompat.Builder(RadioService.this, CHANNEL_ID)
                        .setSmallIcon(R.drawable.ic_launcher)
                        .setLargeIcon(logoBitmap)
                        .setContentTitle("ComfortFM")
                        .setContentText(currentTrack)
                        .setContentIntent(sessionActivity)
                        .setOngoing(isPlaying)
                        .addAction(playPauseAction)
                        .addAction(android.R.drawable.ic_delete, "Стоп", stopPending)
                        .setStyle(new MediaStyleNotificationHelper.MediaStyle(session)
                                .setShowActionsInCompactView(0, 1));

                return new MediaNotification(1001, builder.build());
            }

            @Override
            public boolean handleCustomCommand(MediaSession session, String action, Bundle extras) {
                return false;
            }
        });

        trackHandler.post(trackFetcher);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP_SERVICE.equals(intent.getAction())) {
            if (player != null) player.stop();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        return super.onStartCommand(intent, flags, startId);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Эфир ComfortFM", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private MediaItem buildMediaItem(String trackTitle) {
        MediaMetadata meta = new MediaMetadata.Builder()
                .setTitle(trackTitle)
                .setArtist("ComfortFM")
                .build();
        return new MediaItem.Builder()
                .setUri(STREAM_URL)
                .setMediaMetadata(meta)
                .build();
    }

    private final Runnable trackFetcher = new Runnable() {
        @Override
        public void run() {
            final boolean isPlayingFlag = (player != null && player.isPlaying());
            new Thread(() -> {
                try {
                    URL url = new URL(TRACK_URL + "?t=" + System.currentTimeMillis());
                    HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(2500);
                    conn.setReadTimeout(2500);
                    InputStream is = conn.getInputStream();
                    ByteArrayOutputStream buf = new ByteArrayOutputStream();
                    int b;
                    while ((b = is.read()) != -1) buf.write(b);
                    is.close();
                    byte[] raw = buf.toByteArray();
                    String htmlText = new String(raw, StandardCharsets.UTF_8).trim();
                    if (htmlText.contains("\uFFFD")) {
                        htmlText = new String(raw, Charset.forName("Windows-1251")).trim();
                    }
                    String plainText = htmlText.replaceAll("<[^>]*>", "").trim();
                    if (!plainText.isEmpty() && !htmlText.equals(currentTrackHtml)) {
                        currentTrackHtml = htmlText;
                        currentTrack = plainText;
                        trackHandler.post(() -> {
                            if (player != null && player.getCurrentMediaItem() != null) {
                                player.replaceMediaItem(0, buildMediaItem(currentTrack));
                            }
                        });
                    }
                   boolean playingNow = isPlayingFlag;
                    long nowMs = System.currentTimeMillis();
                    if (playingNow && nowMs - lastPingTime >= 10000) {
                        lastPingTime = nowMs;
                        HttpURLConnection pingConn = (HttpURLConnection)
                                new URL(PING_URL + "&t=" + nowMs).openConnection();
                        pingConn.setConnectTimeout(2500);
                        pingConn.setReadTimeout(2500);
                        pingConn.getResponseCode();
                        pingConn.disconnect();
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
