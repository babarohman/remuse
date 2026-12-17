package id.museku.pro;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.widget.EditText;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Locale;

/**
 * Dikte suara (SpeechRecognizer) + bacakan balasan (TTS).
 * Terikat lifecycle activity pemilik (A29): meninggalkan layar
 * membatalkan dikte, TTS tertunda, dan bacaan berjalan. Referensi
 * activity lemah (WeakReference), tidak menahan Activity.
 */
public final class Voice {
    private Voice() {}

    private static SpeechRecognizer recognizer;
    private static TextToSpeech tts;
    private static boolean ttsReady = false;
    private static WeakReference<Activity> owner;
    private static WeakReference<EditText> dictateTarget;
    private static String pendingSpeak;
    private static boolean lifecycleBound = false;

    private static boolean ownerAlive() {
        Activity a = owner == null ? null : owner.get();
        return a != null && !a.isFinishing() && !a.isDestroyed();
    }
    private static void bindLifecycle(Activity act) {
        owner = new WeakReference<>(act);
        if (lifecycleBound) return;
        lifecycleBound = true;
        act.getApplication().registerActivityLifecycleCallbacks(
                new Application.ActivityLifecycleCallbacks() {
                    @Override public void onActivityStopped(Activity a) {
                        if (owner != null && owner.get() == a) stopAll();
                    }
                    @Override public void onActivityDestroyed(Activity a) {
                        if (owner != null && owner.get() == a) stopAll();
                    }
                    @Override public void onActivityCreated(Activity a, Bundle b) {}
                    @Override public void onActivityStarted(Activity a) {}
                    @Override public void onActivityResumed(Activity a) {}
                    @Override public void onActivityPaused(Activity a) {}
                    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
                });
    }

    /** Mulai dikte ke kolom teks. Pemanggil sudah memastikan izin mikrofon. */
    public static void dictate(Activity act, EditText target) {
        if (!SpeechRecognizer.isRecognitionAvailable(act)) {
            Toast.makeText(act, Store.t(act,
                    "Pengenalan suara tidak tersedia di perangkat ini. Ketik pesan seperti biasa.",
                    "Speech recognition is not available on this device. Type the message instead."),
                    Toast.LENGTH_LONG).show();
            return;
        }
        bindLifecycle(act);
        dictateTarget = new WeakReference<>(target);
        stopDictate();
        recognizer = SpeechRecognizer.createSpeechRecognizer(act);
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle p) {
                if (ownerAlive()) Toast.makeText(act, Store.t(act,
                        "Mendengarkan… bicara sekarang.",
                        "Listening… speak now."), Toast.LENGTH_SHORT).show();
            }
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float rms) {}
            @Override public void onBufferReceived(byte[] b) {}
            @Override public void onEndOfSpeech() {}
            @Override public void onError(int error) {
                if (ownerAlive()) {
                    String msg = error == SpeechRecognizer.ERROR_NO_MATCH
                            ? Store.t(act, "Suara tidak terbaca. Coba lagi lebih dekat ke mikrofon.",
                                    "Speech not recognized. Try again closer to the microphone.")
                            : error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                            ? Store.t(act, "Izin mikrofon belum diberikan. Berikan izin mikrofon di Pengaturan aplikasi, lalu coba lagi.",
                                    "Microphone permission not granted. Allow the microphone in app Settings, then try again.")
                            : error == SpeechRecognizer.ERROR_NETWORK
                                    || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
                            ? Store.t(act, "Dikte butuh jaringan dan jaringan bermasalah. Periksa koneksi, atau ketik pesan.",
                                    "Dictation needs a network and the connection failed. Check the connection, or type instead.")
                            : Store.t(act, "Dikte gagal. Coba lagi, atau ketik pesan seperti biasa.",
                                    "Dictation failed. Try again, or type the message instead.");
                    Toast.makeText(act, msg, Toast.LENGTH_LONG).show();
                }
                stopDictate();
            }
            @Override public void onResults(Bundle results) {
                EditText t = dictateTarget == null ? null : dictateTarget.get();
                ArrayList<String> texts = results.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION);
                if (ownerAlive() && t != null && texts != null && !texts.isEmpty()
                        && !texts.get(0).trim().isEmpty()) {
                    String cur = t.getText().toString();
                    String add = texts.get(0).trim();
                    t.setText(cur.isEmpty() ? add : cur.trim() + " " + add);
                    t.setSelection(t.getText().length());
                    t.requestFocus();
                }
                stopDictate();
            }
            @Override public void onPartialResults(Bundle p) {}
            @Override public void onEvent(int type, Bundle p) {}
        });
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Store.en(act) ? "en-US" : "id-ID");
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
        try { recognizer.startListening(intent); }
        catch (Exception e) {
            if (ownerAlive()) Toast.makeText(act, Store.t(act,
                    "Dikte gagal dimulai. Coba lagi, atau ketik pesan seperti biasa.",
                    "Dictation could not start. Try again, or type the message instead."),
                    Toast.LENGTH_LONG).show();
            stopDictate();
        }
    }
    public static void stopDictate() {
        if (recognizer != null) {
            try { recognizer.destroy(); } catch (Exception ignored) {}
            recognizer = null;
        }
        dictateTarget = null;
    }

    private static void applyTtsLanguage(Activity act) {
        if (tts == null) return;
        int r = tts.setLanguage(Store.en(act) ? Locale.US : new Locale("id", "ID"));
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED)
            tts.setLanguage(Locale.US);
    }

    /** Bacakan teks; false bila TTS belum siap (pemanggil memberi tahu jujur). */
    public static boolean speak(Activity act, String text) {
        if (text == null || text.trim().isEmpty()) return false;
        bindLifecycle(act);
        if (tts == null) {
            ttsReady = false;
            pendingSpeak = text;
            tts = new TextToSpeech(act.getApplicationContext(), status -> {
                ttsReady = status == TextToSpeech.SUCCESS;
                String pending = pendingSpeak;
                pendingSpeak = null;
                if (!ownerAlive()) return; // layar sudah ditinggal: diam (A29)
                if (ttsReady && tts != null) {
                    applyTtsLanguage(act);
                    if (pending != null)
                        tts.speak(pending, TextToSpeech.QUEUE_FLUSH, null, "museku-tts");
                } else {
                    Toast.makeText(act, Store.t(act,
                            "Pembaca suara (TTS) tidak tersedia di perangkat ini.",
                            "Text-to-speech is not available on this device."),
                            Toast.LENGTH_LONG).show();
                }
            });
            return true; // sedang disiapkan, teks dibacakan saat siap
        }
        if (!ttsReady) { pendingSpeak = text; return false; }
        applyTtsLanguage(act); // bahasa mengikuti pengaturan saat ini (A29)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "museku-tts");
        return true;
    }
    public static void stopSpeak() {
        pendingSpeak = null;
        if (tts != null) try { tts.stop(); } catch (Exception ignored) {}
    }
    /** Hentikan dikte + TTS + bacaan tertunda (panggil di onStop/onDestroy). */
    public static void stopAll() {
        stopDictate();
        stopSpeak();
    }
    /** Lepas mesin TTS sepenuhnya. */
    public static void release() {
        stopAll();
        if (tts != null) {
            try { tts.shutdown(); } catch (Exception ignored) {}
            tts = null;
            ttsReady = false;
        }
    }
    public static boolean isSpeaking() {
        return tts != null && ttsReady && tts.isSpeaking();
    }
}
