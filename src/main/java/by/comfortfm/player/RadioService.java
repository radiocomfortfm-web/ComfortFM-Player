package by.comfortfm.player;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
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
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.CommandButton;
import androidx.media3.session.MediaNotification;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;
import androidx.media3.session.MediaStyleNotificationHelper;
import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

@OptIn(markerClass = UnstableApi.class)
public class RadioService extends MediaSessionService {

    private static final String BASE_HOST = "https://" + "comfortfm" + ".by";
    private static final String APP_SECRET_KEY = "cfm_secret_9284_key";
    private static final String SESSION_SID = "app_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);

    public static final String STREAM_URL = BASE_HOST + "/play/stream.php?src=app&app_key=" + APP_SECRET_KEY + "&sid=" + SESSION_SID;
    public static final String TRACK_URL = BASE_HOST + "/trekonline-1.txt";
    public static final String PING_URL = BASE_HOST + "/play/online.php?ping=1&src=app&app_key=" + APP_SECRET_KEY + "&sid=" + SESSION_SID;
    public static final String ACTION_STOP_SERVICE = "BY_COMFORTFM_ACTION_STOP";
    private static final String CHANNEL_ID = "comfortfm_radio_channel";

    public static ExoPlayer player;
    public static Equalizer equalizer;
    public static BassBoost bassBoost;
    public static String currentTrack = "Прямой эфир ComfortFM";
    public static String currentTrackHtml = "Прямой эфир ComfortFM";
    public static float internalVolume = 1.0f;
    public static boolean keepPlayingOnHeadsetDisconnect = true;

    private MediaSession mediaSession;
    private Bitmap logoBitmap;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private long lastAudioTick = 0;
    private long pauseStartedAt = 0;
    private long lastPingTime = 0;
    public static boolean shouldBePlaying = false;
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
        setupAudioFocus();

        SharedPreferences prefs = getSharedPreferences("ComfortFMPrefs", MODE_PRIVATE);
        internalVolume = prefs.getFloat("volume", 1.0f);
        keepPlayingOnHeadsetDisconnect = prefs.getBoolean("keep_playing_bt", true);
        logoBitmap = BitmapFactory.decodeResource(getResources(), R.drawable.ic_launcher);

        AudioAttributes audioAttributes = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build();

        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                        15000, // minBufferMs (15 сек минимум в запасе)
                        30000, // maxBufferMs (до 30 сек буфера)
                        1500,  // bufferForPlaybackMs (быстрый старт за 1.5 сек)
                        3000   // bufferForPlaybackAfterRebufferMs (3 сек после сбоя сети)
                )
                .setPrioritizeTimeOverSizeThresholds(true)
                .build();

        player = new ExoPlayer.Builder(this)
                .setLoadControl(loadControl)
                .setAudioAttributes(audioAttributes, true)
                .setHandleAudioBecomingNoisy(!keepPlayingOnHeadsetDisconnect)
                .build();
        player.setVolume(internalVolume);
        player.setMediaItem(buildMediaItem(currentTrack, STREAM_URL + "&t=" + System.currentTimeMillis()), false);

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
                    sendPingAsync(false);
                } else {
                    if (pauseStartedAt == 0 && !isJumpingLive) {
                        pauseStartedAt = now;
                    }
                    if (!isJumpingLive) {
                        sendPingAsync(true);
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
                    if (player.getPlaybackState() == Player.STATE_IDLE || lagPause > 10000 || lagTick > 35000) {
                        jumpToLiveStream();
                    }
                } else if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                    shouldBePlaying = false;
                    isWaitingReconnect = false;
                    pauseStartedAt = System.currentTimeMillis();
                    mainHandler.removeCallbacks(reconnectRunnable);
                    sendPingAsync(true);
                }
            }

            @Override
            public void onPlaybackSuppressionReasonChanged(int playbackSuppressionReason) {
                long now = System.currentTimeMillis();
                if (playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
                    if (pauseStartedAt == 0) pauseStartedAt = now;
                } else {
                    long lag = pauseStartedAt > 0 ? (now - pauseStartedAt) : 0;
                    pauseStartedAt = 0;
                    if (shouldBePlaying && !isJumpingLive && lag > 6000) {
                        jumpToLiveStream();
                    }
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

        registerNetworkWatcher();

        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent sessionActivity = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        mediaSession = new MediaSession.Builder(this, player)
                .setSessionActivity(sessionActivity)
                .setCallback(new MediaSession.Callback() {
                    @Override
                    public ListenableFuture<MediaSession.MediaItemsWithStartPosition> onPlaybackResumption(
                            MediaSession session, MediaSession.ControllerInfo controller) {
                        shouldBePlaying = true;
                        MediaItem liveItem = buildMediaItem(
                                currentTrack, STREAM_URL + "&t=" + System.currentTimeMillis());
                        return Futures.immediateFuture(
                                new MediaSession.MediaItemsWithStartPosition(
                                        ImmutableList.of(liveItem), 0, C.TIME_UNSET));
                    }
                })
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
                PendingIntent stopPending = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? PendingIntent.getForegroundService(
                                RadioService.this, 1, stopIntent,
                                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
                        : PendingIntent.getService(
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

    private void sendPingAsync(final boolean isStop) {
        new Thread(() -> {
            HttpURLConnection pingConn = null;
            try {
                long nowMs = System.currentTimeMillis();
                if (!isStop) lastPingTime = nowMs;
                String targetUrl = PING_URL + (isStop ? "&stop=1" : "") + "&t=" + nowMs;
                pingConn = (HttpURLConnection) new URL(targetUrl).openConnection();
                pingConn.setConnectTimeout(2500);
                pingConn.setReadTimeout(2500);
                pingConn.getResponseCode();
            } catch (Exception ignored) {
            } finally {
                if (pingConn != null) pingConn.disconnect();
            }
        }).start();
    }

    public static void setKeepPlayingOnHeadsetDisconnect(boolean keepPlaying) {
        keepPlayingOnHeadsetDisconnect = keepPlaying;
        if (player != null) {
            player.setHandleAudioBecomingNoisy(!keepPlaying);
        }
    }

    private void jumpToLiveStream() {
        if (player == null || isJumpingLive) return;
        isJumpingLive = true;
        isWaitingReconnect = false;
        mainHandler.removeCallbacks(reconnectRunnable);
        try {
            player.stop();
            player.clearMediaItems();
            player.setMediaItem(buildMediaItem(currentTrack, STREAM_URL + "&t=" + System.currentTimeMillis()));
            player.prepare();
            player.play();
            lastAudioTick = System.currentTimeMillis();
            pauseStartedAt = 0;
        } catch (Exception ignored) {
            scheduleReconnect(2500);
        } finally {
            mainHandler.postDelayed(() -> isJumpingLive = false, 1500);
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

    private final Runnable streamWatchdog = new Runnable() {
        @Override
        public void run() {
            long now = System.currentTimeMillis();
            if (player != null && player.isPlaying()) {
                lastAudioTick = now;
            } else if (player != null && player.getPlayWhenReady()
                    && player.getPlaybackSuppressionReason() == Player.PLAYBACK_SUPPRESSION_REASON_NONE
                    && shouldBePlaying && !isJumpingLive && !isWaitingReconnect) {
                if (lastAudioTick > 0 && (now - lastAudioTick) > 25000) {
                    jumpToLiveStream();
                }
            } else if (pausedByFocusLoss && shouldBePlaying) {
                if (pauseStartedAt > 0 && (now - pauseStartedAt) > 2000 && tryReclaimAudioFocus()) {
                    pausedByFocusLoss = false;
                    pauseStartedAt = 0;
                    jumpToLiveStream();
                }
            }

            mainHandler.postDelayed(this, 1000);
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
            sendPingAsync(true);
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
    public void onUpdateNotification(MediaSession session, boolean startInForegroundRequired) {
        super.onUpdateNotification(session, true);
    }

    @Override
    public void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        sendPingAsync(true);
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
                    .setAcceptsDelayedFocusGain(true)
                    .setOnAudioFocusChangeListener(focusListener)
                    .build();
            audioManager.requestAudioFocus(audioFocusRequest);
        } else {
            audioManager.requestAudioFocus(
                    focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        }
    }

    private boolean tryReclaimAudioFocus() {
        if (audioManager == null) return false;
        int res;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && audioFocusRequest != null) {
            res = audioManager.requestAudioFocus(audioFocusRequest);
        } else {
            res = audioManager.requestAudioFocus(
                    null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        }
        return res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }
}
