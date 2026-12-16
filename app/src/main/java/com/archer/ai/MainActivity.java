package com.archer.ai;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int REQ_RECORD_AUDIO = 4101;
    private static final int REQ_SPEECH = 4102;
    private LinearLayout log;
    private TextToSpeech tts;
    private TextView status;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.rgb(4, 12, 28));
        getWindow().setNavigationBarColor(Color.rgb(4, 12, 28));
        tts = new TextToSpeech(this, result -> {
            if (result == TextToSpeech.SUCCESS) tts.setLanguage(Locale.US);
        });
        buildUi();
    }

    private GradientDrawable bg(int color, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color); d.setCornerRadius(28);
        d.setStroke(2, stroke); return d;
    }

    private TextView text(String value, int size, int color) {
        TextView v = new TextView(this);
        v.setText(value); v.setTextSize(size); v.setTextColor(color);
        v.setGravity(Gravity.CENTER); return v;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(22, 28, 22, 18);
        root.setBackgroundColor(Color.rgb(4, 10, 24));
        setContentView(root);

        TextView brand = text("A R C H E R   A I", 22, Color.rgb(91, 220, 255));
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(brand, new LinearLayout.LayoutParams(-1, 54));
        root.addView(text("PERSONAL INTELLIGENCE SYSTEM", 10, Color.LTGRAY),
                new LinearLayout.LayoutParams(-1, 28));

        TextView orb = text("A", 64, Color.WHITE);
        orb.setTypeface(Typeface.DEFAULT_BOLD);
        orb.setBackground(bg(Color.rgb(9, 42, 73), Color.rgb(48, 206, 255)));
        LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(190, 190);
        op.gravity = Gravity.CENTER; op.setMargins(0, 30, 0, 18);
        root.addView(orb, op);

        status = text("SYSTEM ONLINE  •  READY", 12, Color.rgb(87, 235, 190));
        root.addView(status, new LinearLayout.LayoutParams(-1, 36));

        ScrollView scroller = new ScrollView(this);
        log = new LinearLayout(this); log.setOrientation(LinearLayout.VERTICAL);
        log.setPadding(10, 10, 10, 10);
        log.setBackground(bg(Color.rgb(8, 20, 38), Color.rgb(25, 88, 125)));
        scroller.addView(log);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, 0, 1);
        sp.setMargins(0, 16, 0, 14); root.addView(scroller, sp);
        addLine("ARCHER", "Hello. I am online. Tap Voice to speak or try a command.");

        Button voice = button("🎙  VOICE COMMAND");
        root.addView(voice, buttonParams());
        voice.setOnClickListener(v -> startVoice());

        Button apps = button("OPEN SETTINGS");
        root.addView(apps, buttonParams());
        apps.setOnClickListener(v -> {
            try { startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS)); }
            catch (Exception e) { addLine("ARCHER", "Could not open Settings."); }
        });
    }

    private LinearLayout.LayoutParams buttonParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, 54);
        p.setMargins(0, 5, 0, 5); return p;
    }

    private Button button(String label) {
        Button b = new Button(this); b.setText(label);
        b.setTextColor(Color.WHITE); b.setTextSize(13);
        b.setBackground(bg(Color.rgb(10, 48, 76), Color.rgb(44, 192, 240)));
        return b;
    }

    private void addLine(String who, String message) {
        TextView line = text(who + "  ›  " + message, 13, Color.rgb(210, 235, 248));
        line.setGravity(Gravity.START); line.setPadding(8, 10, 8, 10);
        log.addView(line);
    }

    private void startVoice() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO);
            return;
        }
        launchSpeechActivity();
    }

    private void launchSpeechActivity() {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.US.toLanguageTag());
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to ARCHER");
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
        try {
            // Try Google's recognizer explicitly first; then allow any installed provider.
            Intent googleIntent = new Intent(intent);
            googleIntent.setPackage("com.google.android.googlequicksearchbox");
            Intent launchIntent = googleIntent.resolveActivity(getPackageManager()) != null
                    ? googleIntent : intent;
            if (launchIntent.resolveActivity(getPackageManager()) == null) {
                status.setText("VOICE SERVICE NOT FOUND");
                addLine("ARCHER", "Android cannot find a speech recognition provider. Install 'Speech Recognition & Synthesis' by Google from Play Store, then restart your phone.");
                return;
            }
            status.setText("WAITING FOR VOICE...");
            startActivityForResult(launchIntent, REQ_SPEECH);
        } catch (Exception e) {
            status.setText("SYSTEM ONLINE  •  READY");
            addLine("ARCHER", "Could not start voice input: " + e.getMessage());
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_RECORD_AUDIO) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                launchSpeechActivity();
            } else {
                addLine("ARCHER", "Microphone permission is required. Allow it in Android Settings > Apps > ARCHER AI > Permissions.");
            }
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        status.setText("SYSTEM ONLINE  •  READY");
        if (requestCode == REQ_SPEECH) {
            if (resultCode == RESULT_OK && data != null) {
                ArrayList<String> matches = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (matches != null && !matches.isEmpty()) handle(matches.get(0));
                else addLine("ARCHER", "No speech was recognized. Please try again.");
            } else if (resultCode == RESULT_CANCELED) {
                addLine("ARCHER", "Voice input was cancelled or no speech was captured.");
            } else {
                addLine("ARCHER", "Voice input failed. Check Google Speech Services and internet connection.");
            }
        }
    }

    private void handle(String command) {
        addLine("YOU", command);
        String c = command.toLowerCase(Locale.US);
        String answer;
        if (c.contains("hello") || c.contains("hi")) answer = "Hello. How can I help you?";
        else if (c.contains("time")) answer = "The current time is " + java.text.DateFormat.getTimeInstance().format(new java.util.Date());
        else if (c.contains("settings")) {
            answer = "Opening Android settings.";
            try { startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS)); } catch (Exception ignored) {}
        } else answer = "I heard you. Online AI chat and more device actions can be connected in the next version.";
        addLine("ARCHER", answer);
        if (tts != null) tts.speak(answer, TextToSpeech.QUEUE_FLUSH, null, "archer_reply");
    }

    @Override protected void onDestroy() {
        if (tts != null) { tts.stop(); tts.shutdown(); }
        super.onDestroy();
    }
}