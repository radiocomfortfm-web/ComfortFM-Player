package by.comfortfm.player;

import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

public class RadioService extends MediaSessionService {

    public static final String STREAM_URL = "https://comfortfm.by/play/stream.php";
    public static ExoPlayer player;
    public static Equalizer equalizer;
    public static BassBoost bassBoost;
    public static String currentTrack = "Прямой эфир ComfortFM";
    public static float internalVolume = 1.0f;

    private MediaSession mediaSession;

    @OptIn(markerClass = UnstableApi.class)
    @Override
    public void onCreate() {
        super.onCreate();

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
            bassBoost = new BassBoost(0, sessionId);
            bassBoost.setEnabled(true);
        } catch (Exception ignored) {}

        player.addListener(new Player.Listener() {
            @Override
            public void onMediaMetadataChanged(MediaMetadata mediaMetadata) {
                if (mediaMetadata.title != null && mediaMetadata.title.length() > 0) {
                    currentTrack = mediaMetadata.title.toString();
                }
            }
        });

        MediaItem mediaItem = MediaItem.fromUri(STREAM_URL);
        player.setMediaItem(mediaItem);
        player.prepare();

        mediaSession = new MediaSession.Builder(this, player).build();
    }

    @Override
    public MediaSession onGetSession(MediaSession.ControllerInfo controllerInfo) {
        return mediaSession;
    }

    @Override
    public void onDestroy() {
        if (equalizer != null) { equalizer.release(); equalizer = null; }
        if (bassBoost != null) { bassBoost.release(); bassBoost = null; }
        if (mediaSession != null) { mediaSession.release(); mediaSession = null; }
        if (player != null) { player.release(); player = null; }
        super.onDestroy();
    }
}
