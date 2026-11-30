package com.cehquest.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int REQ_SPEECH = 77;
    private WebView web;
    private TextToSpeech tts;
    private volatile boolean ttsReady = false;
    private volatile boolean ttsFailed = false;
    private String[] pending;   // speak() call that arrived before the voice engine was ready

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.parseColor("#0A0F1D"));
        getWindow().setNavigationBarColor(Color.parseColor("#0A0F1D"));
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#0A0F1D"));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);          // progress is saved in localStorage
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);            // load the bundled app from assets
        s.setMediaPlaybackRequiresUserGesture(false);
        web.setWebViewClient(new WebViewClient());
        web.setWebChromeClient(new WebChromeClient());
        initVoice();
        web.addJavascriptInterface(new VoiceBridge(), "AndroidVoice");   // Maya's voice + ears
        setContentView(web);
        if (savedInstanceState != null) web.restoreState(savedInstanceState);
        else web.loadUrl("file:///android_asset/index.html");
    }

    /* ---------------- Maya's voice: Android text-to-speech ---------------- */
    private void initVoice() {
        tts = new TextToSpeech(this, status -> {
            if (status != TextToSpeech.SUCCESS) { ttsFailed = true; flushPendingAsDone(); return; }
            int r = tts.setLanguage(Locale.US);
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) tts.setLanguage(Locale.getDefault());
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { }
                @Override public void onDone(String id) { if (!id.contains("#")) js("window.__voiceDone && __voiceDone(" + JSONObject.quote(id) + ")"); }
                @Override public void onError(String id) { if (!id.contains("#")) js("window.__voiceDone && __voiceDone(" + JSONObject.quote(id) + ")"); }
            });
            ttsReady = true;
            String[] p = pending; pending = null;
            if (p != null) doSpeak(p[0], Float.parseFloat(p[1]), Float.parseFloat(p[2]), p[3]);
        });
    }

    private void flushPendingAsDone() {
        String[] p = pending; pending = null;
        if (p != null) js("window.__voiceDone && __voiceDone(" + JSONObject.quote(p[3]) + ")");
    }

    private void doSpeak(String text, float rate, float pitch, String id) {
        tts.setSpeechRate(rate);
        tts.setPitch(pitch);
        List<String> parts = split(text, Math.min(3500, TextToSpeech.getMaxSpeechInputLength() - 100));
        for (int i = 0; i < parts.size(); i++) {
            boolean last = i == parts.size() - 1;
            Bundle b = new Bundle();
            String uid = last ? id : id + "#" + i;   // only the last piece reports "done" to the app
            tts.speak(parts.get(i), i == 0 ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD, b, uid);
        }
    }

    private static List<String> split(String t, int max) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String s : t.split("(?<=[.!?])\\s+")) {
            if (cur.length() + s.length() + 1 > max && cur.length() > 0) { out.add(cur.toString()); cur.setLength(0); }
            while (s.length() > max) { out.add(s.substring(0, max)); s = s.substring(max); }
            if (cur.length() > 0) cur.append(' ');
            cur.append(s);
        }
        if (cur.length() > 0) out.add(cur.toString());
        if (out.isEmpty()) out.add(" ");
        return out;
    }

    private void js(String code) {
        if (web == null) return;
        web.post(() -> web.evaluateJavascript(code, null));
    }

    /** Methods the web app calls as window.AndroidVoice.* */
    private class VoiceBridge {
        @JavascriptInterface public boolean canSpeak() { return !ttsFailed; }

        @JavascriptInterface public void speak(String text, float rate, float pitch, String id) {
            if (ttsFailed) { js("window.__voiceDone && __voiceDone(" + JSONObject.quote(id) + ")"); return; }
            if (!ttsReady) { pending = new String[]{text, String.valueOf(rate), String.valueOf(pitch), id}; return; }
            doSpeak(text, rate, pitch, id);
        }

        @JavascriptInterface public void stop() { pending = null; if (ttsReady) tts.stop(); }

        @JavascriptInterface public boolean canListen() {
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            return !getPackageManager().queryIntentActivities(i, 0).isEmpty();
        }

        @JavascriptInterface public void listen() {
            runOnUiThread(() -> {
                if (ttsReady) tts.stop();
                Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag());
                i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Talk to Maya");
                i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
                try { startActivityForResult(i, REQ_SPEECH); }
                catch (ActivityNotFoundException e) { js("window.__voiceHeard && __voiceHeard('')"); }
            });
        }

        /** Keep the screen awake while Maya reads in hands-free mode. */
        @JavascriptInterface public void keepAwake(boolean on) {
            runOnUiThread(() -> {
                if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            });
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_SPEECH) return;
        String heard = "";
        if (resultCode == RESULT_OK && data != null) {
            ArrayList<String> r = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (r != null && !r.isEmpty() && r.get(0) != null) heard = r.get(0);
        }
        js("window.__voiceHeard && __voiceHeard(" + JSONObject.quote(heard) + ")");
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();   // in-app back (closes lessons, Maya, returns to previous screen)
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (tts != null) { tts.stop(); tts.shutdown(); }
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
