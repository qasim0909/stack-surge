package com.stacksurge.game;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Build;

/**
 * Low-latency procedural polyphonic synthesizer for tactile arcade audio.
 * Runs a lightweight mixer loop with zero heap allocations on the audio thread.
 */
public final class SoundSynth {
    private static final int SAMPLE_RATE = 44100;
    private static final int MIX_CHUNK = 512;
    private static final int MAX_VOICES = 14;

    // C-major pentatonic scale across ~3 octaves (warm, joyful, addictive)
    private static final float[] PENTATONIC_HZ = {
        261.63f, 293.66f, 329.63f, 392.00f, 440.00f,
        523.25f, 587.33f, 659.25f, 783.99f, 880.00f,
        1046.50f, 1174.66f, 1318.51f, 1567.98f, 1760.00f, 2093.00f
    };

    private static final class Voice {
        volatile boolean active;
        int type; // 0 = chime, 1 = thock, 2 = slice, 3 = click
        double phase;
        double phase2;
        double phase3;
        float freq;
        float endFreq;
        float volume;
        int samplePos;
        int durationSamples;
        int delaySamples;
        float decayRate;
        int noiseSeed;
    }

    private final Voice[] voices = new Voice[MAX_VOICES];
    private final Object lock = new Object();
    private volatile boolean enabled = true;
    private volatile boolean running = false;
    private Thread audioThread;
    private AudioTrack audioTrack;

    public SoundSynth() {
        for (int i = 0; i < MAX_VOICES; i++) {
            voices[i] = new Voice();
        }
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public synchronized void start() {
        if (running) return;
        running = true;
        audioThread = new Thread(this::runAudioLoop, "StackSurgeAudio");
        audioThread.setPriority(Thread.MAX_PRIORITY);
        audioThread.start();
    }

    public synchronized void stop() {
        running = false;
        if (audioThread != null) {
            try {
                audioThread.join(250);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            audioThread = null;
        }
        releaseTrack();
    }

    private void releaseTrack() {
        AudioTrack track = audioTrack;
        audioTrack = null;
        if (track != null) {
            try {
                if (track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause();
                    track.flush();
                    track.stop();
                }
            } catch (Throwable ignored) {
            }
            try {
                track.release();
            } catch (Throwable ignored) {
            }
        }
    }

    private void runAudioLoop() {
        try {
            int minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            );
            if (minBuf <= 0) {
                running = false;
                return;
            }
            int bufferBytes = Math.max(minBuf, MIX_CHUNK * 4);

            AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
            AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build();

            AudioTrack.Builder builder = new AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY);
            }

            AudioTrack track = builder.build();
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                track.release();
                running = false;
                return;
            }
            audioTrack = track;
            track.play();

            short[] pcm = new short[MIX_CHUNK];
            final double twoPiOverRate = (2.0 * Math.PI) / SAMPLE_RATE;

            while (running) {
                boolean anyActive = false;
                for (int i = 0; i < MIX_CHUNK; i++) {
                    pcm[i] = 0;
                }

                synchronized (lock) {
                    for (int v = 0; v < MAX_VOICES; v++) {
                        Voice voice = voices[v];
                        if (!voice.active) continue;
                        anyActive = true;

                        for (int i = 0; i < MIX_CHUNK; i++) {
                            if (voice.delaySamples > 0) {
                                voice.delaySamples--;
                                continue;
                            }
                            if (voice.samplePos >= voice.durationSamples) {
                                voice.active = false;
                                break;
                            }

                            float t = (float) voice.samplePos / (float) voice.durationSamples;
                            float attack = (voice.samplePos < 180) ? (voice.samplePos / 180f) : 1f;
                            float env = attack * (float) Math.exp(-voice.decayRate * t) * (1f - t * t);

                            float curFreq = voice.freq + (voice.endFreq - voice.freq) * t;
                            double inc = curFreq * twoPiOverRate;
                            float sample;

                            if (voice.type == 0) {
                                // Warm marimba / bell chime
                                voice.phase += inc;
                                voice.phase2 += inc * 2.0;
                                voice.phase3 += inc * 3.0;
                                double s1 = Math.sin(voice.phase);
                                double s2 = Math.sin(voice.phase2) * 0.28 * Math.exp(-4.0 * t);
                                double s3 = Math.sin(voice.phase3) * 0.11 * Math.exp(-8.0 * t);
                                sample = (float) ((s1 + s2 + s3) * env * voice.volume);
                            } else if (voice.type == 1) {
                                // Soft wooden block thock
                                voice.phase += inc;
                                voice.phase2 += inc * 2.4;
                                double body = Math.sin(voice.phase) * 0.85
                                    + Math.sin(voice.phase2) * 0.25 * Math.exp(-10.0 * t);
                                sample = (float) (body * env * voice.volume);
                            } else if (voice.type == 2) {
                                // Subtle slice snap (filtered noise + pitch drop)
                                voice.phase += inc;
                                voice.noiseSeed = voice.noiseSeed * 1664525 + 1013904223;
                                float noise = ((voice.noiseSeed >> 16) & 0xFFFF) / 32768f - 1f;
                                sample = (float) ((Math.sin(voice.phase) * 0.55 + noise * 0.35 * Math.exp(-9.0 * t)) * env * voice.volume);
                            } else {
                                // Crisp UI click
                                voice.phase += inc;
                                sample = (float) (Math.sin(voice.phase) * env * voice.volume);
                            }

                            int mixed = pcm[i] + (int) (sample * 16000f);
                            if (mixed > 32767) mixed = 32767;
                            else if (mixed < -32768) mixed = -32768;
                            pcm[i] = (short) mixed;
                            voice.samplePos++;
                        }
                    }
                }

                if (!anyActive) {
                    // Still feed brief silence so AudioTrack stays warm and low-latency
                    int written = track.write(pcm, 0, MIX_CHUNK);
                    if (written < 0) break;
                } else {
                    int written = track.write(pcm, 0, MIX_CHUNK);
                    if (written < 0) break;
                }
            }
        } catch (Throwable ignored) {
            // Gracefully disable audio if device hardware rejects stream
        } finally {
            releaseTrack();
        }
    }

    private void spawnVoice(int type, float freq, float endFreq, float volume, int durationMs, int delayMs, float decayRate) {
        if (!enabled || !running) return;
        synchronized (lock) {
            Voice target = null;
            int oldestPos = -1;
            for (int i = 0; i < MAX_VOICES; i++) {
                if (!voices[i].active) {
                    target = voices[i];
                    break;
                }
                if (voices[i].samplePos > oldestPos) {
                    oldestPos = voices[i].samplePos;
                    target = voices[i];
                }
            }
            if (target == null) return;
            target.type = type;
            target.freq = freq;
            target.endFreq = endFreq;
            target.volume = volume;
            target.phase = 0;
            target.phase2 = 0;
            target.phase3 = 0;
            target.samplePos = 0;
            target.durationSamples = Math.max(200, (durationMs * SAMPLE_RATE) / 1000);
            target.delaySamples = Math.max(0, (delayMs * SAMPLE_RATE) / 1000);
            target.decayRate = decayRate;
            target.noiseSeed = (int) (System.nanoTime() ^ 0x5DEECE66DL);
            target.active = true;
        }
    }

    public void playPlace(int layer) {
        float pitch = 195f + (layer % 8) * 14f;
        spawnVoice(1, pitch, pitch * 0.72f, 0.55f, 110, 0, 6.5f);
    }

    public void playSlice() {
        spawnVoice(2, 340f, 150f, 0.30f, 95, 8, 7.5f);
    }

    public void playPerfect(int streak) {
        int idx = Math.max(0, Math.min(streak - 1, PENTATONIC_HZ.length - 1));
        float root = PENTATONIC_HZ[idx];
        spawnVoice(0, root, root, 0.62f, 390, 0, 4.2f);
        if (streak >= 5) {
            // Shimmering fifth harmony during Fever streak
            float fifth = Math.min(root * 1.4983f, 2600f);
            spawnVoice(0, fifth, fifth, 0.34f, 440, 28, 3.8f);
        }
    }

    public void playExpand() {
        // Celebratory upward major-9th bell arpeggio
        spawnVoice(0, 523.25f, 523.25f, 0.48f, 340, 0, 3.8f);
        spawnVoice(0, 659.25f, 659.25f, 0.48f, 360, 55, 3.8f);
        spawnVoice(0, 783.99f, 783.99f, 0.50f, 400, 110, 3.6f);
        spawnVoice(0, 1174.66f, 1174.66f, 0.44f, 480, 165, 3.4f);
    }

    public void playMilestone() {
        spawnVoice(0, 783.99f, 783.99f, 0.40f, 340, 45, 3.9f);
        spawnVoice(0, 1046.50f, 1046.50f, 0.42f, 420, 105, 3.5f);
    }

    public void playGameOver() {
        spawnVoice(0, 329.63f, 322.0f, 0.48f, 340, 0, 3.5f);
        spawnVoice(0, 261.63f, 255.0f, 0.46f, 380, 110, 3.3f);
        spawnVoice(0, 220.00f, 212.0f, 0.50f, 520, 220, 3.0f);
    }

    public void playClick() {
        spawnVoice(3, 680f, 520f, 0.32f, 38, 0, 9.0f);
    }
}
