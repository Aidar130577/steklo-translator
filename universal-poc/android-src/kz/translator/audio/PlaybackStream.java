package kz.translator.audio;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.os.Process;
import android.os.SystemClock;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import kz.translator.core.PlaybackSegments;

public final class PlaybackStream {
    private PlaybackStream() {}

    public static void run(Context context, MediaProjection projection, int uid,
                           AtomicBoolean cancelled, Consumer<float[]> consumer) {
        if (uid <= 0 || uid == Process.myUid()) throw new IllegalArgumentException("Invalid source UID");
        int rate = 48000;
        AudioFormat format = new AudioFormat.Builder().setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build();
        AudioPlaybackCaptureConfiguration capture = new AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUid(uid).build();
        int minimum = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (minimum <= 0) throw new IllegalStateException("Unsupported playback format");
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw new SecurityException("Playback capture needs RECORD_AUDIO");
        }
        short[] buffer = new short[1920];
        PlaybackSegments segments = new PlaybackSegments();
        AudioRecord record = null;
        try {
            record = new AudioRecord.Builder().setAudioFormat(format)
                    .setBufferSizeInBytes(Math.max(minimum * 2, buffer.length * 4))
                    .setAudioPlaybackCaptureConfig(capture).build();
            if (record.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("Audio unavailable");
            if (cancelled.get()) return;
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException("Capture unavailable");
            while (!cancelled.get()) {
                int count = record.read(buffer, 0, buffer.length, AudioRecord.READ_NON_BLOCKING);
                if (count < 0) throw new IllegalStateException("Playback read failed");
                if (count == 0) SystemClock.sleep(10);
                else segments.accept(buffer, count, consumer);
            }
        } catch (SecurityException e) {
            throw new SecurityException("Playback capture permission unavailable", e);
        } finally {
            segments.clear();
            Arrays.fill(buffer, (short) 0);
            if (record != null) {
                try {
                    if (record.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) record.stop();
                } finally {
                    record.release();
                }
            }
        }
    }
}
