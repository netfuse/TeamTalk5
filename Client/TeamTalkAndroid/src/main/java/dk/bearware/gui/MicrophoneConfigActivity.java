package dk.bearware.gui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.util.Locale;

import dk.bearware.backend.BleAudioStatusHelper;
import dk.bearware.backend.CustomMicCapture;
import dk.bearware.backend.MicConfig;
import dk.bearware.backend.StereoMixer;
import dk.bearware.backend.TeamTalkConnection;
import dk.bearware.backend.TeamTalkConnectionListener;
import dk.bearware.backend.TeamTalkService;
import dk.bearware.backend.ZoomMicHelper;
import dk.bearware.data.Permissions;

public class MicrophoneConfigActivity extends AppCompatActivity implements TeamTalkConnectionListener {

    private static final String PREF_LANG = "mic_cfg_lang";
    private static final int BG_PAGE = 0xFF10141A;
    private static final int BG_CARD = 0xFF1B222C;
    private static final int BG_ROW = 0xFF232C38;
    private static final int BG_ACCENT = 0xFF2B6CB0;
    private static final int BG_STOP = 0xFFB83232;
    private static final int COLOR_TEXT = 0xFFF3F6FA;
    private static final int COLOR_SUB = 0xFFB0BCCB;
    private static final int COLOR_OK = 0xFF4ADE80;
    private static final int COLOR_WARN = 0xFFFBBF24;
    private static final int COLOR_BAD = 0xFFF87171;

    private MicConfig micConfig;
    private BleAudioStatusHelper ownStatusHelper;
    private TeamTalkConnection mConnection;
    private AudioManager audioManager;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private AlertDialog activeDialog;

    private LinearLayout rootContainer;
    private boolean isFa = false;

    // Dynamic widgets
    private TextView statusTitleView;
    private TextView statusDetailView;
    private TextView meterView;
    private Button testBtn;

    // Test meter state
    private volatile boolean testing = false;
    private Thread testThread;
    private volatile String lastTestDetail = "";

    private AudioDeviceCallback audioDeviceCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        micConfig = new MicConfig(this);
        ownStatusHelper = new BleAudioStatusHelper(this);
        ownStatusHelper.setOnChangedListener(() -> uiHandler.post(this::refreshStatusCard));
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        mConnection = new TeamTalkConnection(this);

        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        isFa = "fa".equals(prefs.getString(PREF_LANG, "en"));

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG_PAGE);
        scroll.setFillViewport(true);

        rootContainer = new LinearLayout(this);
        rootContainer.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        rootContainer.setPadding(pad, pad, pad, dp(28));
        scroll.addView(rootContainer);

        setContentView(scroll);
        EdgeToEdgeHelper.enableEdgeToEdge(this);

        ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setDisplayHomeAsUpEnabled(true);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && audioManager != null) {
            audioDeviceCallback = new AudioDeviceCallback() {
                @Override
                public void onAudioDevicesAdded(AudioDeviceInfo[] addedDevices) {
                    uiHandler.post(MicrophoneConfigActivity.this::refreshStatusCard);
                }

                @Override
                public void onAudioDevicesRemoved(AudioDeviceInfo[] removedDevices) {
                    uiHandler.post(MicrophoneConfigActivity.this::refreshStatusCard);
                }
            };
            audioManager.registerAudioDeviceCallback(audioDeviceCallback, uiHandler);
        }

        rebuildUi();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!mConnection.isBound()) {
            Intent intent = new Intent(getApplicationContext(), TeamTalkService.class);
            bindService(intent, mConnection, Context.BIND_AUTO_CREATE);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ownStatusHelper != null) {
            ownStatusHelper.connectProxy();
        }
        refreshStatusCard();
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopMicTest();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (mConnection.isBound()) {
            unbindService(mConnection);
            mConnection.setBound(false);
        }
    }

    @Override
    protected void onDestroy() {
        stopMicTest();
        if (activeDialog != null && activeDialog.isShowing()) {
            activeDialog.dismiss();
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && audioManager != null && audioDeviceCallback != null) {
            audioManager.unregisterAudioDeviceCallback(audioDeviceCallback);
        }
        if (ownStatusHelper != null) {
            ownStatusHelper.close();
        }
        super.onDestroy();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onBackPressed() {
        if (activeDialog != null && activeDialog.isShowing()) {
            activeDialog.dismiss();
            return;
        }
        super.onBackPressed();
    }

    @Override
    public void onServiceConnected(TeamTalkService service) {
        refreshStatusCard();
    }

    @Override
    public void onServiceDisconnected(TeamTalkService service) {
    }

    private String t(String en, String fa) {
        return isFa ? fa : en;
    }

    private void notifyServiceConfigChanged() {
        if (mConnection != null && mConnection.isBound() && mConnection.getService() != null) {
            mConnection.getService().applyMicrophoneConfigurationChanged();
        }
        if (testing) {
            stopMicTest();
            startMicTest();
        }
    }

    private void rebuildUi() {
        ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setTitle(t("Microphone Configuration", "تنظیمات میکروفن"));
        }
        rootContainer.setLayoutDirection(isFa ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        rootContainer.removeAllViews();

        // Header action row: About + Language toggle
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        topLp.bottomMargin = dp(12);
        topRow.setLayoutParams(topLp);

        Button aboutBtn = makeButton(
                t("About Binaural", "درباره ضبط باینورال"),
                BG_ROW, COLOR_TEXT, this::showAboutDialog);
        LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        b1Lp.setMarginEnd(dp(8));
        aboutBtn.setLayoutParams(b1Lp);
        topRow.addView(aboutBtn);

        Button langBtn = makeButton(
                isFa ? "English" : "فارسی",
                BG_ROW, COLOR_TEXT, () -> {
                    isFa = !isFa;
                    PreferenceManager.getDefaultSharedPreferences(this)
                            .edit().putString(PREF_LANG, isFa ? "fa" : "en").apply();
                    rebuildUi();
                });
        LinearLayout.LayoutParams b2Lp = new LinearLayout.LayoutParams(dp(104), dp(48));
        langBtn.setLayoutParams(b2Lp);
        topRow.addView(langBtn);

        rootContainer.addView(topRow);

        // Status Card
        LinearLayout statusCard = makeCard();
        statusTitleView = makeText("", 16, COLOR_TEXT, true);
        statusDetailView = makeText("", 13, COLOR_SUB, false);
        statusDetailView.setPadding(0, dp(4), 0, dp(8));
        statusCard.addView(statusTitleView);
        statusCard.addView(statusDetailView);

        LinearLayout statusBtns = new LinearLayout(this);
        statusBtns.setOrientation(LinearLayout.HORIZONTAL);

        Button refreshBtn = makeButton(t("Refresh Status", "بررسی مجدد"), BG_ROW, COLOR_TEXT, () -> {
            if (ownStatusHelper != null) ownStatusHelper.connectProxy();
            refreshStatusCard();
            Toast.makeText(this, t("Device status refreshed", "وضعیت دستگاه‌ها به‌روز شد"), Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        rLp.setMarginEnd(dp(8));
        refreshBtn.setLayoutParams(rLp);
        statusBtns.addView(refreshBtn);

        testBtn = makeButton(
                testing ? t("Stop Mic Test", "توقف تست صدا") : t("Start Mic Test", "شروع تست صدا"),
                testing ? BG_STOP : BG_ACCENT, Color.WHITE, this::toggleMicTest);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        testBtn.setLayoutParams(tLp);
        statusBtns.addView(testBtn);
        statusCard.addView(statusBtns);

        meterView = makeText(
                lastTestDetail.isEmpty()
                        ? t("Tap Start Mic Test to preview L/R levels and active mic.", "برای مشاهده سطح صدای چپ و راست و میکروفن فعال، تست صدا را بزنید.")
                        : lastTestDetail,
                13, COLOR_SUB, false);
        meterView.setPadding(0, dp(10), 0, 0);
        meterView.setTypeface(Typeface.MONOSPACE);
        statusCard.addView(meterView);
        rootContainer.addView(statusCard);

        // Engine & Source Card
        LinearLayout engineCard = makeCard();
        engineCard.addView(makeSectionHeader(t("Capture Engine & Input", "موتور ضبط و ورودی صدا")));

        boolean customOn = micConfig.isCustomEngineEnabled();
        engineCard.addView(makeChoiceRow(
                t("Custom Binaural / Mic Engine", "موتور اختصاصی باینورال و میکروفن"),
                customOn
                        ? t("Enabled (48 kHz stereo, bypasses HFP/SCO)", "فعال (استریو ۴۸ کیلوهرتز، دور زدن HFP)")
                        : t("Disabled (legacy TeamTalk OpenSL ES / SCO)", "غیرفعال (موتور پیش‌فرض TeamTalk)"),
                () -> showSingleChoice(
                        t("Custom Binaural / Mic Engine", "موتور اختصاصی باینورال و میکروفن"),
                        new String[]{
                                t("Enabled (Recommended — bypasses HFP/SCO)", "فعال (پیشنهادی — بدون افت کیفیت HFP)"),
                                t("Disabled (Legacy TeamTalk engine)", "غیرفعال (موتور قدیمی TeamTalk)")
                        },
                        customOn ? 0 : 1,
                        idx -> {
                            micConfig.setCustomEngineEnabled(idx == 0);
                            notifyServiceConfigChanged();
                            rebuildUi();
                        })));

        String mode = micConfig.getMicMode();
        engineCard.addView(makeChoiceRow(
                t("Microphone Mode", "حالت میکروفن"),
                micModeLabel(mode),
                () -> showSingleChoice(
                        t("Microphone Mode", "حالت میکروفن"),
                        new String[]{
                                micModeLabel(MicConfig.MIC_AUTO),
                                micModeLabel(MicConfig.MIC_BUDS),
                                micModeLabel(MicConfig.MIC_PHONE)
                        },
                        MicConfig.indexOf(MicConfig.MIC_MODES, mode),
                        idx -> {
                            micConfig.setMicMode(MicConfig.MIC_MODES[idx]);
                            notifyServiceConfigChanged();
                            rebuildUi();
                        })));

        int src = micConfig.getAudioSource();
        engineCard.addView(makeChoiceRow(
                t("AudioSource", "منبع صوتی (AudioSource)"),
                audioSourceLabel(src),
                () -> {
                    String[] labels = new String[MicConfig.AUDIO_SOURCES.length];
                    for (int i = 0; i < labels.length; i++) {
                        labels[i] = audioSourceLabel(MicConfig.AUDIO_SOURCES[i]);
                    }
                    showSingleChoice(
                            t("AudioSource", "منبع صوتی (AudioSource)"),
                            labels,
                            MicConfig.indexOf(MicConfig.AUDIO_SOURCES, src),
                            idx -> {
                                micConfig.setAudioSource(MicConfig.AUDIO_SOURCES[idx]);
                                notifyServiceConfigChanged();
                                rebuildUi();
                            });
                }));

        String pos = micConfig.getPhoneMicPos();
        engineCard.addView(makeChoiceRow(
                t("Phone Mic Position", "موقعیت میکروفن گوشی"),
                phonePosLabel(pos),
                () -> {
                    String[] labels = new String[MicConfig.PHONE_POSITIONS.length];
                    for (int i = 0; i < labels.length; i++) {
                        labels[i] = phonePosLabel(MicConfig.PHONE_POSITIONS[i]);
                    }
                    showSingleChoice(
                            t("Phone Mic Position", "موقعیت میکروفن گوشی"),
                            labels,
                            MicConfig.indexOf(MicConfig.PHONE_POSITIONS, pos),
                            idx -> {
                                micConfig.setPhoneMicPos(MicConfig.PHONE_POSITIONS[idx]);
                                notifyServiceConfigChanged();
                                rebuildUi();
                            });
                }));
        rootContainer.addView(engineCard);

        // Zoom Mic Card
        LinearLayout zoomCard = makeCard();
        zoomCard.addView(makeSectionHeader(t("Samsung Zoom Mic", "میکروفن زوم سامسونگ")));

        boolean zoomOn = micConfig.isZoomMicEnabled();
        zoomCard.addView(makeChoiceRow(
                t("Zoom Mic", "میکروفن زوم"),
                zoomOn ? t("Enabled (phone mic only)", "فعال (فقط هنگام ضبط با گوشی)") : t("Off", "خاموش"),
                () -> showSingleChoice(
                        t("Samsung Zoom Mic", "میکروفن زوم سامسونگ"),
                        new String[]{
                                t("Off", "خاموش"),
                                t("On (requires Samsung system permission on some ROMs)", "روشن (روی برخی رام‌ها نیازمند مجوز سیستمی سامسونگ)")
                        },
                        zoomOn ? 1 : 0,
                        idx -> {
                            micConfig.setZoomMicEnabled(idx == 1);
                            notifyServiceConfigChanged();
                            rebuildUi();
                        })));

        int zDir = micConfig.getZoomDirection();
        zoomCard.addView(makeChoiceRow(
                t("Zoom Direction", "جهت زوم"),
                zoomDirLabel(zDir),
                () -> showSingleChoice(
                        t("Zoom Direction", "جهت زوم"),
                        new String[]{
                                zoomDirLabel(MicConfig.ZOOM_DIR_REAR),
                                zoomDirLabel(MicConfig.ZOOM_DIR_FRONT)
                        },
                        MicConfig.indexOf(MicConfig.ZOOM_DIRS, zDir),
                        idx -> {
                            micConfig.setZoomDirection(MicConfig.ZOOM_DIRS[idx]);
                            notifyServiceConfigChanged();
                            rebuildUi();
                        })));

        int zLevel = micConfig.getZoomLevel();
        zoomCard.addView(makeStepperRow(
                t("Zoom Level", "میزان زوم"),
                String.valueOf(zLevel) + " / 10",
                () -> {
                    micConfig.setZoomLevel(zLevel - 1);
                    notifyServiceConfigChanged();
                    rebuildUi();
                },
                () -> {
                    micConfig.setZoomLevel(zLevel + 1);
                    notifyServiceConfigChanged();
                    rebuildUi();
                }));

        ZoomMicHelper.ZoomResult support = new ZoomMicHelper().checkSupport();
        TextView zoomNote = makeText(
                support.supported
                        ? t("SemMultiMicManager API detected. Note: Samsung requires MODIFY_AUDIO_ROUTING to actually steer hardware beam-forming outside Camera; if blocked, status is shown during Mic Test.",
                        "رابط SemMultiMicManager روی گوشی شناسایی شد. توجه: در بیرون از دوربین، سامسونگ ممکن است به مجوز سیستمی MODIFY_AUDIO_ROUTING نیاز داشته باشد؛ در صورت محدودیت، وضعیت در تست صدا نمایش داده می‌شود.")
                        : t("Zoom Mic API is not supported on this device.", "رابط میکروفن زوم روی این دستگاه پشتیبانی نمی‌شود."),
                12, COLOR_SUB, false);
        zoomNote.setPadding(0, dp(6), 0, 0);
        zoomCard.addView(zoomNote);
        rootContainer.addView(zoomCard);

        // Stereo Routing, Pan & Gain Card
        LinearLayout mixCard = makeCard();
        mixCard.addView(makeSectionHeader(t("Stereo Routing, Pan & Gain", "روتینگ استریو، پن و گین کانال‌ها")));

        String preset = micConfig.getStereoPreset();
        int gainL = micConfig.getGainLeftDb();
        int gainR = micConfig.getGainRightDb();
        boolean identity = MicConfig.PRESET_NORMAL.equals(preset) && gainL == 0 && gainR == 0;

        TextView bypassBadge = makeText(
                identity
                        ? t("Mixer state: BYPASS (bit-exact original signal)", "وضعیت میکسر: خاموش (عبور مستقیم و بدون دستکاری صدا)")
                        : t("Mixer state: ACTIVE (DSP processing applied)", "وضعیت میکسر: فعال (پردازش کانال و گین اعمال می‌شود)"),
                12, identity ? COLOR_OK : COLOR_WARN, true);
        bypassBadge.setPadding(0, 0, 0, dp(8));
        mixCard.addView(bypassBadge);

        mixCard.addView(makeChoiceRow(
                t("Channel Routing Preset", "حالت روتینگ کانال‌ها"),
                presetLabel(preset),
                () -> {
                    String[] labels = new String[MicConfig.STEREO_PRESETS.length];
                    for (int i = 0; i < labels.length; i++) {
                        labels[i] = presetLabel(MicConfig.STEREO_PRESETS[i]);
                    }
                    showSingleChoice(
                            t("Channel Routing Preset", "حالت روتینگ کانال‌ها"),
                            labels,
                            MicConfig.indexOf(MicConfig.STEREO_PRESETS, preset),
                            idx -> {
                                micConfig.setStereoPreset(MicConfig.STEREO_PRESETS[idx]);
                                notifyServiceConfigChanged();
                                rebuildUi();
                            });
                }));

        if (MicConfig.PRESET_CUSTOM.equals(preset)) {
            int panL = micConfig.getPanLeft();
            int panR = micConfig.getPanRight();
            mixCard.addView(makeStepperRow(
                    t("Left Channel Pan", "پن کانال چپ (موقعیت در استریو)"),
                    formatPan(panL),
                    () -> {
                        micConfig.setPanLeft(panL - 10);
                        notifyServiceConfigChanged();
                        rebuildUi();
                    },
                    () -> {
                        micConfig.setPanLeft(panL + 10);
                        notifyServiceConfigChanged();
                        rebuildUi();
                    }));
            mixCard.addView(makeStepperRow(
                    t("Right Channel Pan", "پن کانال راست (موقعیت در استریو)"),
                    formatPan(panR),
                    () -> {
                        micConfig.setPanRight(panR - 10);
                        notifyServiceConfigChanged();
                        rebuildUi();
                    },
                    () -> {
                        micConfig.setPanRight(panR + 10);
                        notifyServiceConfigChanged();
                        rebuildUi();
                    }));
        }

        mixCard.addView(makeStepperRow(
                t("Left Channel Gain", "گین کانال چپ"),
                formatDb(gainL),
                () -> {
                    micConfig.setGainLeftDb(gainL - 1);
                    notifyServiceConfigChanged();
                    rebuildUi();
                },
                () -> {
                    micConfig.setGainLeftDb(gainL + 1);
                    notifyServiceConfigChanged();
                    rebuildUi();
                }));

        mixCard.addView(makeStepperRow(
                t("Right Channel Gain", "گین کانال راست"),
                formatDb(gainR),
                () -> {
                    micConfig.setGainRightDb(gainR - 1);
                    notifyServiceConfigChanged();
                    rebuildUi();
                },
                () -> {
                    micConfig.setGainRightDb(gainR + 1);
                    notifyServiceConfigChanged();
                    rebuildUi();
                }));

        Button resetBtn = makeButton(
                t("Reset Routing & Gains to Default", "بازنشانی روتینگ و گین به حالت عادی"),
                BG_ROW, COLOR_TEXT, () -> {
                    micConfig.setStereoPreset(MicConfig.PRESET_NORMAL);
                    micConfig.setPanLeft(-100);
                    micConfig.setPanRight(100);
                    micConfig.setGainLeftDb(0);
                    micConfig.setGainRightDb(0);
                    notifyServiceConfigChanged();
                    rebuildUi();
                });
        LinearLayout.LayoutParams rstLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(44));
        rstLp.topMargin = dp(8);
        resetBtn.setLayoutParams(rstLp);
        mixCard.addView(resetBtn);
        rootContainer.addView(mixCard);

        TextView effectNote = makeText(
                t("Note: Routing, pan, and per-channel gain apply to both binaural earbuds and phone microphones whenever the Custom Engine is enabled.",
                        "توجه: تنظیمات روتینگ، پن و گین هر کانال هم روی ضبط باینورال ایرباد و هم روی میکروفن گوشی اعمال می‌شود."),
                12, COLOR_SUB, false);
        effectNote.setPadding(dp(4), 0, dp(4), dp(8));
        rootContainer.addView(effectNote);

        refreshStatusCard();
    }

    private void refreshStatusCard() {
        if (statusTitleView == null || statusDetailView == null || ownStatusHelper == null) return;
        BleAudioStatusHelper.DeviceStatus st = ownStatusHelper.query();

        String title;
        int color;
        if (st.binauralReady) {
            title = t("2 earbuds ready for binaural recording", "دو ایرپاد شناسایی شد — آماده ضبط باینورال");
            color = COLOR_OK;
        } else if (st.connectedBudsCount == 1 || st.bleInputDevice != null) {
            title = t("Only 1 earbud detected (LE Audio)", "فقط یک ایرپاد شناسایی شد");
            color = COLOR_WARN;
        } else {
            title = t("No LE Audio earbuds detected (phone mic fallback)", "ایرباد LE Audio شناسایی نشد — استفاده از میکروفن گوشی");
            color = COLOR_BAD;
        }

        statusTitleView.setText(title);
        statusTitleView.setTextColor(color);

        StringBuilder sb = new StringBuilder();
        if (!st.budsName.isEmpty()) {
            sb.append(t("Headset: ", "هدست: ")).append(st.budsName).append('\n');
        }
        sb.append(t("LE Audio count: ", "تعداد ایرباد متصل: ")).append(st.connectedBudsCount)
                .append("  |  CIS: ").append(st.cisConnected ? t("Connected", "متصل") : t("Idle", "غیرفعال"));
        if (st.phoneBottomMic != null || st.phoneBackMic != null) {
            sb.append('\n').append(t("Phone mics: ", "میکروفن‌های گوشی: "));
            if (st.phoneBottomMic != null) sb.append(t("Bottom", "پایین"));
            if (st.phoneBottomMic != null && st.phoneBackMic != null) sb.append(" + ");
            if (st.phoneBackMic != null) sb.append(t("Back", "پشت"));
        }
        if (mConnection != null && mConnection.isBound() && mConnection.getService() != null) {
            CustomMicCapture cap = mConnection.getService().getCustomMicCapture();
            if (cap != null && cap.isRunning()) {
                sb.append('\n').append(t("Active TX device: ", "ورودی فعال ارسال: ")).append(cap.getActiveDeviceLabel());
            }
        }
        statusDetailView.setText(sb.toString());
        statusTitleView.setContentDescription(title + ". " + sb.toString().replace('\n', ' '));
    }

    private void toggleMicTest() {
        if (testing) {
            stopMicTest();
        } else {
            if (!Permissions.RECORD_AUDIO.isGranted(this)) {
                Permissions.RECORD_AUDIO.request(this);
                Toast.makeText(this, t("Microphone permission is required", "مجوز میکروفن لازم است"), Toast.LENGTH_SHORT).show();
                return;
            }
            if (mConnection != null && mConnection.isBound() && mConnection.getService() != null
                    && mConnection.getService().isVoiceTransmitting()) {
                Toast.makeText(this, t("Stop TeamTalk transmission before running Mic Test", "پیش از تست صدا، ارسال صدا در TeamTalk را متوقف کنید"), Toast.LENGTH_LONG).show();
                return;
            }
            startMicTest();
        }
    }

    @SuppressLint("MissingPermission")
    private void startMicTest() {
        testing = true;
        updateTestButton();
        testThread = new Thread(() -> {
            BleAudioStatusHelper.DeviceStatus st = ownStatusHelper.query();
            String mode = micConfig.getMicMode();
            AudioDeviceInfo preferred = null;
            boolean usingPhoneMic;
            if (MicConfig.MIC_PHONE.equals(mode)) {
                preferred = pickPhoneMic(st, micConfig.getPhoneMicPos());
                usingPhoneMic = true;
            } else if (MicConfig.MIC_BUDS.equals(mode)) {
                preferred = st.bleInputDevice;
                usingPhoneMic = (preferred == null);
                if (usingPhoneMic) preferred = pickPhoneMic(st, micConfig.getPhoneMicPos());
            } else {
                if (st.binauralReady && st.bleInputDevice != null) {
                    preferred = st.bleInputDevice;
                    usingPhoneMic = false;
                } else {
                    preferred = pickPhoneMic(st, micConfig.getPhoneMicPos());
                    usingPhoneMic = true;
                }
            }

            StereoMixer mixer = new StereoMixer(
                    micConfig.getStereoPreset(), micConfig.getPanLeft(), micConfig.getPanRight(),
                    micConfig.getGainLeftDb(), micConfig.getGainRightDb());

            AudioRecord ar = null;
            ZoomMicHelper zoom = null;
            String zoomMsg = "";
            try {
                if (usingPhoneMic && micConfig.isZoomMicEnabled()) {
                    zoom = new ZoomMicHelper();
                    ZoomMicHelper.ZoomResult zr = zoom.enable(this, micConfig.getZoomDirection(), micConfig.getZoomLevel());
                    if (zr.active) {
                        zoomMsg = t("Zoom: ACTIVE", "زوم: فعال");
                    } else if (zr.blockedByPermission) {
                        zoomMsg = t("Zoom: Blocked by system permission", "زوم: مسدود به‌دلیل مجوز سیستمی");
                    } else {
                        zoomMsg = t("Zoom: Unavailable (", "زوم: در دسترس نیست (") + zr.detail + ")";
                    }
                }

                int sr = CustomMicCapture.SAMPLE_RATE;
                int ch = AudioFormat.CHANNEL_IN_STEREO;
                int enc = AudioFormat.ENCODING_PCM_16BIT;
                int minBuf = AudioRecord.getMinBufferSize(sr, ch, enc);
                int bufSize = Math.max(minBuf * 4, sr * 2 * 2 / 5);

                ar = new AudioRecord.Builder()
                        .setAudioSource(micConfig.getAudioSource())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setEncoding(enc)
                                .setSampleRate(sr)
                                .setChannelMask(ch)
                                .build())
                        .setBufferSizeInBytes(bufSize)
                        .build();

                if (preferred != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    ar.setPreferredDevice(preferred);
                }
                if (ar.getState() != AudioRecord.STATE_INITIALIZED) {
                    postMeter(t("AudioRecord init failed", "راه‌اندازی AudioRecord ناموفق بود"));
                    return;
                }

                ar.startRecording();
                String devName = "Default";
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    AudioDeviceInfo r = ar.getRoutedDevice();
                    if (r != null && r.getProductName() != null) {
                        devName = r.getProductName().toString();
                    }
                }

                short[] buf = new short[960 * 2];
                long lastPost = 0;
                while (testing) {
                    int n = ar.read(buf, 0, buf.length);
                    if (n <= 0) continue;
                    int frames = n / 2;
                    mixer.processInPlace(buf, frames);

                    long now = System.currentTimeMillis();
                    if (now - lastPost >= 150) {
                        lastPost = now;
                        double sumL = 0, sumR = 0, sumDiff = 0;
                        for (int i = 0; i < frames; i++) {
                            double l = buf[i * 2] / 32768.0;
                            double r = buf[i * 2 + 1] / 32768.0;
                            sumL += l * l;
                            sumR += r * r;
                            double d = l - r;
                            sumDiff += d * d;
                        }
                        double dL = toDb(Math.sqrt(sumL / Math.max(1, frames)));
                        double dR = toDb(Math.sqrt(sumR / Math.max(1, frames)));
                        double dDiff = toDb(Math.sqrt(sumDiff / Math.max(1, frames)));
                        String msg = String.format(Locale.US,
                                "Dev: %s\nL: %.1f dBFS  R: %.1f dBFS  (L-R): %.1f dBFS%s",
                                devName, dL, dR, dDiff,
                                zoomMsg.isEmpty() ? "" : ("\n" + zoomMsg));
                        postMeter(msg);
                    }
                }
            } catch (Throwable t) {
                postMeter("Error: " + t.getMessage());
            } finally {
                if (ar != null) {
                    try { ar.stop(); } catch (Throwable ignored) {}
                    try { ar.release(); } catch (Throwable ignored) {}
                }
                if (zoom != null) {
                    try { zoom.release(); } catch (Throwable ignored) {}
                }
                testing = false;
                uiHandler.post(this::updateTestButton);
            }
        }, "MicConfigTest");
        testThread.start();
    }

    private void stopMicTest() {
        testing = false;
        Thread th = testThread;
        testThread = null;
        if (th != null && th != Thread.currentThread()) {
            try { th.join(500); } catch (InterruptedException ignored) {}
        }
        updateTestButton();
    }

    private void updateTestButton() {
        if (testBtn == null) return;
        testBtn.setText(testing ? t("Stop Mic Test", "توقف تست صدا") : t("Start Mic Test", "شروع تست صدا"));
        testBtn.setBackground(roundBg(testing ? BG_STOP : BG_ACCENT, 10));
    }

    private void postMeter(String msg) {
        lastTestDetail = msg;
        uiHandler.post(() -> {
            if (meterView != null) {
                meterView.setText(msg);
            }
        });
    }

    private static double toDb(double rms) {
        if (rms <= 1e-6) return -120.0;
        return 20.0 * Math.log10(rms);
    }

    private static AudioDeviceInfo pickPhoneMic(BleAudioStatusHelper.DeviceStatus st, String pos) {
        if (MicConfig.PHONE_POS_BOTTOM.equals(pos) && st.phoneBottomMic != null) {
            return st.phoneBottomMic;
        }
        if (MicConfig.PHONE_POS_BACK.equals(pos) && st.phoneBackMic != null) {
            return st.phoneBackMic;
        }
        return null;
    }

    private void showAboutDialog() {
        String title = t("About Binaural Recording", "درباره ضبط باینورال");
        String body = t(
                "Binaural (360) recording captures independent Left and Right channels from both earbuds so listeners hear spatial direction accurately.\n\n"
                        + "How this engine works in TeamTalk 5:\n"
                        + "• Captures 48 kHz, 16-bit stereo via AudioRecord with AudioSource.CAMCORDER (or your selected source).\n"
                        + "• Targets AudioDeviceInfo.TYPE_BLE_HEADSET (26) over LE Audio instead of legacy low-quality HFP / Bluetooth SCO.\n"
                        + "• Feeds PCM directly into TeamTalk 5 via insertAudioBlock(AudioBlock), bypassing OpenSL ES.\n"
                        + "• Stereo routing, equal-power panning, and per-channel gain use bit-exact bypass when set to Normal with 0 dB gains.\n\n"
                        + "Tips:\n"
                        + "• If only 1 earbud appears on Galaxy Buds3 Pro (CSIP sync glitch), run Android's 'Reset Wi-Fi and Bluetooth settings' and re-pair.\n"
                        + "• Samsung Zoom Mic (SemMultiMicManager) may require MODIFY_AUDIO_ROUTING system permission outside Samsung Camera.",
                "ضبط باینورال (۳۶۰ درجه) صدای هر دو گوش چپ و راست ایرباد را به‌صورت دو کانال کاملاً مستقل ضبط می‌کند تا جهت صدا در فضا دقیق شنیده شود.\n\n"
                        + "روش کار این موتور در TeamTalk 5:\n"
                        + "• ضبط استریو ۴۸ کیلوهرتز ۱۶ بیتی از طریق AudioRecord با منبع CAMCORDER (یا منبع انتخابی شما).\n"
                        + "• هدف‌گیری مستقیم دستگاه TYPE_BLE_HEADSET (ثابت ۲۶) روی LE Audio به‌جای پروفایل بی‌کیفیت HFP / SCO.\n"
                        + "• تزریق مستقیم صدا به TeamTalk 5 از طریق insertAudioBlock و دور زدن OpenSL ES.\n"
                        + "• وقتی روتینگ روی Normal و گین هر دو کانال روی 0 dB باشد، میکسر کاملاً بای‌پس (عبور مستقیم بدون تغییر صدا) می‌شود.\n\n"
                        + "نکات:\n"
                        + "• اگر فقط یکی از گوشی‌های Buds3 Pro در حالت LE Audio شناسایی شد، ریست تنظیمات Wi-Fi و Bluetooth اندروید معمولاً مشکل CSIP را حل می‌کند.\n"
                        + "• میکروفن زوم سامسونگ (SemMultiMicManager) ممکن است بیرون از اپ دوربین با محدودیت مجوز سیستمی MODIFY_AUDIO_ROUTING مواجه شود.");

        activeDialog = new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(body)
                .setPositiveButton(t("OK", "باشه"), null)
                .create();
        activeDialog.show();
    }

    private interface IntChoice {
        void onSelected(int index);
    }

    private void showSingleChoice(String title, String[] items, int checkedIndex, IntChoice callback) {
        if (activeDialog != null && activeDialog.isShowing()) {
            activeDialog.dismiss();
        }
        activeDialog = new AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(items, checkedIndex, (dialog, which) -> {
                    dialog.dismiss();
                    callback.onSelected(which);
                })
                .setNegativeButton(t("Cancel", "انصراف"), null)
                .create();
        activeDialog.show();
    }

    private String micModeLabel(String mode) {
        if (MicConfig.MIC_BUDS.equals(mode)) {
            return t("Earbuds Only (LE Audio)", "فقط ایرباد (LE Audio)");
        } else if (MicConfig.MIC_PHONE.equals(mode)) {
            return t("Phone Mic Only", "فقط میکروفن گوشی");
        }
        return t("Auto (Binaural if 2 buds, else phone)", "خودکار (باینورال با ۲ ایرباد، وگرنه گوشی)");
    }

    private String audioSourceLabel(int src) {
        switch (src) {
            case MediaRecorder.AudioSource.CAMCORDER:
                return t("CAMCORDER (Recommended for binaural)", "CAMCORDER (پیشنهادی برای باینورال)");
            case MediaRecorder.AudioSource.UNPROCESSED:
                return t("UNPROCESSED (Raw, minimal DSP)", "UNPROCESSED (خام و بدون پردازش)");
            case MediaRecorder.AudioSource.MIC:
                return t("MIC (Standard microphone)", "MIC (میکروفن استاندارد)");
            case MediaRecorder.AudioSource.VOICE_RECOGNITION:
                return t("VOICE_RECOGNITION (Speech tuned)", "VOICE_RECOGNITION (تنظیم‌شده برای گفتار)");
            default:
                return t("DEFAULT (System default)", "DEFAULT (پیش‌فرض سیستم)");
        }
    }

    private String phonePosLabel(String pos) {
        if (MicConfig.PHONE_POS_BOTTOM.equals(pos)) {
            return t("Bottom Mic", "میکروفن پایین گوشی");
        } else if (MicConfig.PHONE_POS_BACK.equals(pos)) {
            return t("Back Mic", "میکروفن پشت گوشی");
        }
        return t("Auto (Phone Stereo)", "خودکار (استریوی گوشی)");
    }

    private String zoomDirLabel(int dir) {
        return dir == MicConfig.ZOOM_DIR_FRONT
                ? t("Front (selfie side)", "جلو (سمت صفحه)")
                : t("Rear (camera side)", "عقب (سمت دوربین اصلی)");
    }

    private String presetLabel(String preset) {
        if (MicConfig.PRESET_SWAP.equals(preset)) {
            return t("Swap (L <-> R)", "جابه‌جایی چپ و راست");
        } else if (MicConfig.PRESET_MONO.equals(preset)) {
            return t("Mono Mix (L+R -> Both)", "مونو (ترکیب چپ و راست)");
        } else if (MicConfig.PRESET_LEFT_ONLY.equals(preset)) {
            return t("Left Only -> Both", "فقط کانال چپ در هر دو طرف");
        } else if (MicConfig.PRESET_RIGHT_ONLY.equals(preset)) {
            return t("Right Only -> Both", "فقط کانال راست در هر دو طرف");
        } else if (MicConfig.PRESET_CUSTOM.equals(preset)) {
            return t("Custom Placement (Manual Pan)", "چیدمان دستی (پن چپ و راست)");
        }
        return t("Normal (Unmodified)", "نرمال (بدون تغییر)");
    }

    private String formatPan(int panPct) {
        if (panPct == 0) return t("Center (0%)", "مرکز (۰٪)");
        if (panPct < 0) return t("Left " + (-panPct) + "%", "چپ " + (-panPct) + "٪");
        return t("Right " + panPct + "%", "راست " + panPct + "٪");
    }

    private String formatDb(int db) {
        return (db > 0 ? "+" : "") + db + " dB";
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundBg(BG_CARD, 14));
        int p = dp(14);
        card.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);
        return card;
    }

    private TextView makeSectionHeader(String text) {
        TextView tv = makeText(text, 15, COLOR_TEXT, true);
        tv.setPadding(0, 0, 0, dp(8));
        return tv;
    }

    private View makeChoiceRow(String title, String value, Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackground(roundBg(BG_ROW, 10));
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(title + ": " + value);
        row.setOnClickListener(v -> onClick.run());

        TextView tView = makeText(title, 14, COLOR_TEXT, true);
        tView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        TextView vView = makeText(value, 13, COLOR_SUB, false);
        vView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        vView.setPadding(0, dp(2), 0, 0);
        row.addView(tView);
        row.addView(vView);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        row.setLayoutParams(lp);
        return row;
    }

    private View makeStepperRow(String title, String value, Runnable onMinus, Runnable onPlus) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(roundBg(BG_ROW, 10));
        row.setPadding(dp(12), dp(8), dp(12), dp(8));

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView stTitle = makeText(title, 14, COLOR_TEXT, true);
        stTitle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        labels.addView(stTitle);
        TextView valView = makeText(value, 13, COLOR_OK, false);
        valView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        valView.setPadding(0, dp(2), 0, 0);
        labels.addView(valView);
        labels.setContentDescription(title + ": " + value);
        row.addView(labels);

        Button minus = makeButton("−", BG_CARD, COLOR_TEXT, onMinus);
        minus.setContentDescription(t("Decrease ", "کاهش ") + title);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(dp(44), dp(40));
        mLp.setMarginEnd(dp(6));
        minus.setLayoutParams(mLp);
        row.addView(minus);

        Button plus = makeButton("+", BG_CARD, COLOR_TEXT, onPlus);
        plus.setContentDescription(t("Increase ", "افزایش ") + title);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(dp(44), dp(40));
        plus.setLayoutParams(pLp);
        row.addView(plus);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        row.setLayoutParams(lp);
        return row;
    }

    private Button makeButton(String text, int bgColor, int textColor, Runnable onClick) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextColor(textColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setBackground(roundBg(bgColor, 10));
        b.setPadding(dp(10), dp(4), dp(10), dp(4));
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    private TextView makeText(String text, int sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    private GradientDrawable roundBg(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
