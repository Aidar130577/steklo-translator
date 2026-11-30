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

/** Diagnostic only. Caller supplies a fresh user-consented projection from
 * a mediaProjection foreground service, RECORD_AUDIO permission, and one
 * explicitly selected app UID. Run off the UI thread. No PCM is retained.
 * Cancellation must be set on MediaProjection.Callback.onStop and user Stop.
 */
public final class PlaybackProbe {
    public record Result(long sampleCount, long activeSamples, double rms, int peak, boolean cancelled) {}
    private static final int RATE = 48000;
    private PlaybackProbe() {}

    public static Result run(Context context, MediaProjection projection, int targetUid, AtomicBoolean cancelled) {
        if (projection == null || cancelled == null || targetUid <= 0 || targetUid == Process.myUid())
            throw new IllegalArgumentException("Explicit external app UID and consent required");
        if (cancelled.get()) return new Result(0, 0, 0, 0, true);
        AudioPlaybackCaptureConfiguration config =
            new AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUid(targetUid)
                .build();
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) throw new IllegalStateException("Unsupported capture format: " + min);
        AudioFormat format = new AudioFormat.Builder().setSampleRate(RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build();
        AudioRecord record = null;
        short[] pcm = new short[1920]; // 20 ms stereo frame
        long count = 0, active = 0;
        double sumSquares = 0;
        int peak = 0;
        try {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                throw new SecurityException("RECORD_AUDIO permission is required");
            }
            record = new AudioRecord.Builder().setAudioFormat(format)
                .setBufferSizeInBytes(Math.max(min * 2, pcm.length * 4))
                .setAudioPlaybackCaptureConfig(config).build();
            if (record.getState() != AudioRecord.STATE_INITIALIZED)
                throw new IllegalStateException("AudioRecord initialization failed");
            if (cancelled.get()) return new Result(0, 0, 0, 0, true);
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                throw new IllegalStateException("AudioRecord did not start");
            long deadline = SystemClock.elapsedRealtime() + 30000;
            while (!cancelled.get() && SystemClock.elapsedRealtime() < deadline) {
                int n = record.read(pcm, 0, pcm.length, AudioRecord.READ_NON_BLOCKING);
                if (n < 0) throw new IllegalStateException("AudioRecord read error: " + n);
                if (n == 0) { SystemClock.sleep(10); continue; }
                for (int i = 0; i < n; i++) {
                    int a = Math.abs((int)pcm[i]);
                    peak = Math.max(peak, a);
                    if (a > 32) active++;
                    sumSquares += (double)a * a;
                }
                count += n;
                Arrays.fill(pcm, (short)0);
            }
            return new Result(count, active, count == 0 ? 0 : Math.sqrt(sumSquares / count) / 32768.0,
                peak, cancelled.get());
        } catch (SecurityException e) {
            throw new SecurityException("Playback capture permission unavailable", e);
        } finally {
            Arrays.fill(pcm, (short)0);
            if (record != null) {
                try { if (record.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) record.stop(); }
                catch (RuntimeException e) { android.util.Log.w("PlaybackProbe", "AudioRecord stop failed", e); }
                finally {
                    try { record.release(); }
                    catch (RuntimeException e) { android.util.Log.w("PlaybackProbe", "AudioRecord release failed", e); }
                }
            }
        }
    }
}
