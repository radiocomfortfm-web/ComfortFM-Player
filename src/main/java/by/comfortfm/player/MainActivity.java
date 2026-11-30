package by.comfortfm.player;

import android.content.ComponentName;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Html;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.MediaItem;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private MediaController controller;
    private TextView statusView, trackView, volLabel;
    private Button btnPlay, btnStop;
    private LinearLayout eqContainer;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean eqBuilt = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("ComfortFMPrefs", MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#0D0F14"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(48, 60, 48, 60);
        scroll.addView(root);

        statusView = new TextView(this);
        statusView.setText("● ГОТОВ К ЭФИРУ");
        statusView.setTextColor(Color.parseColor("#9AA4B8"));
        statusView.setTextSize(13);
        statusView.setTypeface(null, Typeface.BOLD);
        statusView.setGravity(Gravity.CENTER);
        statusView.setPadding(0, 0, 0, 24);
        root.addView(statusView);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_launcher);
        LinearLayout.LayoutParams logoParams = new LinearLayout.LayoutParams(340, 340);
        logoParams.gravity = Gravity.CENTER_HORIZONTAL;
        logoParams.bottomMargin = 24;
        root.addView(logo, logoParams);

        TextView title = new TextView(this);
        title.setText("ComfortFM");
        title.setTextColor(Color.WHITE);
        title.setTextSize(28);
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        root.addView(title, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        trackView = new TextView(this);
        trackView.setText(RadioService.currentTrack);
        trackView.setTextColor(Color.parseColor("#00E5FF"));
        trackView.setTextSize(15);
        trackView.setGravity(Gravity.CENTER);
        trackView.setPadding(16, 16, 16, 36);
        root.addView(trackView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);
        btnRow.setPadding(0, 0, 0, 36);
        root.addView(btnRow);

        btnPlay = new Button(this);
        btnPlay.setText("▶");
        btnPlay.setTextSize(26);
        btnPlay.setTextColor(Color.WHITE);
        GradientDrawable playBg = new GradientDrawable();
        playBg.setShape(GradientDrawable.OVAL);
        playBg.setColor(Color.parseColor("#2979FF"));
        btnPlay.setBackground(playBg);
        LinearLayout.LayoutParams playParams = new LinearLayout.LayoutParams(190, 190);
        playParams.rightMargin = 36;
        btnRow.addView(btnPlay, playParams);

        btnStop = new Button(this);
        btnStop.setText("■");
        btnStop.setTextSize(18);
        btnStop.setTextColor(Color.LTGRAY);
        GradientDrawable stopBg = new GradientDrawable();
        stopBg.setShape(GradientDrawable.OVAL);
        stopBg.setColor(Color.parseColor("#1E2430"));
        btnStop.setBackground(stopBg);
        btnRow.addView(btnStop, new LinearLayout.LayoutParams(130, 130));

        int savedVol = Math.round(prefs.getFloat("volume", 1.0f) * 100);
        volLabel = new TextView(this);
        volLabel.setText("Громкость плеера: " + savedVol + "%");
        volLabel.setTextColor(Color.parseColor("#9AA4B8"));
        volLabel.setTextSize(14);
        volLabel.setGravity(Gravity.CENTER);
        root.addView(volLabel);

        SeekBar volSeek = new SeekBar(this);
        volSeek.setMax(100);
        volSeek.setProgress(savedVol);
        LinearLayout.LayoutParams volParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        volParams.topMargin = 12;
        volParams.bottomMargin = 36;
        root.addView(volSeek, volParams);

        eqContainer = new LinearLayout(this);
        eqContainer.setOrientation(LinearLayout.VERTICAL);
        eqContainer.setPadding(24, 24, 24, 24);
        GradientDrawable eqBg = new GradientDrawable();
        eqBg.setColor(Color.parseColor("#151922"));
        eqBg.setCornerRadius(32);
        eqContainer.setBackground(eqBg);
        root.addView(eqContainer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        setContentView(scroll);
              btnPlay.setOnClickListener(v -> {
            if (controller == null) return;
            if (controller.isPlaying()) {
                RadioService.shouldBePlaying = false;
                controller.pause();
            } else {
                RadioService.shouldBePlaying = true;
                controller.setMediaItem(MediaItem.fromUri(RadioService.STREAM_URL));
                controller.prepare();
                controller.play();
            }
        });

        btnStop.setOnClickListener(v -> {
            if (controller != null) {
                RadioService.shouldBePlaying = false;
                controller.stop();
            }
        });

        volSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float vol = progress / 100f;
                RadioService.internalVolume = vol;
                volLabel.setText("Громкость плеера: " + progress + "%");
                prefs.edit().putFloat("volume", vol).apply();
                if (RadioService.player != null) {
                    RadioService.player.setVolume(vol);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        handler.post(uiUpdater);
    }

      private long pausedSince = 0;

    private final Runnable uiUpdater = new Runnable() {
        @Override
        public void run() {
            trackView.setText(Html.fromHtml(RadioService.currentTrackHtml, Html.FROM_HTML_MODE_LEGACY));
            long now = System.currentTimeMillis();
            if (controller != null && controller.isPlaying()) {
                pausedSince = 0;
                btnPlay.setText("⏸");
                statusView.setText("● В ЭФИРЕ");
                statusView.setTextColor(Color.parseColor("#00E676"));
            } else {
                btnPlay.setText("▶");
                statusView.setText("● ГОТОВ К ЭФИРУ");
                statusView.setTextColor(Color.parseColor("#8A9AB0"));
                if (controller != null && RadioService.shouldBePlaying) {
                    if (pausedSince == 0) {
                        pausedSince = now;
                    } else if ((now - pausedSince) > 2500) {
                        pausedSince = now;
                        controller.stop();
                        controller.clearMediaItems();
                        controller.setMediaItem(MediaItem.fromUri(RadioService.STREAM_URL + "?t=" + now));
                        controller.prepare();
                        controller.play();
                    }
                } else {
                    pausedSince = 0;
                }
            }

            if (!eqBuilt && RadioService.equalizer != null) {
                buildEqualizerUI();
                eqBuilt = true;
            }
            handler.postDelayed(this, 800);
        }
    };


    private void buildEqualizerUI() {
        TextView eqTitle = new TextView(this);
        eqTitle.setText("Эквалайзер и Бас (AIMP-модуль)");
        eqTitle.setTextColor(Color.WHITE);
        eqTitle.setTextSize(16);
        eqTitle.setTypeface(null, Typeface.BOLD);
        eqTitle.setPadding(0, 0, 0, 16);
        eqContainer.addView(eqTitle);

        short bands = RadioService.equalizer.getNumberOfBands();
        short[] range = RadioService.equalizer.getBandLevelRange();
        short min = range [0];
        short max = range [1];

        List<SeekBar> bandBars = new ArrayList<>();

        for (short i = 0; i < bands; i++) {
            final short band = i;
            int freqHz = RadioService.equalizer.getCenterFreq(band) / 1000;
            TextView lbl = new TextView(this);
            lbl.setText(freqHz + " Гц");
            lbl.setTextColor(Color.parseColor("#9AA4B8"));
            lbl.setTextSize(12);
            eqContainer.addView(lbl);

            SeekBar bar = new SeekBar(this);
            bar.setMax(max - min);
            bar.setProgress(RadioService.equalizer.getBandLevel(band) - min);
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (fromUser && RadioService.equalizer != null) {
                        short level = (short) (progress + min);
                        RadioService.equalizer.setBandLevel(band, level);
                        prefs.edit().putInt("eq_" + band, level).apply();
                    }
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
            bandBars.add(bar);
            eqContainer.addView(bar);
        }

        SeekBar bassBarRef = null;
        if (RadioService.bassBoost != null) {
            TextView bassLbl = new TextView(this);
            bassLbl.setText("Усиление басов (BassBoost)");
            bassLbl.setTextColor(Color.parseColor("#00E5FF"));
            bassLbl.setTextSize(13);
            bassLbl.setPadding(0, 16, 0, 4);
            eqContainer.addView(bassLbl);

            SeekBar bassBar = new SeekBar(this);
            bassBar.setMax(1000);
            bassBar.setProgress(prefs.getInt("bass", 0));
            bassBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (fromUser && RadioService.bassBoost != null) {
                        RadioService.bassBoost.setStrength((short) progress);
                        prefs.edit().putInt("bass", progress).apply();
                    }
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
            bassBarRef = bassBar;
            eqContainer.addView(bassBar);
        }

        final SeekBar finalBass = bassBarRef;
        Button resetBtn = new Button(this);
        resetBtn.setText("Сбросить эквалайзер");
        resetBtn.setTextColor(Color.WHITE);
        resetBtn.setTextSize(13);
        GradientDrawable resetBg = new GradientDrawable();
        resetBg.setColor(Color.parseColor("#232A38"));
        resetBg.setCornerRadius(20);
        resetBtn.setBackground(resetBg);
        LinearLayout.LayoutParams resetParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        resetParams.topMargin = 24;
        resetBtn.setOnClickListener(v -> {
            SharedPreferences.Editor ed = prefs.edit();
            for (short i = 0; i < bandBars.size(); i++) {
                if (RadioService.equalizer != null) RadioService.equalizer.setBandLevel(i, (short) 0);
                bandBars.get(i).setProgress(-min);
                ed.putInt("eq_" + i, 0);
            }
            if (RadioService.bassBoost != null) RadioService.bassBoost.setStrength((short) 0);
            if (finalBass != null) finalBass.setProgress(0);
            ed.putInt("bass", 0).apply();
        });
        eqContainer.addView(resetBtn, resetParams);
    }

    @Override
    protected void onStart() {
        super.onStart();
        SessionToken token = new SessionToken(this, new ComponentName(this, RadioService.class));
        ListenableFuture<MediaController> future = new MediaController.Builder(this, token).buildAsync();
        future.addListener(() -> {
            try {
                controller = future.get();
            } catch (Exception ignored) {}
        }, MoreExecutors.directExecutor());
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(uiUpdater);
        if (controller != null) controller.release();
        super.onDestroy();
    }
}
