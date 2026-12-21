package android.speech.tts;
import android.content.Context;
import android.os.Bundle;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class TextToSpeech {
    public static final int SUCCESS = 0;
    public static TextToSpeech instance;
    public final List<String> synthesis = new ArrayList<>();
    public interface OnInitListener { void onInit(int status); }
    private final OnInitListener initialization;
    private UtteranceProgressListener events;
    private String pending;
    private File output;
    public TextToSpeech(Context context, OnInitListener listener) { initialization = listener; instance = this; }
    public void initialize() { initialization.onInit(SUCCESS); }
    public int setLanguage(Locale locale) { return SUCCESS; }
    public int setSpeechRate(float rate) { return SUCCESS; }
    public int setOnUtteranceProgressListener(UtteranceProgressListener listener) { events = listener; return SUCCESS; }
    public int synthesizeToFile(CharSequence text, Bundle opts, File file, String id) {
        if (pending != null) throw new AssertionError("Parallel local TTS work was started");
        pending = id;
        output = file;
        synthesis.add(text.toString());
        return SUCCESS;
    }
    public Runnable completion() {
        var listener = events;
        String id = pending;
        return () -> listener.onDone(id);
    }
    public void finishOne() { finishWith(500); }
    public void finishWith(int amplitude) {
        // 真实 PCM16 文件头，分别模拟空文件、连续静音和有声输出。
        try (java.io.FileOutputStream out=new java.io.FileOutputStream(output)) {
            if(amplitude>=0) {
                int bytes=16000*2*52;
                java.nio.ByteBuffer wav=java.nio.ByteBuffer.allocate(44+bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                wav.putInt(0x46464952).putInt(36+bytes).putInt(0x45564157).putInt(0x20746d66).putInt(16)
                    .putShort((short)1).putShort((short)1).putInt(16000).putInt(32000)
                    .putShort((short)2).putShort((short)16).putInt(0x61746164).putInt(bytes);
                for(int i=0;i<160;i++) wav.putShort((short)(i%2==0 ? amplitude : -amplitude));
                out.write(wav.array());
            }
        } catch(java.io.IOException e) {throw new AssertionError(e);}
        Runnable callback = completion();
        pending = null;
        callback.run();
    }
    public int stop() { pending = null; return SUCCESS; }
    public void shutdown() {}
}
