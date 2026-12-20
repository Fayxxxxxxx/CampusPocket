package dev.campuspocket.app;

import android.content.Context;
import android.util.Log;

import com.k2fsa.sherpa.onnx.LibraryLoader;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig;

import java.io.*;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/** 仅处理 PlaybackCapture 生成的 16 kHz 单声道 PCM16。模型和输入均在本机。 */
final class OfflineEnglish {
    private static final int RATE = 16000;
    private static final String DIR = "zip-en/";
    private static final String TAG = "CPB-ASR";
    private static final String SAMPLE = "the library opens at nine in the morning please bring your student card";
    private static final String LONG_SAMPLE = "last friday the students planned a visit to the science museum they were going to take the bus at eight thirty but the driver called to say that the road was closed instead of waiting for another bus they walked to the station and caught the train at nine the tickets cost twelve dollars each students with a library card paid only half that price they returned to the university before dinner question one where did the students plan to go question two why did they change their plans question three how much did a student with a library card pay question four when did the students return to the university";
    private static final String[][] FILES = {
        {"encoder-epoch-99-avg-1.int8.onnx","3a6ac78a31cc2c60ca8c1e2e2f43c878fbbcaf051ada4900e0a42ef8ba53d375"},
        {"decoder-epoch-99-avg-1.onnx","1621a13eaa7f6fc52380f025ee2a6a05b56a87754ab5a0f4f580a3928f3467a2"},
        {"joiner-epoch-99-avg-1.int8.onnx","6b183b6ec656e4d3ca6b86d0aeca992dac14df80aae6b416d7c068d0ff2bd4d7"},
        {"tokens.txt","49e3c2646595fd907228b3c6787069658f67b17377c60aeb8619c4551b2316fb"}
    };

    private static boolean valid(File f,String expected) throws Exception {
        if (!f.isFile()) return false;
        MessageDigest hash=MessageDigest.getInstance("SHA-256");
        try (InputStream in=new BufferedInputStream(new FileInputStream(f))) {
            byte[] chunk=new byte[65536];
            for(int n;(n=in.read(chunk))!=-1;) hash.update(chunk,0,n);
        }
        StringBuilder s=new StringBuilder();
        for(byte b:hash.digest()) s.append(Integer.toHexString(256+(b&255)).substring(1));
        return expected.equals(s.toString());
    }

    private static OfflineRecognizer open(Context app,boolean multi) throws Exception {
        File root=new File(app.getNoBackupFilesDir(),"zip-en-20230626");
        if(!root.isDirectory() && !root.mkdirs()) throw new IOException("无法创建本地模型目录，请检查手机剩余空间。");
        String[] paths=new String[FILES.length];
        for(int i=0;i<paths.length;i++) {
            String name=FILES[i][0], expected=FILES[i][1];
            File target=new File(root,name);
            if(!valid(target,expected)) {
                File part=new File(root,name+".part");
                try {
                    try(InputStream in=app.getAssets().open(DIR+name); OutputStream out=new FileOutputStream(part)) {
                        byte[] buf=new byte[65536];
                        for(int n;(n=in.read(buf))!=-1;) out.write(buf,0,n);
                    }
                    if(!valid(part,expected) || !part.renameTo(target))
                        throw new IOException("离线模型校验失败，请重新安装完整安装包。");
                } finally { if(part.exists()) part.delete(); }
            }
            paths[i]=target.getAbsolutePath();
        }
        LibraryLoader.setAutoLoadEnabled(false);
        System.loadLibrary("sherpa-onnx-jni");
        OfflineTransducerModelConfig net=OfflineTransducerModelConfig.builder()
            .setEncoder(paths[0]).setDecoder(paths[1]).setJoiner(paths[2]).build();
        OfflineModelConfig model=OfflineModelConfig.builder().setTransducer(net).setTokens(paths[3])
            .setNumThreads(Math.min(3,Runtime.getRuntime().availableProcessors())).setModelType("zipformer").build();
        return new OfflineRecognizer(OfflineRecognizerConfig.builder().setOfflineModelConfig(model)
                .setDecodingMethod(multi?"modified_beam_search":"greedy_search")
                .setMaxActivePaths(4).build());
    }

    // 在末段选择 120 毫秒内最安静的位置。下一段从同一采样点读起，不丢音频。
    static int split(float[] data,int size) {
        int span=RATE*12/100;
        if(size<RATE*15) return size;
        double best=Double.MAX_VALUE;
        int point=size;
        for(int i=size-span;i>=RATE*14;i-=RATE/50) {
            double sum=0;
            for(int k=i;k<i+span;k+=4) sum+=data[k]*data[k];
            if(sum<best) {best=sum;point=i+span/2;}
        }
        return point;
    }

    static synchronized String recognize(Context app,File wav,BooleanSupplier cancelled) throws Exception {
        long start=android.os.SystemClock.elapsedRealtime();
        try(RandomAccessFile input=new RandomAccessFile(wav,"r")) {
            byte[] header=new byte[44];
            input.readFully(header);
            java.nio.ByteBuffer h=java.nio.ByteBuffer.wrap(header).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            if(h.getInt(0)!=0x46464952 || h.getInt(8)!=0x45564157 || h.getShort(20)!=1
                || h.getShort(22)!=1 || h.getInt(24)!=RATE || h.getShort(34)!=16
                || h.getInt(36)!=0x61746164 || h.getInt(40)!=input.length()-44 || input.length()<=44 || input.length()%2!=0)
                throw new IOException("本地转写需要完整的 16 kHz 单声道录音。");
            if(cancelled.getAsBoolean()) throw new InterruptedIOException("已停止识别。");
            OfflineRecognizer recognizer=open(app,input.length()-44>=10L*RATE*2);
            try {
                int samples=(int)((input.length()-44)/2);
                byte[] bytes=new byte[RATE*20*2];
                StringBuilder text=new StringBuilder();
                int chunks=0;
                for(int at=0;at<samples;) {
                    if(cancelled.getAsBoolean()) throw new InterruptedIOException("已停止识别。");
                    int n=Math.min(samples-at,bytes.length/2);
                    input.seek(44L+2L*at);
                    input.readFully(bytes,0,n*2);
                    float[] pcm=new float[n];
                    for(int i=0;i<n;i++) pcm[i]=((bytes[2*i]&255)+(bytes[2*i+1]<<8))/32768f;
                    int end=at+n==samples?n:split(pcm,n);
                    if(end<n) pcm=java.util.Arrays.copyOf(pcm,end);
                    at+=end;
                    float peak=0;
                    for(float sample:pcm) peak=Math.max(peak,Math.abs(sample));
                    if(peak<0.001f || end<RATE/10) continue;
                    OfflineStream stream=recognizer.createStream();
                    try {
                        stream.acceptWaveform(pcm,RATE);
                        recognizer.decode(stream);
                        String part=recognizer.getResult(stream).getText().trim();
                        if(!part.isEmpty()) {
                            if(text.length()!=0) text.append(' ');
                            text.append(part);
                        }
                        chunks++;
                    } finally { stream.release(); }
                }
                if(text.length()==0) throw new IOException("离线识别未听清英文，请检查播放音量或录音。");
                Log.i(TAG,"offline seconds="+samples/RATE+" segments="+chunks+" chars="+text.length()
                        +" ms="+(android.os.SystemClock.elapsedRealtime()-start));
                return text.toString().toLowerCase(Locale.US);
            } finally { recognizer.release(); }
        } catch(LinkageError e) {
            throw new IOException("手机不支持当前离线识别库，未上传音频。",e);
        }
    }

    // 内置样本走与听力完全相同的解码路径，不打开麦克风或联网。
    // 词级编辑距离同时统计插入、删除和替换，不能只看目标词是否出现。
    static int errors(String reference,String actual) {
        String[] target=reference.split(" ");
        int[] row=new int[target.length+1];
        for(int i=0;i<row.length;i++) row[i]=i;
        for(String word:actual.trim().isEmpty()?new String[0]:actual.trim().split("\\s+")) {
            int prev=row[0]++;
            for(int i=1;i<row.length;i++) {
                int old=row[i];
                row[i]=Math.min(Math.min(row[i]+1,row[i-1]+1),prev+(target[i-1].equals(word)?0:1));
                prev=old;
            }
        }
        return row[target.length];
    }

    static String check(Context app,boolean extended) throws Exception {
        File wav=File.createTempFile("offline-test",".wav",app.getCacheDir());
        try {
            try(RandomAccessFile out=new RandomAccessFile(wav,"rw");
                InputStream in=app.getAssets().open(DIR+(extended?"long.pcm":"sample.pcm"))) {
                out.seek(44);
                byte[] b=new byte[8192];
                for(int n;(n=in.read(b))!=-1;) out.write(b,0,n);
                out.write(new byte[RATE]);
                PlaybackCapture.header(out,(int)(out.length()-44),RATE);
            }
            String text=recognize(app,wav,()->Thread.currentThread().isInterrupted());
            String reference=extended?LONG_SAMPLE:SAMPLE;
            int count=reference.split(" ").length;
            int mistakes=errors(reference,text);
            String result=String.format(Locale.US,"词错误率 %.1f%%（%d 处 / %d 词）",100.0*mistakes/count,mistakes,count);
            Log.i(TAG,"selfTest "+result+" question4="+text.contains("question four"));
            return "本机识别完成 · "+result+"\n"+text;
        } finally { wav.delete(); }
    }
}
