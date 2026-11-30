package by.comfortfm.player;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.core.app.NotificationCompat;
import androidx.core.graphics.drawable.IconCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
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
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private long lastAudioTick = 0;
    private long pauseStartedAt = 0;
    private long lastPingTime = 0;
    private boolean shouldBePlaying = false;
    private boolean isJumpingLive = false;
    private boolean isWaitingReconnect = false;
    private boolean pausedByFocusLoss = false;
    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback networkCallback;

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
                .setAudioAttributes(audioAttributes, false)
                .setHandleAudioBecomingNoisy(true)
                .build();
                setupAudioFocus();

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

        player.addListener(new Player.Listener() {
            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                long now = System.currentTimeMillis();
                if (isPlaying) {
                    shouldBePlaying = true;
                    isWaitingReconnect = false;
                    lastAudioTick = now;
                    pauseStartedAt = 0;
                } else {
                    if (pauseStartedAt == 0 && !isJumpingLive) {
                        pauseStartedAt = now;
                    }
                }
            }

                      @Override
            public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                if (playWhenReady && !isJumpingLive) {
                    shouldBePlaying = true;
                    long now = System.currentTimeMillis();
                    long lagPause = pauseStartedAt > 0 ? (now - pauseStartedAt) : 0;
                    long lagTick = lastAudioTick > 0 ? (now - lastAudioTick) : 0;
                    pauseStartedAt = 0;
                    if (lagPause > 10000 || lagTick > 35000) {
                        jumpToLiveStream();
                    }
                } else if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                    shouldBePlaying = false;
                    isWaitingReconnect = false;
                    mainHandler.removeCallbacks(reconnectRunnable);
                }
            }



            @Override
            public void onPlaybackStateChanged(int playbackState) {
                if (playbackState == Player.STATE_ENDED && shouldBePlaying && !isJumpingLive) {
                    scheduleReconnect(2000);
                }
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                if (shouldBePlaying) {
                    scheduleReconnect(2500);
                }
            }
        });
        player.setMediaItem(buildMediaItem(currentTrack, STREAM_URL + "?t=" + System.currentTimeMillis()));
        player.prepare();

        registerNetworkWatcher();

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

        mainHandler.post(trackFetcher);
        mainHandler.postDelayed(streamWatchdog, 5000);
    }

    private void jumpToLiveStream() {
        if (player == null || isJumpingLive) return;
        isJumpingLive = true;
        isWaitingReconnect = false;
        mainHandler.removeCallbacks(reconnectRunnable);
        try {
            player.stop();
            player.setMediaItem(buildMediaItem(currentTrack, STREAM_URL + "?t=" + System.currentTimeMillis()));
            player.prepare();
            player.play();
            lastAudioTick = System.currentTimeMillis();
            pauseStartedAt = 0;
        } catch (Exception ignored) {
            scheduleReconnect(2500);
        } finally {
            mainHandler.postDelayed(() -> isJumpingLive = false, 800);
        }
    }

    private void scheduleReconnect(long delayMs) {
        if (!shouldBePlaying) return;
        isWaitingReconnect = true;
        mainHandler.removeCallbacks(reconnectRunnable);
        mainHandler.postDelayed(reconnectRunnable, delayMs);
    }

    private final Runnable reconnectRunnable = () -> {
        if (shouldBePlaying) {
            jumpToLiveStream();
        }
    };

        private long micBusyStartedAt = 0;
    private long lastPlaybackPos = -1;
    private long posStuckSince = 0;

    private final Runnable streamWatchdog = new Runnable() {
        @Override
        public void run() {
            boolean micBusy = false;
            if (audioManager != null) {
                if (audioManager.getMode() != AudioManager.MODE_NORMAL) {
                    micBusy = true;
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    try {
                        if (!audioManager.getActiveRecordingConfigurations().isEmpty()) {
                            micBusy = true;
                        }
                    } catch (Exception ignored) {}
                }
            }

            long now = System.currentTimeMillis();
            if (micBusy) {
                if (micBusyStartedAt == 0 && (shouldBePlaying || (player != null && player.isPlaying()))) {
                    micBusyStartedAt = now;
                }
            } else if (micBusyStartedAt > 0) {
                long lagMic = now - micBusyStartedAt;
                micBusyStartedAt = 0;
                shouldBePlaying = true;
                pausedByFocusLoss = false;
                pauseStartedAt = 0;
                posStuckSince = 0;
                setupAudioFocus();
                if (lagMic > 10000) {
                    jumpToLiveStream();
                } else if (player != null) {
                    player.prepare();
                    player.play();
                }
            } else if (player != null && player.isPlaying()) {
                lastAudioTick = now;
                long curPos = player.getCurrentPosition();
                if (curPos == lastPlaybackPos && !isJumpingLive) {
                    if (posStuckSince == 0) {
                        posStuckSince = now;
                    } else if ((now - posStuckSince) > 2500) {
                        posStuckSince = 0;
                        lastPlaybackPos = -1;
                        jumpToLiveStream();
                    }
                } else {
                    lastPlaybackPos = curPos;
                    posStuckSince = 0;
                }
            } else if (shouldBePlaying && !isJumpingLive && !isWaitingReconnect) {
                if (lastAudioTick > 0 && (now - lastAudioTick) > 2500) {
                    jumpToLiveStream();
                }
            }
            mainHandler.postDelayed(this, 600);
        }
    };


    private void registerNetworkWatcher() {
        try {
            connectivityManager = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (connectivityManager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                networkCallback = new ConnectivityManager.NetworkCallback() {
                    @Override
                    public void onAvailable(@NonNull Network network) {
                        mainHandler.post(() -> {
                            if (shouldBePlaying && isWaitingReconnect) {
                                scheduleReconnect(1500);
                            }
                        });
                    }
                };
                connectivityManager.registerDefaultNetworkCallback(networkCallback);
            }
        } catch (Exception ignored) {}
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP_SERVICE.equals(intent.getAction())) {
            shouldBePlaying = false;
            isWaitingReconnect = false;
            mainHandler.removeCallbacks(reconnectRunnable);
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

    private MediaItem buildMediaItem(String trackTitle, String uri) {
        MediaMetadata meta = new MediaMetadata.Builder()
                .setTitle(trackTitle)
                .setArtist("ComfortFM")
                .build();
        return new MediaItem.Builder()
                .setUri(uri)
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
                        mainHandler.post(() -> {
                            if (player != null && player.getCurrentMediaItem() != null) {
                                String currentUri = player.getCurrentMediaItem().localConfiguration != null
                                        ? player.getCurrentMediaItem().localConfiguration.uri.toString()
                                        : STREAM_URL;
                                player.replaceMediaItem(0, buildMediaItem(currentTrack, currentUri));
                            }
                        });
                    }
                    long nowMs = System.currentTimeMillis();
                    if (isPlayingFlag && nowMs - lastPingTime >= 10000) {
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
            mainHandler.postDelayed(this, 3000);
        }
    };

    @Override
    public MediaSession onGetSession(MediaSession.ControllerInfo controllerInfo) {
        return mediaSession;
    }

    @Override
    public void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        if (connectivityManager != null && networkCallback != null) {
            try { connectivityManager.unregisterNetworkCallback(networkCallback); } catch (Exception ignored) {}
        }
        if (equalizer != null) { equalizer.release(); equalizer = null; }
        if (bassBoost != null) { bassBoost.release(); bassBoost = null; }
        if (mediaSession != null) { mediaSession.release(); mediaSession = null; }
        if (player != null) { player.release(); player = null; }
        super.onDestroy();
    }
        private void setupAudioFocus() {
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (audioManager == null) return;

        AudioManager.OnAudioFocusChangeListener focusListener = focusChange -> {
            mainHandler.post(() -> {
                if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                        || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                    if (player != null && shouldBePlaying) {
                        pausedByFocusLoss = true;
                        pauseStartedAt = System.currentTimeMillis();
                        player.pause();
                    }
                } else if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
                    if (player != null && shouldBePlaying) {
                        pausedByFocusLoss = true;
                        pauseStartedAt = System.currentTimeMillis();
                        player.pause();
                    }
                } else if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
                    if (pausedByFocusLoss && shouldBePlaying) {
                        pausedByFocusLoss = false;
                        long lagPause = pauseStartedAt > 0 ? (System.currentTimeMillis() - pauseStartedAt) : 0;
                        pauseStartedAt = 0;
                        if (lagPause > 10000) {
                            jumpToLiveStream();
                        } else if (player != null) {
                            player.play();
                        }
                    }
                }
            });
        };

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            android.media.AudioAttributes attrs = new android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build();
            audioFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attrs)
                    .setOnAudioFocusChangeListener(focusListener)
                    .build();
            audioManager.requestAudioFocus(audioFocusRequest);
        } else {
            audioManager.requestAudioFocus(
                    focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        }
    }

}
