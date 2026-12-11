package com.punes.videotranslator;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;

/** Compresses 16-bit mono PCM to an Ogg Opus file (about 1/10 the size of WAV), using the phone's encoder. */
final class Opus {
    private Opus() {}

    static File cacheDir;
    static volatile boolean broken; // set if this device cannot encode Opus; then WAV is used

    static byte[] encode(byte[] pcm, int rate) throws Exception {
        MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, rate, 1);
        f.setInteger(MediaFormat.KEY_BIT_RATE, 24000);
        MediaCodec c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS);
        File out = File.createTempFile("seg", ".ogg", cacheDir);
        MediaMuxer mux = null;
        try {
            c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            c.start();
            mux = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int track = -1, inPos = 0;
            boolean inDone = false, started = false;
            long deadline = System.currentTimeMillis() + 3000;
            while (true) {
                if (!inDone) {
                    int ii = c.dequeueInputBuffer(5000);
                    if (ii >= 0) {
                        ByteBuffer b = c.getInputBuffer(ii);
                        b.clear();
                        int len = Math.min(b.remaining(), pcm.length - inPos);
                        len -= len % 2;
                        b.put(pcm, inPos, len);
                        long pts = (inPos / 2) * 1000000L / rate;
                        inPos += len;
                        boolean last = inPos >= pcm.length;
                        c.queueInputBuffer(ii, 0, len, pts, last ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                        if (last) inDone = true;
                    }
                }
                int oi = c.dequeueOutputBuffer(info, 5000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = mux.addTrack(c.getOutputFormat());
                    mux.start();
                    started = true;
                } else if (oi >= 0) {
                    ByteBuffer ob = c.getOutputBuffer(oi);
                    boolean config = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                    if (!config && info.size > 0 && started) {
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        mux.writeSampleData(track, ob, info);
                    }
                    c.releaseOutputBuffer(oi, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
                if (System.currentTimeMillis() > deadline) throw new Exception("opus timeout");
            }
            c.stop();
            mux.stop();
        } finally {
            c.release();
            if (mux != null) try { mux.release(); } catch (Exception ignored) {}
        }
        byte[] data = new byte[(int) out.length()];
        try (FileInputStream in = new FileInputStream(out)) {
            int off = 0, n;
            while (off < data.length && (n = in.read(data, off, data.length - off)) > 0) off += n;
        }
        out.delete();
        return data;
    }
}
