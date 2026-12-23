/*
 * Copyright 2026 Milkeyyy
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package dev.milkeyyy.l3n;

import com.sedmelluq.discord.lavaplayer.filter.FloatPcmAudioFilter;

/**
 * Dynamic loudness normalization filter based on ITU-R BS.1770 K-weighting.
 * Measures momentary loudness (400ms time constant), applies smoothed gain toward the target LUFS,
 * and limits peaks to maxAmplitude.
 */
public class LoudnessNormalizationFilter implements FloatPcmAudioFilter {
    private static final double SILENCE_LUFS = -70.0;
    private static final double POWER_TAU_SECONDS = 0.4;
    private static final double ATTACK_SECONDS = 0.1;
    private static final double RELEASE_SECONDS = 0.5;
    private static final double LOUDNESS_GUARD_MARGIN_DB = 1.5;
    private static final double LIMITER_RELEASE_SECONDS = 0.1;

    // ITU-R BS.1770 K-weighting parameters (reproduce the standard 48kHz coefficients at 48kHz)
    private static final double SHELF_FREQUENCY = 1681.974450955533;
    private static final double SHELF_GAIN_DB = 3.999843853973347;
    private static final double SHELF_Q = 0.7071752369554196;
    private static final double HIGH_PASS_FREQUENCY = 38.13547087602444;
    private static final double HIGH_PASS_Q = 0.5003270373238773;

    private final FloatPcmAudioFilter downstream;
    private final int sampleRate;
    private final double targetLufs;
    private final double maxBoostDb;
    private final double maxCutDb;
    private final double maxAmplitude;
    private final double limiterReleaseAlpha;

    private final double shelfB0;
    private final double shelfB1;
    private final double shelfB2;
    private final double shelfA1;
    private final double shelfA2;
    private final double highPassB0;
    private final double highPassB1;
    private final double highPassB2;
    private final double highPassA1;
    private final double highPassA2;

    private final double[][] shelfState;
    private final double[][] highPassState;

    private double smoothedPower;
    private double currentGainDb;
    private double limiterGain;

    public LoudnessNormalizationFilter(
            FloatPcmAudioFilter downstream,
            int sampleRate,
            int channelCount,
            float targetLufs,
            float maxBoostDb,
            float maxCutDb,
            float maxAmplitude) {
        this.downstream = downstream;
        this.sampleRate = sampleRate;
        this.targetLufs = targetLufs;
        this.maxBoostDb = maxBoostDb;
        this.maxCutDb = maxCutDb;
        this.maxAmplitude = maxAmplitude;
        this.limiterReleaseAlpha = 1.0 - Math.exp(-1.0 / (sampleRate * LIMITER_RELEASE_SECONDS));

        double shelfK = Math.tan(Math.PI * SHELF_FREQUENCY / sampleRate);
        double shelfVh = Math.pow(10.0, SHELF_GAIN_DB / 20.0);
        double shelfVb = Math.pow(shelfVh, 0.4996667741545416);
        double shelfA0 = 1.0 + shelfK / SHELF_Q + shelfK * shelfK;
        this.shelfB0 = (shelfVh + shelfVb * shelfK / SHELF_Q + shelfK * shelfK) / shelfA0;
        this.shelfB1 = 2.0 * (shelfK * shelfK - shelfVh) / shelfA0;
        this.shelfB2 = (shelfVh - shelfVb * shelfK / SHELF_Q + shelfK * shelfK) / shelfA0;
        this.shelfA1 = 2.0 * (shelfK * shelfK - 1.0) / shelfA0;
        this.shelfA2 = (1.0 - shelfK / SHELF_Q + shelfK * shelfK) / shelfA0;

        double highPassK = Math.tan(Math.PI * HIGH_PASS_FREQUENCY / sampleRate);
        double highPassA0 = 1.0 + highPassK / HIGH_PASS_Q + highPassK * highPassK;
        this.highPassB0 = 1.0;
        this.highPassB1 = -2.0;
        this.highPassB2 = 1.0;
        this.highPassA1 = 2.0 * (highPassK * highPassK - 1.0) / highPassA0;
        this.highPassA2 = (1.0 - highPassK / HIGH_PASS_Q + highPassK * highPassK) / highPassA0;

        this.shelfState = new double[channelCount][2];
        this.highPassState = new double[channelCount][2];
        this.smoothedPower = 0.0;
        this.currentGainDb = 0.0;
        this.limiterGain = 1.0;
    }

    @Override
    public void process(float[][] input, int offset, int length) throws InterruptedException {
        if (length <= 0) {
            downstream.process(input, offset, length);
            return;
        }

        int channels = Math.min(input.length, shelfState.length);
        double frameSeconds = (double) length / sampleRate;

        // Measure K-weighted mean square power of this frame without altering the audio
        double framePower = 0.0;
        for (int channel = 0; channel < channels; channel++) {
            double[] shelf = shelfState[channel];
            double[] highPass = highPassState[channel];
            double sumSquares = 0.0;
            for (int i = offset; i < offset + length; i++) {
                double x = input[channel][i];

                double shelfY = shelfB0 * x + shelf[0];
                shelf[0] = shelfB1 * x - shelfA1 * shelfY + shelf[1];
                shelf[1] = shelfB2 * x - shelfA2 * shelfY;

                double highPassY = highPassB0 * shelfY + highPass[0];
                highPass[0] = highPassB1 * shelfY - highPassA1 * highPassY + highPass[1];
                highPass[1] = highPassB2 * shelfY - highPassA2 * highPassY;

                sumSquares += highPassY * highPassY;
            }
            framePower += sumSquares / length;
        }

        double frameLufs = framePower > 0.0
                ? -0.691 + 10.0 * Math.log10(framePower)
                : Double.NEGATIVE_INFINITY;
        boolean frameHasSignal = frameLufs > SILENCE_LUFS;
        double previousGainDb = currentGainDb;
        if (!frameHasSignal) {
            // Reinitialize on the next audible frame so decaying power cannot raise the gain during silence
            smoothedPower = 0.0;
        } else {
            boolean resumeAfterSilence = smoothedPower <= 0.0;
            if (resumeAfterSilence) {
                smoothedPower = framePower;
            } else {
                double powerAlpha = 1.0 - Math.exp(-frameSeconds / POWER_TAU_SECONDS);
                smoothedPower += (framePower - smoothedPower) * powerAlpha;
            }

            double measuredLufs = -0.691 + 10.0 * Math.log10(smoothedPower);
            double desiredGainDb = targetLufs - measuredLufs;
            desiredGainDb = Math.max(-maxCutDb, Math.min(maxBoostDb, desiredGainDb));
            if (resumeAfterSilence) {
                // Snap at the silence boundary so onsets are not boosted with stale gain
                currentGainDb = desiredGainDb;
                previousGainDb = currentGainDb;
            } else {
                double tau = desiredGainDb < currentGainDb ? ATTACK_SECONDS : RELEASE_SECONDS;
                double gainAlpha = 1.0 - Math.exp(-frameSeconds / tau);
                currentGainDb += (desiredGainDb - currentGainDb) * gainAlpha;
            }

            // Instant-attack guard so a sudden loud frame cannot stay over-boosted during the slow attack
            double guardGainDb = targetLufs + LOUDNESS_GUARD_MARGIN_DB - frameLufs;
            guardGainDb = Math.max(-maxCutDb, Math.min(maxBoostDb, guardGainDb));
            if (currentGainDb > guardGainDb) {
                currentGainDb = guardGainDb;
                previousGainDb = currentGainDb;
            }
        }

        double startGain = Math.pow(10.0, previousGainDb / 20.0);
        double endGain = Math.pow(10.0, currentGainDb / 20.0);
        double gainStep = (endGain - startGain) / length;
        double gain = startGain;
        for (int i = offset; i < offset + length; i++) {
            gain += gainStep;
            float framePeak = 0.0f;
            for (int channel = 0; channel < channels; channel++) {
                float[] samples = input[channel];
                float value = (float) (samples[i] * gain);
                samples[i] = value;
                framePeak = Math.max(framePeak, Math.abs(value));
            }
            if (framePeak > maxAmplitude) {
                limiterGain = Math.min(limiterGain, (double) maxAmplitude / framePeak);
            } else {
                limiterGain += (1.0 - limiterGain) * limiterReleaseAlpha;
            }
            if (limiterGain < 1.0) {
                float limiter = (float) limiterGain;
                for (int channel = 0; channel < channels; channel++) {
                    input[channel][i] *= limiter;
                }
            }
        }

        downstream.process(input, offset, length);
    }

    @Override
    public void seekPerformed(long requestedTime, long providedTime) {
        reset();
    }

    @Override
    public void flush() {
        reset();
    }

    @Override
    public void close() {
    }

    private void reset() {
        for (double[] state : shelfState) {
            state[0] = 0.0;
            state[1] = 0.0;
        }
        for (double[] state : highPassState) {
            state[0] = 0.0;
            state[1] = 0.0;
        }
        smoothedPower = 0.0;
        currentGainDb = 0.0;
        limiterGain = 1.0;
    }
}
