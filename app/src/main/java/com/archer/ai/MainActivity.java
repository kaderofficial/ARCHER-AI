package com.archer.ai;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.UtteranceProgressListener;
import android.speech.RecognitionListener;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
    private static final int REQ_AUDIO = 4101, REQ_SPEECH = 4102;
    private static final String PREFS = "archer_settings", API_KEY = "gemini_api_key";
    private static final String MODEL = "gemini-3.5-flash-lite";
    private LinearLayout log;
    private TextToSpeech tts;
    private TextView status;
    private EditText input;
    private Button send;
    private SharedPreferences prefs;
    private boolean bengaliTtsAvailable = false;
    private boolean autoListenEnabled = true;
    private boolean recognizerActive = false;
    private boolean speechOutputActive = false;
    private SpeechRecognizer speechRecognizer;
    private final Handler voiceHandler = new Handler(Looper.getMainLooper());
    private final Runnable restartVoice = () -> { if (autoListenEnabled && !isFinishing() && !recognizerActive && !speechOutputActive) launchSpeech(); };
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final JSONArray history = new JSONArray();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        // Keep the display awake while ARCHER is open and listening.
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        getWindow().setStatusBarColor(Color.rgb(4,12,28));
        getWindow().setNavigationBarColor(Color.rgb(4,12,28));
        tts = new TextToSpeech(this, r -> {
            if (r == TextToSpeech.SUCCESS) {
                int languageResult = tts.setLanguage(new Locale("bn", "IN"));
                if (languageResult < TextToSpeech.LANG_AVAILABLE) {
                    languageResult = tts.setLanguage(new Locale("bn", "BD"));
                }
                bengaliTtsAvailable = languageResult >= TextToSpeech.LANG_AVAILABLE;
                if (bengaliTtsAvailable) {
                    Voice selected = getSavedOrFemaleBengaliVoice();
                    if (selected != null && tts.setVoice(selected) == TextToSpeech.SUCCESS) {
                        tts.setSpeechRate(prefs.getFloat("tts_speech_rate", 0.92f));
                        tts.setPitch(prefs.getFloat("tts_pitch", 1.08f));
                        String voiceName = selected.getName();
                        runOnUiThread(() -> addLine("ARCHER", "Free Bengali device voice active: " + voiceName));
                    } else {
                        runOnUiThread(() -> addLine("ARCHER", "ফোনের ডিফল্ট বাংলা TTS voice ব্যবহার হচ্ছে। ভালো voice পেতে Android Text-to-speech settings থেকে Bengali voice data ইনস্টল করুন।"));
                    }
                } else runOnUiThread(() -> addLine("ARCHER", "বাংলা ভয়েস ডেটা পাওয়া যায়নি। Android Text-to-speech settings থেকে Bengali voice ইনস্টল করুন।"));
            } else runOnUiThread(() -> addLine("ARCHER", "বাংলা Text-to-speech চালু করা যায়নি। Android TTS engine পরীক্ষা করুন।"));
        });
        buildUi();
        status.post(() -> {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                startAutoVoice();
            } else {
                addLine("ARCHER", "স্বয়ংক্রিয় ভয়েস চালু করতে Microphone permission দিন।");
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
            }
        });
    }

    // Restore the previously selected Bengali female voice; otherwise select and save one.
    private Voice getSavedOrFemaleBengaliVoice() {
        if (android.os.Build.VERSION.SDK_INT < 21 || tts == null) return null;
        try {
            Set<Voice> voices = tts.getVoices();
            if (voices == null) return null;
            String savedName = prefs.getString("tts_voice_name", "");
            if (!savedName.isEmpty()) {
                for (Voice voice : voices) {
                    Locale locale = voice.getLocale();
                    if (savedName.equals(voice.getName()) && locale != null
                            && "bn".equalsIgnoreCase(locale.getLanguage())) return voice;
                }
            }
            // Use Tanishaa only if the installed Android TTS engine actually exposes it.
            Voice selected = null;
            for (Voice voice : voices) {
                Locale locale = voice.getLocale();
                String name = voice.getName() == null ? "" : voice.getName().toLowerCase(Locale.US);
                if (locale != null && "bn".equalsIgnoreCase(locale.getLanguage())
                        && name.contains("tanishaa")) { selected = voice; break; }
            }
            if (selected == null) selected = findFemaleBengaliVoice();
            if (selected == null) selected = findAnyBengaliVoice();
            if (selected != null) {
                prefs.edit().putString("tts_voice_name", selected.getName())
                        .putFloat("tts_speech_rate", 0.92f)
                        .putFloat("tts_pitch", 1.08f).apply();
            }
            return selected;
        } catch (Exception ignored) { return null; }
    }

    // Prefer an explicitly female-labelled Bengali (India) voice exposed by the installed TTS engine.
    // Android does not expose a universal gender flag, so inspect engine voice identifiers.
    private Voice findFemaleBengaliVoice() {
        if (android.os.Build.VERSION.SDK_INT < 21 || tts == null) return null;
        try {
            Set<Voice> voices = tts.getVoices();
            if (voices == null) return null;
            Voice best = null;
            int bestScore = Integer.MIN_VALUE;
            for (Voice voice : voices) {
                Locale locale = voice.getLocale();
                if (locale == null || !"bn".equalsIgnoreCase(locale.getLanguage())) continue;
                String name = voice.getName() == null ? "" : voice.getName().toLowerCase(Locale.US);
                boolean femaleLabel = name.contains("female") || name.contains("woman")
                        || name.contains("fem") || name.contains("-bnf") || name.contains("_bnf");
                if (!femaleLabel) continue;
                int score = 0;
                if ("IN".equalsIgnoreCase(locale.getCountry())) score += 30;
                else if ("BD".equalsIgnoreCase(locale.getCountry())) score += 10;
                if (!voice.isNetworkConnectionRequired()) score += 2;
                score += voice.getQuality();
                if (score > bestScore) { best = voice; bestScore = score; }
            }
            return best;
        } catch (Exception ignored) { return null; }
    }

    // Free fallback: choose an installed Bengali voice, preferring India, then Bangladesh.
    private Voice findAnyBengaliVoice() {
        if (android.os.Build.VERSION.SDK_INT < 21 || tts == null) return null;
        try {
            Set<Voice> voices = tts.getVoices();
            if (voices == null) return null;
            Voice best = null;
            int bestScore = Integer.MIN_VALUE;
            for (Voice voice : voices) {
                Locale locale = voice.getLocale();
                if (locale == null || !"bn".equalsIgnoreCase(locale.getLanguage())) continue;
                int score = 0;
                if ("IN".equalsIgnoreCase(locale.getCountry())) score += 30;
                else if ("BD".equalsIgnoreCase(locale.getCountry())) score += 20;
                if (!voice.isNetworkConnectionRequired()) score += 3;
                score += voice.getQuality();
                if (score > bestScore) { best = voice; bestScore = score; }
            }
            return best;
        } catch (Exception ignored) { return null; }
    }

    private GradientDrawable bg(int color, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color); d.setCornerRadius(24); d.setStroke(2, stroke); return d;
    }
    private TextView label(String value, int size, int color) {
        TextView v = new TextView(this); v.setText(value); v.setTextSize(size);
        v.setTextColor(color); v.setGravity(Gravity.CENTER); return v;
    }
    private Button makeButton(String value) {
        Button b = new Button(this); b.setText(value); b.setTextColor(Color.WHITE);
        b.setTextSize(12); b.setBackground(bg(Color.rgb(10,48,76), Color.rgb(44,192,240))); return b;
    }
    private GradientDrawable gradient(int top, int bottom, int stroke) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{top, bottom});
        d.setCornerRadius(30);
        if (stroke != 0) d.setStroke(1, stroke);
        return d;
    }


    // Animated neon aurora background behind the interactive dashboard.
    private class AnimatedBackgroundView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ValueAnimator animator;
        private float phase = 0f;
        private final float density;

        AnimatedBackgroundView(Activity activity) {
            super(activity);
            density = getResources().getDisplayMetrics().density;
            setLayerType(View.LAYER_TYPE_SOFTWARE, null);
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(9000L);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setRepeatMode(ValueAnimator.REVERSE);
            animator.addUpdateListener(a -> {
                phase = (Float) a.getAnimatedValue();
                invalidate();
            });
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (!animator.isStarted()) animator.start();
        }

        @Override protected void onDetachedFromWindow() {
            animator.cancel();
            super.onDetachedFromWindow();
        }

        private void glow(Canvas canvas, float x, float y, float radius, int color, float alpha) {
            paint.setAlpha((int) (255f * alpha));
            paint.setShader(new RadialGradient(x, y, radius,
                    new int[]{color, color & 0x00FFFFFF, Color.TRANSPARENT},
                    new float[]{0f, 0.38f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawCircle(x, y, radius, paint);
            paint.setShader(null);
            paint.setAlpha(255);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            canvas.drawColor(Color.rgb(3, 4, 17));
            float p = phase * (float) Math.PI * 2f;
            glow(canvas, w * (0.18f + 0.10f * (float)Math.sin(p)),
                    h * (0.22f + 0.08f * (float)Math.cos(p)),
                    230f * density, Color.rgb(57, 48, 190), 0.34f);
            glow(canvas, w * (0.82f + 0.08f * (float)Math.cos(p * 0.8f)),
                    h * (0.62f + 0.10f * (float)Math.sin(p * 0.8f)),
                    260f * density, Color.rgb(0, 139, 177), 0.27f);
            glow(canvas, w * (0.50f + 0.18f * (float)Math.sin(p * 0.45f)),
                    h * (0.92f + 0.04f * (float)Math.cos(p)),
                    190f * density, Color.rgb(91, 44, 164), 0.20f);
            paint.setShader(null);
        }
    }

    private void buildUi() {
        FrameLayout screen = new FrameLayout(this);
        screen.setBackgroundColor(Color.rgb(3, 4, 17));
        screen.addView(new AnimatedBackgroundView(this), new FrameLayout.LayoutParams(-1, -1));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(1);
        root.setPadding(18, 12, 18, 10);
        root.setBackgroundColor(Color.TRANSPARENT);
        screen.addView(root, new FrameLayout.LayoutParams(-1, -1));
        setContentView(screen);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand = label("ARCHER", 22, Color.WHITE);
        brand.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
        brand.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(brand, new LinearLayout.LayoutParams(0, 42, 1));
        TextView aiTag = label("✦  AI ASSISTANT", 10, Color.rgb(190, 174, 255));
        aiTag.setBackground(bg(Color.rgb(28, 22, 67), Color.rgb(94, 75, 185)));
        aiTag.setPadding(12, 4, 12, 4);
        top.addView(aiTag, new LinearLayout.LayoutParams(-2, 32));
        root.addView(top);

        TextView greeting = label("YOUR PERSONAL AI COMPANION", 10, Color.rgb(150, 143, 196));
        greeting.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        root.addView(greeting, new LinearLayout.LayoutParams(-1, 24));

        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(1);
        hero.setGravity(Gravity.CENTER);
        hero.setBackground(gradient(Color.rgb(35, 24, 91), Color.rgb(9, 13, 43), Color.rgb(105, 83, 207)));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, 218);
        hp.setMargins(0, 8, 0, 10);
        root.addView(hero, hp);

        TextView orb = label("✦", 58, Color.WHITE);
        orb.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        GradientDrawable orbBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(117, 100, 255), Color.rgb(36, 196, 255), Color.rgb(43, 31, 116)});
        orbBg.setShape(GradientDrawable.OVAL);
        orbBg.setStroke(3, Color.rgb(194, 182, 255));
        orb.setBackground(orbBg);
        hero.addView(orb, new LinearLayout.LayoutParams(124, 124));
        ObjectAnimator pulse = ObjectAnimator.ofFloat(orb, "alpha", 0.72f, 1f);
        pulse.setDuration(1200); pulse.setRepeatMode(ValueAnimator.REVERSE);
        pulse.setRepeatCount(ValueAnimator.INFINITE); pulse.start();
        ObjectAnimator scale = ObjectAnimator.ofFloat(orb, "scaleX", 0.94f, 1.06f);
        scale.setDuration(1500); scale.setRepeatMode(ValueAnimator.REVERSE);
        scale.setRepeatCount(ValueAnimator.INFINITE); scale.start();
        ObjectAnimator scaleY = ObjectAnimator.ofFloat(orb, "scaleY", 0.94f, 1.06f);
        scaleY.setDuration(1500); scaleY.setRepeatMode(ValueAnimator.REVERSE);
        scaleY.setRepeatCount(ValueAnimator.INFINITE); scaleY.start();

        TextView heroTitle = label("How can I help you today?", 17, Color.WHITE);
        heroTitle.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams htp = new LinearLayout.LayoutParams(-1, 30);
        htp.setMargins(0, 5, 0, 0);
        hero.addView(heroTitle, htp);
        hero.addView(label("Chat, speak, and explore with ARCHER", 10, Color.rgb(195, 190, 231)));

        status = label("●  ONLINE  •  READY", 10, Color.rgb(115, 241, 205));
        status.setBackground(bg(Color.rgb(12, 28, 43), Color.rgb(39, 94, 112)));
        root.addView(status, new LinearLayout.LayoutParams(-1, 30));

        Button setup = makeButton("⚙  AI SETUP");
        setup.setBackground(gradient(Color.rgb(35, 42, 83), Color.rgb(18, 23, 51), Color.rgb(76, 85, 145)));
        LinearLayout.LayoutParams setupParams = new LinearLayout.LayoutParams(-1, 46);
        setupParams.setMargins(0, 8, 0, 8);
        root.addView(setup, setupParams);
        setup.setOnClickListener(v -> showKeyDialog());

        Button apps = makeButton("▦  MY INSTALLED APPS");
        apps.setTextSize(20);
        apps.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
        apps.setPadding(12, 8, 12, 8);
        apps.setBackground(gradient(Color.rgb(12, 65, 77), Color.rgb(8, 37, 55), Color.rgb(44, 192, 240)));
        LinearLayout.LayoutParams appsParams = new LinearLayout.LayoutParams(-1, 64);
        appsParams.setMargins(0, 0, 0, 10);
        root.addView(apps, appsParams);
        apps.setOnClickListener(v -> showInstalledAppsDialog());

        TextView chatHeading = label("  CONVERSATION", 10, Color.rgb(183, 174, 229));
        chatHeading.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        root.addView(chatHeading, new LinearLayout.LayoutParams(-1, 24));

        ScrollView scroll = new ScrollView(this);
        log = new LinearLayout(this);
        log.setOrientation(1);
        log.setPadding(10, 8, 10, 8);
        log.setBackground(gradient(Color.rgb(15, 17, 43), Color.rgb(7, 10, 28), Color.rgb(53, 48, 103)));
        scroll.addView(log);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, 0, 1);
        sp.setMargins(0, 2, 0, 8);
        root.addView(scroll, sp);
        addLine("ARCHER", "আমি প্রস্তুত। বাংলায় কথা বলুন অথবা নিচে লিখুন।");

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        input = new EditText(this);
        input.setSingleLine(true);
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(Color.rgb(143, 139, 180));
        input.setHint("Message ARCHER...");
        input.setPadding(14, 0, 12, 0);
        input.setBackground(bg(Color.rgb(17, 19, 46), Color.rgb(77, 69, 143)));
        row.addView(input, new LinearLayout.LayoutParams(0, 50, 1));
        send = makeButton("SEND");
        send.setBackground(gradient(Color.rgb(103, 78, 222), Color.rgb(54, 42, 139), Color.rgb(151, 132, 255)));
        LinearLayout.LayoutParams sendParams = new LinearLayout.LayoutParams(78, 50);
        sendParams.setMargins(7, 0, 0, 0);
        row.addView(send, sendParams);
        root.addView(row);
        send.setOnClickListener(v -> sendTyped());
        input.setOnEditorActionListener((v, a, e) -> { sendTyped(); return true; });

        LinearLayout creditBar = new LinearLayout(this);
        creditBar.setGravity(Gravity.CENTER);
        creditBar.setOrientation(LinearLayout.HORIZONTAL);
        creditBar.setPadding(0, 5, 0, 2);

        TextView developerIcon = label("AK", 21, Color.WHITE);
        developerIcon.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
        GradientDrawable developerIconBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(91, 75, 220), Color.rgb(19, 166, 205)});
        developerIconBg.setShape(GradientDrawable.OVAL);
        developerIconBg.setStroke(2, Color.rgb(143, 218, 255));
        developerIcon.setBackground(developerIconBg);
        creditBar.addView(developerIcon, new LinearLayout.LayoutParams(48, 48));

        LinearLayout creditText = new LinearLayout(this);
        creditText.setOrientation(LinearLayout.VERTICAL);
        creditText.setGravity(Gravity.CENTER_VERTICAL);
        TextView creditTitle = label("DEVELOPED BY", 9, Color.rgb(151, 151, 194));
        creditTitle.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        TextView creditName = label("ABDUL KADER", 15, Color.rgb(226, 220, 255));
        creditName.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
        creditName.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        creditText.addView(creditTitle);
        creditText.addView(creditName);
        LinearLayout.LayoutParams creditTextParams = new LinearLayout.LayoutParams(-2, 48);
        creditTextParams.setMargins(10, 0, 0, 0);
        creditBar.addView(creditText, creditTextParams);

        root.addView(creditBar, new LinearLayout.LayoutParams(-1, 54));
    }

    private void addMetric(LinearLayout parent, String heading, String value, int accent) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(1);
        tile.setGravity(Gravity.CENTER);
        tile.setBackground(bg(Color.rgb(6, 25, 43), Color.rgb(22, 100, 135)));
        TextView h = label(heading, 8, Color.rgb(130, 175, 195));
        TextView v = label(value, 10, accent);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        tile.addView(h);
        tile.addView(v);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1);
        p.setMargins(3, 0, 3, 0);
        parent.addView(tile, p);
    }
    private void addLine(String who,String message) {
        TextView v=label(who+"  ›  "+message,13,Color.rgb(210,235,248));
        v.setGravity(Gravity.START); v.setPadding(8,10,8,10); log.addView(v);
        if(log.getParent() instanceof ScrollView) { ScrollView s=(ScrollView)log.getParent(); s.post(()->s.fullScroll(View.FOCUS_DOWN)); }
    }
    private void showKeyDialog() {
        EditText field=new EditText(this); field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setHint("Paste Gemini API key"); field.setText(prefs.getString(API_KEY,""));
        new AlertDialog.Builder(this).setTitle("Connect free-tier Gemini")
            .setMessage("Create a key in Google AI Studio. Free-tier quotas apply. The key is stored on this device; do not share an APK with your configured key.")
            .setView(field).setPositiveButton("SAVE",(d,w)->{
                String key=field.getText().toString().trim();
                if(key.isEmpty()) { prefs.edit().remove(API_KEY).apply(); addLine("ARCHER","AI key removed."); }
                else { prefs.edit().putString(API_KEY,key).apply(); addLine("ARCHER","Key saved on this device. Send a message to test AI."); }
            }).setNeutralButton("GET FREE KEY",(d,w)->{
                try { startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://aistudio.google.com/app/apikey"))); } catch(Exception ignored) {}
            }).setNegativeButton("CANCEL",null).show();
    }
    private void sendTyped() { String s=input.getText().toString().trim(); if(!s.isEmpty()){input.setText("");handle(s);} }
    private void startAutoVoice() {
        autoListenEnabled = true;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
            return;
        }
        launchSpeech();
    }
    private void launchSpeech() {
        if (!autoListenEnabled || recognizerActive || isFinishing()
                || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return;
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            status.setText("SPEECH SERVICE UNAVAILABLE");
            addLine("ARCHER", "Speech recognition service পাওয়া যাচ্ছে না। Google Speech Services চালু করুন।");
            return;
        }
        try {
            if (speechRecognizer == null) {
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
                speechRecognizer.setRecognitionListener(new RecognitionListener() {
                    @Override public void onReadyForSpeech(Bundle params) {
                        status.setText("🎙  ARCHER IS LISTENING...");
                    }
                    @Override public void onBeginningOfSpeech() {
                        status.setText("🎙  HEARING YOU...");
                    }
                    @Override public void onRmsChanged(float rmsdB) {}
                    @Override public void onBufferReceived(byte[] buffer) {}
                    @Override public void onEndOfSpeech() {
                        status.setText("PROCESSING VOICE...");
                    }
                    @Override public void onError(int error) {
                        recognizerActive = false;
                        if (autoListenEnabled && error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                            scheduleVoiceRestart();
                        } else if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                            autoListenEnabled = false;
                            status.setText("MICROPHONE PERMISSION REQUIRED");
                        }
                    }
                    @Override public void onResults(Bundle results) {
                        recognizerActive = false;
                        ArrayList<String> matches = results == null ? null
                                : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        if (matches != null && !matches.isEmpty()) {
                            handle(matches.get(0));
                        } else {
                            addLine("ARCHER", "কথা বুঝতে পারিনি। আবার বলুন।");
                        }
                        scheduleVoiceRestart();
                    }
                    @Override public void onPartialResults(Bundle partialResults) {}
                    @Override public void onEvent(int eventType, Bundle params) {}
                });
            }
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD");
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "bn-BD");
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
            recognizerActive = true;
            speechRecognizer.startListening(intent);
        } catch (Exception e) {
            recognizerActive = false;
            addLine("ARCHER", "Voice error: " + e.getMessage());
            scheduleVoiceRestart();
        }
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g) {
        super.onRequestPermissionsResult(r,p,g);
        if(r==REQ_AUDIO){if(g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED)startAutoVoice();else { autoListenEnabled = false; addLine("ARCHER","Microphone permission না দিলে auto voice চালু হবে না। Android Settings থেকে permission দিন।"); }}
    }
    private void scheduleVoiceRestart() {
        voiceHandler.removeCallbacks(restartVoice);
        if (autoListenEnabled && !isFinishing() && !speechOutputActive) voiceHandler.postDelayed(restartVoice, 2800L);
    }

    @Override protected void onResume() {
        super.onResume();
        if (autoListenEnabled && !recognizerActive && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            voiceHandler.removeCallbacks(restartVoice);
            voiceHandler.postDelayed(restartVoice, 700L);
        }
    }

    @Override protected void onPause() {
        voiceHandler.removeCallbacks(restartVoice);
        if (speechRecognizer != null) {
            try { speechRecognizer.cancel(); } catch (Exception ignored) {}
        }
        recognizerActive = false;
        super.onPause();
    }

    private void handle(String command) {
        addLine("YOU",command); String c=command.toLowerCase(Locale.ROOT).trim(); String answer=null;
        if(c.equals("hello")||c.equals("hi")||c.startsWith("hello ")) answer="হ্যালো! আমি কীভাবে আপনাকে সাহায্য করতে পারি?";
        else if (isShowAppsCommand(c)) {
            showInstalledAppsDialog();
            answer="আপনার ইনস্টল করা অ্যাপগুলোর তালিকা খুলেছি। যে অ্যাপটি চান সেটিতে চাপ দিন।";
        }
        else if (isOpenAppCommand(c)) {
            if (!openAppFromVoiceCommand(c)) {
                String appName = extractAppName(c);
                if (appName.isEmpty()) {
                    showInstalledAppsDialog();
                    answer="ইনস্টল করা অ্যাপের তালিকা খুলেছি।";
                } else {
                    addLine("ARCHER", "‘" + appName + "’ অ্যাপটি খুঁজে পাইনি। অ্যাপের নাম স্পষ্ট করে বলুন, যেমন Open YouTube।");
                    return;
                }
            } else return;
        }
        else if(c.contains("time")) answer="এখন সময় "+new java.text.SimpleDateFormat("hটা mmমিনিট",new Locale("bn","BD")).format(new Date())+"।";
        else if(c.equals("open settings")||c.equals("open android settings")) {
            answer="অ্যান্ড্রয়েড সেটিংস খুলছি।"; try{startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));}catch(Exception ignored){}
        } else if(c.equals("clear chat")) { log.removeAllViews(); while(history.length()>0) history.remove(0); answer="চ্যাট পরিষ্কার করা হয়েছে। নতুন কথোপকথন শুরু করুন।"; }
        if(answer!=null){addLine("ARCHER",answer);speak(answer);} else askGemini(command);
    }

    // Show only launchable apps visible through the narrow launcher-intent query in the manifest.
    private List<android.content.pm.ResolveInfo> getLaunchableApps() {
        Intent query = new Intent(Intent.ACTION_MAIN);
        query.addCategory(Intent.CATEGORY_LAUNCHER);
        List<android.content.pm.ResolveInfo> apps = getPackageManager().queryIntentActivities(query, 0);
        Collections.sort(apps, (a, b) -> String.valueOf(a.loadLabel(getPackageManager()))
                .compareToIgnoreCase(String.valueOf(b.loadLabel(getPackageManager()))));
        return apps;
    }

    private void showInstalledAppsDialog() {
        List<android.content.pm.ResolveInfo> apps = getLaunchableApps();
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(12, 8, 12, 8);
        int count = 0;
        for (android.content.pm.ResolveInfo info : apps) {
            String pkg = info.activityInfo.packageName;
            if (getPackageName().equals(pkg)) continue;
            count++;

            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(12, 8, 12, 8);
            item.setBackground(bg(Color.rgb(14, 28, 54), Color.rgb(42, 105, 143)));

            ImageView appIcon = new ImageView(this);
            appIcon.setImageDrawable(info.loadIcon(getPackageManager()));
            appIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(52, 52);
            iconParams.setMargins(0, 0, 16, 0);
            item.addView(appIcon, iconParams);

            TextView appName = label(String.valueOf(info.loadLabel(getPackageManager())),
                    17, Color.WHITE);
            appName.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            appName.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            item.addView(appName, new LinearLayout.LayoutParams(0, 56, 1));

            TextView openMark = label("OPEN  ›", 11, Color.rgb(75, 218, 244));
            openMark.setTypeface(Typeface.DEFAULT_BOLD);
            item.addView(openMark, new LinearLayout.LayoutParams(-2, 56));

            LinearLayout.LayoutParams itemParams = new LinearLayout.LayoutParams(-1, 72);
            itemParams.setMargins(0, 4, 0, 4);
            list.addView(item, itemParams);
            item.setOnClickListener(v -> launchPackage(pkg));
        }
        if (count == 0) {
            addLine("ARCHER", "খোলার মতো অন্য কোনো ইনস্টল করা অ্যাপ পাওয়া যায়নি।");
            return;
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(list);
        new AlertDialog.Builder(this)
                .setTitle("MY INSTALLED APPS  •  " + count)
                .setView(scroll)
                .setNegativeButton("CLOSE", null)
                .show();
    }
    // Recognize app names even when speech recognition places the app name before or after the verb.
    private boolean openAppFromVoiceCommand(String command) {
        String normalized = command.toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N} ]", " ")
                .replaceAll("\\s+", " ").trim();
        List<android.content.pm.ResolveInfo> apps = getLaunchableApps();
        android.content.pm.ResolveInfo best = null;
        int bestLength = 0;
        for (android.content.pm.ResolveInfo info : apps) {
            if (getPackageName().equals(info.activityInfo.packageName)) continue;
            String label = String.valueOf(info.loadLabel(getPackageManager()))
                    .toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N} ]", " ").trim();
            if (label.length() >= 3 && normalized.contains(label) && label.length() > bestLength) {
                best = info; bestLength = label.length();
            }
        }
        // Common spoken Bengali names for popular apps whose launcher labels are in English.
        String[][] aliases = {
            {"ইউটিউব", "youtube"}, {"হোয়াটসঅ্যাপ", "whatsapp"}, {"হোয়াটসাপ", "whatsapp"},
            {"হোয়াটস অ্যাপ", "whatsapp"}, {"ফেসবুক", "facebook"}, {"মেসেঞ্জার", "messenger"},
            {"ইনস্টাগ্রাম", "instagram"}, {"ক্রোম", "chrome"}, {"জিমেইল", "gmail"},
            {"টিকটক", "tiktok"}, {"প্লে স্টোর", "play store"}, {"গুগল ম্যাপ", "maps"},
            {"গুগল ম্যাপস", "maps"}
        };
        for (String[] alias : aliases) {
            if (!normalized.contains(alias[0])) continue;
            for (android.content.pm.ResolveInfo info : apps) {
                if (getPackageName().equals(info.activityInfo.packageName)) continue;
                String pkg = info.activityInfo.packageName.toLowerCase(Locale.ROOT);
                String label = String.valueOf(info.loadLabel(getPackageManager())).toLowerCase(Locale.ROOT);
                if (label.contains(alias[1]) || pkg.contains(alias[1])) {
                    int score = alias[0].length() + 100;
                    if (score > bestLength) { best = info; bestLength = score; }
                }
            }
        }
        if (best == null) return false;
        String appLabel = String.valueOf(best.loadLabel(getPackageManager()));
        launchPackage(best.activityInfo.packageName);
        addLine("ARCHER", appLabel + " খুলছি।");
        return true;
    }

    private boolean isShowAppsCommand(String c) {
        String s = c.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N} ]", " ")
                .replaceAll("\\s+", " ").trim();
        return s.equals("show apps") || s.equals("my installed apps")
                || s.equals("open my installed apps") || s.equals("open installed apps")
                || s.equals("আমার অ্যাপ দেখাও") || s.equals("ইনস্টল করা অ্যাপ দেখাও")
                || s.equals("আমার ইনস্টল করা অ্যাপ দেখাও")
                || s.equals("মাই ইনস্টল অ্যাপ") || s.equals("মাই ইনস্টলড অ্যাপ")
                || s.equals("মাই ইনস্টল অ্যাপস") || s.equals("ইনস্টল অ্যাপ দেখাও")
                || s.equals("সব অ্যাপ দেখাও") || s.equals("সব অ্যাপ খোলো");
    }

    private boolean isOpenAppCommand(String c) {
        return c.startsWith("open ") || c.startsWith("launch ")
                || c.startsWith("ওপেন ") || c.startsWith("খোলো ")
                || c.startsWith("খুলে দাও ") || c.startsWith("চালু কর ")
                || c.startsWith("অ্যাপ খোলো ") || c.endsWith(" খোলো")
                || c.endsWith(" খুলে দাও") || c.endsWith(" ওপেন কর")
                || c.endsWith(" open") || c.endsWith(" চালু কর")
                || c.equals("open app") || isShowAppsCommand(c);
    }

    private String extractAppName(String c) {
        String[] prefixes = {"open app ", "open ", "launch ", "ওপেন ",
                "খুলে দাও ", "খোলো ", "চালু কর ", "অ্যাপ খোলো "};
        for (String prefix : prefixes) if (c.startsWith(prefix)) return c.substring(prefix.length()).trim();
        String[] suffixes = {" খোলো", " খুলে দাও", " ওপেন কর", " open", " চালু কর"};
        for (String suffix : suffixes) if (c.endsWith(suffix)) return c.substring(0, c.length() - suffix.length()).trim();
        return "";
    }

    private void openInstalledApp(String requested) {
        List<android.content.pm.ResolveInfo> apps = getLaunchableApps();
        ArrayList<android.content.pm.ResolveInfo> matches = new ArrayList<>();
        String q = requested.toLowerCase(Locale.ROOT).trim();
        for (android.content.pm.ResolveInfo info : apps) {
            if (getPackageName().equals(info.activityInfo.packageName)) continue;
            String label = String.valueOf(info.loadLabel(getPackageManager())).toLowerCase(Locale.ROOT);
            String pkg = info.activityInfo.packageName.toLowerCase(Locale.ROOT);
            if (label.equals(q) || pkg.equals(q)) { matches.clear(); matches.add(info); break; }
            if (label.startsWith(q) || label.contains(q) || pkg.contains(q)) matches.add(info);
        }
        if (matches.isEmpty()) {
            addLine("ARCHER", "‘" + requested + "’ নামে কোনো খোলারযোগ্য ইনস্টল করা অ্যাপ পাইনি। MY INSTALLED APPS চাপুন।");
            return;
        }
        if (matches.size() == 1) {
            String label = String.valueOf(matches.get(0).loadLabel(getPackageManager()));
            launchPackage(matches.get(0).activityInfo.packageName);
            addLine("ARCHER", label + " খুলছি।");
            return;
        }
        String[] labels = new String[matches.size()];
        for (int i = 0; i < matches.size(); i++) labels[i] = String.valueOf(matches.get(i).loadLabel(getPackageManager()));
        new AlertDialog.Builder(this).setTitle("কোন অ্যাপটি খুলব?")
                .setItems(labels, (d, which) -> launchPackage(matches.get(which).activityInfo.packageName))
                .setNegativeButton("CANCEL", null).show();
    }

    private void launchPackage(String packageName) {
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(packageName);
            if (launch == null) { addLine("ARCHER", "এই অ্যাপটির launcher activity পাওয়া যায়নি।"); return; }
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(launch);
        } catch (Exception e) {
            addLine("ARCHER", "অ্যাপ খোলা যায়নি: " + e.getMessage());
        }
    }

    private void speak(String s) {
        if (tts != null) {
            if (bengaliTtsAvailable) {
                // Pause recognition while ARCHER speaks to prevent speaker-to-mic echo.
                speechOutputActive = true;
                voiceHandler.removeCallbacks(restartVoice);
                if (speechRecognizer != null && recognizerActive) {
                    try { speechRecognizer.cancel(); } catch (Exception ignored) {}
                    recognizerActive = false;
                }
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String utteranceId) {}
                    @Override public void onDone(String utteranceId) {
                        runOnUiThread(() -> {
                            speechOutputActive = false;
                            scheduleVoiceRestart();
                        });
                    }
                    @Override public void onError(String utteranceId) {
                        runOnUiThread(() -> {
                            speechOutputActive = false;
                            scheduleVoiceRestart();
                        });
                    }
                });
                int result = tts.speak(s, TextToSpeech.QUEUE_FLUSH, null, "archer_reply");
                if (result == TextToSpeech.ERROR) {
                    speechOutputActive = false;
                    scheduleVoiceRestart();
                }
            } else {
                addLine("ARCHER", "বাংলা ভয়েস পাওয়া যাচ্ছে না। Android-এর Text-to-speech সেটিংসে Bengali voice data ইনস্টল করুন।");
            }
        }
    }
    private void askGemini(String prompt) {
        String key=prefs.getString(API_KEY,"");
        if(key.isEmpty()){addLine("ARCHER","এখনও AI সংযুক্ত হয়নি। AI SETUP চাপুন এবং free-tier Gemini API key যোগ করুন। স্থানীয় কমান্ড কাজ করবে।");return;}
        send.setEnabled(false); status.setText("GEMINI AI  •  THINKING...");
        try {
            history.put(new JSONObject().put("role","user").put("parts",new JSONArray().put(new JSONObject().put("text",prompt))));
            while(history.length()>12)history.remove(0);
        } catch(Exception e){send.setEnabled(true);return;}
        worker.execute(()->{
            HttpURLConnection conn=null;
            try {
                URL url=new URL("https://generativelanguage.googleapis.com/v1beta/models/"+MODEL+":generateContent");
                conn=(HttpURLConnection)url.openConnection(); conn.setRequestMethod("POST");
                conn.setConnectTimeout(20000);conn.setReadTimeout(30000);conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type","application/json; charset=utf-8");
                conn.setRequestProperty("x-goog-api-key",key);
                JSONObject body=new JSONObject();
                body.put("systemInstruction",new JSONObject().put("parts",new JSONArray().put(new JSONObject().put("text","You are ARCHER, a helpful Android personal assistant. Always understand Bangla and answer in natural, simple Bengali (বাংলা), using Bengali script. Keep replies concise, friendly and practical. Never claim to perform a device action unless the app actually did it."))));
                JSONArray contents=new JSONArray(); for(int n=0;n<history.length();n++)contents.put(history.getJSONObject(n));
                body.put("contents",contents); body.put("generationConfig",new JSONObject().put("temperature",0.7).put("maxOutputTokens",700));
                try(OutputStream out=conn.getOutputStream()){out.write(body.toString().getBytes(StandardCharsets.UTF_8));}
                int code=conn.getResponseCode(); InputStream stream=code>=200&&code<300?conn.getInputStream():conn.getErrorStream();
                StringBuilder raw=new StringBuilder();
                try(BufferedReader reader=new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8))){String line;while((line=reader.readLine())!=null)raw.append(line);}
                JSONObject response=new JSONObject(raw.toString());
                if(code<200||code>=300){JSONObject err=response.optJSONObject("error");throw new Exception(err==null?"HTTP "+code:err.optString("message","HTTP "+code));}
                JSONArray candidates=response.optJSONArray("candidates"); if(candidates==null||candidates.length()==0)throw new Exception("AI returned no answer.");
                JSONObject content=candidates.getJSONObject(0).optJSONObject("content"); JSONArray parts=content==null?null:content.optJSONArray("parts");
                StringBuilder answer=new StringBuilder();
                if(parts!=null)for(int n=0;n<parts.length();n++){String t=parts.getJSONObject(n).optString("text","");if(!t.isEmpty()){if(answer.length()>0)answer.append("\n");answer.append(t);}}
                if(answer.length()==0)throw new Exception("AI returned an empty answer.");
                String reply=answer.toString().trim();
                history.put(new JSONObject().put("role","model").put("parts",new JSONArray().put(new JSONObject().put("text",reply))));
                runOnUiThread(()->{addLine("ARCHER",reply);status.setText("SYSTEM ONLINE  •  READY");send.setEnabled(true);speak(reply);});
            } catch(Exception e){runOnUiThread(()->{status.setText("SYSTEM ONLINE  •  READY");send.setEnabled(true);addLine("ARCHER","AI request failed: "+e.getMessage()+" Check API key, internet and free-tier quota.");});}
            finally{if(conn!=null)conn.disconnect();}
        });
    }
    @Override protected void onDestroy(){autoListenEnabled=false;voiceHandler.removeCallbacksAndMessages(null);if(speechRecognizer!=null){speechRecognizer.destroy();speechRecognizer=null;}worker.shutdownNow();if(tts!=null){tts.stop();tts.shutdown();}super.onDestroy();}
}