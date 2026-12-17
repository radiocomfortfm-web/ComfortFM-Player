package by.comfortfm.player;

import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Html;
import android.view.Gravity;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.media3.common.MediaItem;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private static final int CURRENT_VERSION = 50;
    private static final String VERSION_LABEL = "ver 1.50";
    private static final String BASE_HOST = "https://" + "comfortfm" + ".by";
    private static final String VERSION_URL = BASE_HOST + "/version.txt";
    private static final String APK_URL = BASE_HOST + "/download_apk.php?src=app";

    private static final String UPLOAD_URL = BASE_HOST + "/upload_box.php";
    private static final String UPLOADS_LIST_URL = BASE_HOST + "/uploads_list.php";

    private MediaController controller;
    private TextView statusView, trackView, volLabel;
    private Button btnPlay, btnStop;
    private LinearLayout eqContainer;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean eqBuilt = false;
    private boolean updateDialogShown = false;
    private boolean updateDownloading = false;
    private File pendingApkFile = null;
    private ValueCallback<Uri[]> filePathCallback;
    private String lastMeasuredTrack = "";
    private long trackStartTimeMs = 0L;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.parseColor("#0D0F14"));
        getWindow().setNavigationBarColor(Color.parseColor("#0D0F14"));

        prefs = getSharedPreferences("ComfortFMPrefs", MODE_PRIVATE);

        handler.postDelayed(() -> {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
                if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                    try {
                        android.content.Intent i = new android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                        i.setData(android.net.Uri.parse("package:" + getPackageName()));
                        startActivity(i);
                    } catch (Exception ignored) {}
                }
            }
        }, 800);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#0D0F14"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(48, 36, 48, 60);
        scroll.addView(root);

        TextView verBadge = new TextView(this);
        verBadge.setText(VERSION_LABEL);
        verBadge.setTextColor(Color.parseColor("#9AA4B8"));
        verBadge.setTextSize(11);
        verBadge.setGravity(Gravity.END);
        verBadge.setPadding(0, 0, 0, 8);
        root.addView(verBadge, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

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
        LinearLayout.LayoutParams eqParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        eqParams.bottomMargin = 32;
        root.addView(eqContainer, eqParams);

        boolean keepPlayingBt = prefs.getBoolean("keep_playing_bt", true);
        RadioService.setKeepPlayingOnHeadsetDisconnect(keepPlayingBt);

        Button btnHeadsetMode = new Button(this);
        btnHeadsetMode.setAllCaps(false);
        btnHeadsetMode.setTextSize(13);
        btnHeadsetMode.setTextColor(Color.WHITE);
        btnHeadsetMode.setPadding(24, 18, 24, 18);

        GradientDrawable btBg = new GradientDrawable();
        btBg.setCornerRadius(24);
        btBg.setColor(Color.parseColor(keepPlayingBt ? "#1B3A2F" : "#232A38"));
        btnHeadsetMode.setBackground(btBg);
        btnHeadsetMode.setText(keepPlayingBt
                ? "🎧 Наушники вернули в кейс → В динамик 🔊"
                : "🎧 Наушники вернули в кейс → Пауза ⏸️");

        LinearLayout.LayoutParams btParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        btParams.bottomMargin = 32;
        root.addView(btnHeadsetMode, btParams);

        btnHeadsetMode.setOnClickListener(v -> {
            boolean newState = !prefs.getBoolean("keep_playing_bt", true);
            prefs.edit().putBoolean("keep_playing_bt", newState).apply();
            RadioService.setKeepPlayingOnHeadsetDisconnect(newState);

            btBg.setColor(Color.parseColor(newState ? "#1B3A2F" : "#232A38"));
            btnHeadsetMode.setText(newState
                    ? "🎧 Наушники вернули в кейс → В динамик 🔊"
                    : "🎧 Наушники вернули в кейс → Пауза ⏸️");

            android.widget.Toast.makeText(this,
                    newState
                            ? "Убрали наушники в кейс — музыка продолжит играть через динамик"
                            : "Убрали наушники в кейс — музыка встанет на паузу",
                    android.widget.Toast.LENGTH_SHORT).show();
        });

        Button btnUploadToggle = new Button(this);
        btnUploadToggle.setAllCaps(false);
        btnUploadToggle.setTextSize(13);
        btnUploadToggle.setTextColor(Color.WHITE);
        btnUploadToggle.setPadding(24, 18, 24, 18);
        GradientDrawable upBg = new GradientDrawable();
        upBg.setCornerRadius(24);
        upBg.setColor(Color.parseColor("#1E293B"));
        btnUploadToggle.setBackground(upBg);
        btnUploadToggle.setText("📤 Отправить трек в эфир");
        LinearLayout.LayoutParams upBtnParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        upBtnParams.bottomMargin = 24;
        root.addView(btnUploadToggle, upBtnParams);

        WebView uploadWebView = new WebView(this);
        uploadWebView.setVisibility(android.view.View.GONE);
        uploadWebView.setBackgroundColor(Color.BLACK);
        WebSettings ws = uploadWebView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(true);

        uploadWebView.addJavascriptInterface(new UploadBridge(), "AndroidBridge");

        uploadWebView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                String hookJs =
                        "(function(){" +
                        "  var el = document.getElementById('statusMsg');" +
                        "  if (!el || el.__hooked) return;" +
                        "  el.__hooked = true;" +
                        "  var lastTxt = '';" +
                        "  var obs = new MutationObserver(function(){" +
                        "    var t = (el.textContent || '').trim();" +
                        "    if (!t || t === lastTxt || t.indexOf('Проверка длительности') === 0) return;" +
                        "    lastTxt = t;" +
                        "    var ok = (el.style.color === 'rgb(16, 185, 129)' || el.style.color === '#10b981');" +
                        "    if (window.AndroidBridge) AndroidBridge.onServerStatus(t, ok);" +
                        "  });" +
                        "  obs.observe(el, { childList: true, characterData: true, subtree: true });" +
                        "})();";
                view.evaluateJavascript(hookJs, null);
            }
        });

        uploadWebView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                filePathCallback = callback;
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("audio/mpeg");
                startActivityForResult(Intent.createChooser(intent, "Выберите MP3 трек"), 1002);
                return true;
            }
        });
        LinearLayout.LayoutParams webParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 940);
        webParams.bottomMargin = 32;
        root.addView(uploadWebView, webParams);

        btnUploadToggle.setOnClickListener(v -> {
            if (uploadWebView.getVisibility() == android.view.View.GONE) {
                uploadWebView.setVisibility(android.view.View.VISIBLE);
                btnUploadToggle.setText("✖ Закрыть отправку трека");
                if (uploadWebView.getUrl() == null) {
                    uploadWebView.loadUrl(UPLOAD_URL);
                }
            } else {
                uploadWebView.setVisibility(android.view.View.GONE);
                btnUploadToggle.setText("📤 Отправить трек в эфир");
            }
        });

        WebView uploadsListWebView = new WebView(this);
        uploadsListWebView.setBackgroundColor(Color.parseColor("#0D0F14"));
        WebSettings listWs = uploadsListWebView.getSettings();
        listWs.setJavaScriptEnabled(true);
        listWs.setDomStorageEnabled(true);
        listWs.setUseWideViewPort(true);
        listWs.setLoadWithOverviewMode(true);
        listWs.setBuiltInZoomControls(true);
        listWs.setDisplayZoomControls(false);
        uploadsListWebView.setWebViewClient(new WebViewClient());
        uploadsListWebView.setOnTouchListener((v, event) -> {
            v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });
        uploadsListWebView.loadUrl(UPLOADS_LIST_URL);
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 850);
        listParams.bottomMargin = 24;
        root.addView(uploadsListWebView, listParams);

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
        checkForUpdatesSilently();
    }

    private class UploadBridge {
        @JavascriptInterface
        public void onServerStatus(final String text, final boolean isOk) {
            if (text == null || text.trim().isEmpty()) return;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle(isOk ? "✅ Трек принят в эфир" : "⚠️ Отправка отклонена")
                            .setMessage(text.trim())
                            .setPositiveButton("Понятно", null)
                            .show();
                }
            });
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pendingApkFile != null && pendingApkFile.exists() && !updateDialogShown) {
            showMandatoryInstallDialog(pendingApkFile, prefs.getInt("ready_update_ver", CURRENT_VERSION + 1));
        } else {
            checkForUpdatesSilently();
        }
    }

    private void checkForUpdatesSilently() {
        if (updateDownloading || updateDialogShown) return;

        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(VERSION_URL + "?t=" + System.currentTimeMillis());
                conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(5000);
                conn.setUseCaches(false);

                if (conn.getResponseCode() == 200) {
                    BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                    String line = reader.readLine();
                    reader.close();

                    if (line != null) {
                        int serverVer = Integer.parseInt(line.trim());
                        if (serverVer > CURRENT_VERSION) {
                            File targetApk = new File(getCacheDir(), "ComfortFM_v" + serverVer + ".apk");
                            if (targetApk.exists() && targetApk.length() > 1000000
                                    && prefs.getInt("ready_update_ver", 0) == serverVer) {
                                pendingApkFile = targetApk;
                                runOnUiThread(() -> showMandatoryInstallDialog(targetApk, serverVer));
                            } else {
                                downloadUpdateWithResume(serverVer);
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private void downloadUpdateWithResume(int serverVer) {
        if (updateDownloading) return;
        updateDownloading = true;

        File partFile = new File(getCacheDir(), "ComfortFM_v" + serverVer + ".part");
        File finalFile = new File(getCacheDir(), "ComfortFM_v" + serverVer + ".apk");

        try {
            long existingBytes = partFile.exists() ? partFile.length() : 0L;
            URL url = new URL(APK_URL + "?v=" + serverVer);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setUseCaches(false);

            if (existingBytes > 0) {
                conn.setRequestProperty("Range", "bytes=" + existingBytes + "-");
            }

            int code = conn.getResponseCode();
            boolean append = (code == 206);
            if (code == 200) {
                existingBytes = 0L;
            } else if (code != 206) {
                conn.disconnect();
                updateDownloading = false;
                return;
            }

            InputStream in = conn.getInputStream();
            FileOutputStream out = new FileOutputStream(partFile, append);
            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = in.read(buffer)) != -1) {
                out.write(buffer, 0, bytesRead);
            }
            out.flush();
            out.close();
            in.close();
            conn.disconnect();

            if (partFile.exists() && partFile.length() > 1000000) {
                if (finalFile.exists()) finalFile.delete();
                if (partFile.renameTo(finalFile)) {
                    prefs.edit().putInt("ready_update_ver", serverVer).apply();
                    pendingApkFile = finalFile;
                    runOnUiThread(() -> showMandatoryInstallDialog(finalFile, serverVer));
                }
            }
        } catch (Exception ignored) {
        } finally {
            updateDownloading = false;
        }
    }

    private void showMandatoryInstallDialog(File apkFile, int serverVer) {
        if (isFinishing() || updateDialogShown) return;
        updateDialogShown = true;

        String verText = "ver 1." + serverVer;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Доступно обновление (" + verText + ")")
                .setMessage("Новая версия ComfortFM уже загружена и готова к установке. Для продолжения работы необходимо обновить плеер.")
                .setCancelable(false)
                .setPositiveButton("Установить сейчас", null)
                .create();

        dialog.setOnShowListener(d -> {
            Button btn = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            btn.setOnClickListener(v -> installApk(apkFile));
        });

        dialog.show();
    }

    private void installApk(File apkFile) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (!getPackageManager().canRequestPackageInstalls()) {
                    updateDialogShown = false;
                    Intent permIntent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + getPackageName()));
                    startActivity(permIntent);
                    return;
                }
            }

            Uri apkUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", apkFile);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception ignored) {}
    }

    private final Runnable uiUpdater = new Runnable() {
        @Override
        public void run() {
            String rawHtml = RadioService.currentTrackHtml != null ? RadioService.currentTrackHtml : "";
            String plainTrack = RadioService.currentTrack != null ? RadioService.currentTrack : "";
            android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(
                    Html.fromHtml(rawHtml, Html.FROM_HTML_MODE_LEGACY));
            if (!plainTrack.isEmpty() && !plainTrack.contains("Прямой эфир")) {
                if (!plainTrack.equals(lastMeasuredTrack)) {
                    lastMeasuredTrack = plainTrack;
                    trackStartTimeMs = System.currentTimeMillis();
                }
                long elapsedSec = (System.currentTimeMillis() - trackStartTimeMs) / 1000L;
                long mins = elapsedSec / 60L;
                long secs = elapsedSec % 60L;
                String timerText = String.format("  [%02d:%02d]", mins, secs);
                int start = sb.length();
                sb.append(timerText);
                sb.setSpan(new android.text.style.ForegroundColorSpan(Color.parseColor("#888888")),
                        start, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new android.text.style.RelativeSizeSpan(0.85f),
                        start, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else {
                lastMeasuredTrack = "";
            }
            trackView.setText(sb);

            if (controller != null && controller.isPlaying()) {
                btnPlay.setText("⏸");
                statusView.setText("● В ЭФИРЕ");
                statusView.setTextColor(Color.parseColor("#00E676"));
            } else {
                btnPlay.setText("▶");
                statusView.setText("● ГОТОВ К ЭФИРУ");
                statusView.setTextColor(Color.parseColor("#8A9AB0"));
            }

            if (!eqBuilt && RadioService.equalizer != null) {
                buildEqualizerUI();
                eqBuilt = true;
            }
            handler.postDelayed(this, 800);
        }
    };

    private short getPreset136Level(short band, short bands, short min, short max) {
        short raw;
        if (band == 0) raw = 300;
        else if (band == 1) raw = 900;
        else if (band == bands - 1) raw = 300;
        else raw = 0;
        if (raw < min) raw = min;
        if (raw > max) raw = max;
        return raw;
    }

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
        short min = range[0];
        short max = range[1];

        List<SeekBar> bandBars = new ArrayList<>();

        for (short i = 0; i < bands; i++) {
            final short band = i;
            int freqHz = RadioService.equalizer.getCenterFreq(band) / 1000;
            short defVal = getPreset136Level(band, bands, min, max);

            if (!prefs.contains("eq_" + band) && RadioService.equalizer != null) {
                RadioService.equalizer.setBandLevel(band, defVal);
                prefs.edit().putInt("eq_" + band, defVal).apply();
            }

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
            if (!prefs.contains("bass")) {
                RadioService.bassBoost.setStrength((short) 0);
                prefs.edit().putInt("bass", 0).apply();
            }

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
                short defVal = getPreset136Level(i, (short) bandBars.size(), min, max);
                if (RadioService.equalizer != null) RadioService.equalizer.setBandLevel(i, defVal);
                bandBars.get(i).setProgress(defVal - min);
                ed.putInt("eq_" + i, defVal);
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

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 1002 && filePathCallback != null) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                results = new Uri[]{data.getData()};
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        }
    }
}
