package dev.campuspocket.app;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

final class TrainingWave {
    private TrainingWave() {}

    // Other PCM formats are checked by the media decoder.
    private static final java.util.regex.Pattern ENGLISH_WORD =
            java.util.regex.Pattern.compile("[A-Za-z]+(?:['’][A-Za-z]+)*");

    static int wordCount(String text) {
        java.util.regex.Matcher words = ENGLISH_WORD.matcher(text);
        int count = 0;
        while (words.find()) count++;
        return count;
    }

    static boolean implausiblyShort(String text, int durationMs) {
        int words = wordCount(text);
        // 只拦截明显可疑的多词音频。允许单词和短语正常朗读。
        return words >= 5 && durationMs < words * 160L;
    }

    /** 多词音频却被读得过长（常见于系统 TTS 把 smartwatch 这类词按字母逐个读）。 */
    static boolean implausiblyLong(String text, int durationMs) {
        int words = wordCount(text);
        return words >= 2 && durationMs > words * 1500L + 3000L;
    }

    static boolean silent16Bit(File audio) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(audio, "r")) {
            if (file.length() < 12 || file.readInt() != 0x52494646) return false;
            file.skipBytes(4);
            if (file.readInt() != 0x57415645) return false;
            boolean pcm16 = false;
            while (file.getFilePointer() + 8 <= file.length()) {
                int chunk = file.readInt();
                long declared = Integer.toUnsignedLong(Integer.reverseBytes(file.readInt()));
                long start = file.getFilePointer();
                long size = Math.min(declared, file.length() - start);
                if (chunk == 0x666d7420 && size >= 16) {
                    int encoding = Short.toUnsignedInt(Short.reverseBytes(file.readShort()));
                    file.skipBytes(12);
                    pcm16 = encoding == 1 && Short.reverseBytes(file.readShort()) == 16;
                } else if (chunk == 0x64617461 && pcm16) {
                    return hasNoSignal(file, size);
                }
                file.seek(Math.min(file.length(), start + declared + (declared & 1)));
            }
            return false;
        }
    }

    /**
     * 按 WAV 文件头计算真实时长（毫秒）。部分机型 MediaPlayer.getDuration() 对合成 WAV 会返回
     * 异常大值（真机见过 89478480ms，实际约 10 秒），因此优先用文件头；非 WAV 或解析失败返回 -1。
     */
    static int wavDurationMs(File audio) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(audio, "r")) {
            if (file.length() < 44 || file.readInt() != 0x52494646) return -1;
            file.skipBytes(4);
            if (file.readInt() != 0x57415645) return -1;
            int channels = 0, sampleRate = 0, bits = 0;
            long dataSize = -1;
            while (file.getFilePointer() + 8 <= file.length()) {
                int chunk = file.readInt();
                long declared = Integer.toUnsignedLong(Integer.reverseBytes(file.readInt()));
                long start = file.getFilePointer();
                long size = Math.min(declared, file.length() - start);
                if (chunk == 0x666d7420 && size >= 16) {
                    int encoding = Short.toUnsignedInt(Short.reverseBytes(file.readShort()));
                    channels = Short.toUnsignedInt(Short.reverseBytes(file.readShort()));
                    sampleRate = Integer.reverseBytes(file.readInt());
                    file.skipBytes(6);
                    bits = Short.toUnsignedInt(Short.reverseBytes(file.readShort()));
                    if (encoding != 1) return -1;
                } else if (chunk == 0x64617461) {
                    dataSize = size;
                    break;
                }
                file.seek(Math.min(file.length(), start + declared + (declared & 1)));
            }
            if (channels <= 0 || sampleRate <= 0 || bits <= 0 || dataSize <= 0) return -1;
            long bytesPerSecond = (long) sampleRate * channels * ((bits + 7) / 8);
            if (bytesPerSecond <= 0) return -1;
            int ms = (int) Math.min(Integer.MAX_VALUE, Math.max(1L, dataSize * 1000L / bytesPerSecond));
            // 超过 10 分钟或短于 1 毫秒的头部数据不可信。
            return ms > 600000 ? -1 : ms;
        }
    }

    private static boolean hasNoSignal(RandomAccessFile file, long size) throws IOException {
        byte[] data = new byte[8192];
        long remaining = size & ~1L;
        while (remaining > 0) {
            int count = (int) Math.min(remaining, data.length);
            file.readFully(data, 0, count);
            for (int offset = 0; offset < count; offset += 2) {
                int sample = (short) ((data[offset] & 255) | data[offset + 1] << 8);
                if (Math.abs(sample) > 16) return false;
            }
            remaining -= count;
        }
        return true;
    }
}
