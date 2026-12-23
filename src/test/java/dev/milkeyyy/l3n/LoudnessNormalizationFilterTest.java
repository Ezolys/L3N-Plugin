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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sedmelluq.discord.lavaplayer.filter.FloatPcmAudioFilter;
import kotlinx.serialization.json.Json;
import org.junit.jupiter.api.Test;

class LoudnessNormalizationFilterTest {
    private static final int SAMPLE_RATE = 48000;
    private static final int CHANNELS = 2;
    private static final int FRAME_SIZE = 960; // 20ms at 48kHz

    private static final class Sink implements FloatPcmAudioFilter {
        double sumSquares;
        double lastPeak;
        long samples;

        @Override
        public void process(float[][] input, int offset, int length) {
            for (float[] channel : input) {
                for (int i = offset; i < offset + length; i++) {
                    double value = channel[i];
                    sumSquares += value * value;
                    lastPeak = Math.max(lastPeak, Math.abs(value));
                    samples++;
                }
            }
        }

        @Override
        public void seekPerformed(long requestedTime, long providedTime) {
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }

        double rms() {
            return Math.sqrt(sumSquares / samples);
        }
    }

    private static LoudnessNormalizationFilter createFilter(Sink sink) {
        return new LoudnessNormalizationFilter(sink, SAMPLE_RATE, CHANNELS, -14.0f, 14.0f, 10.0f, 0.95f);
    }

    private static void feedSine(LoudnessNormalizationFilter filter, double amplitude, double seconds) throws InterruptedException {
        int frames = (int) (seconds * SAMPLE_RATE / FRAME_SIZE);
        float[][] buffer = new float[CHANNELS][FRAME_SIZE];
        double phase = 0.0;
        for (int frame = 0; frame < frames; frame++) {
            for (int i = 0; i < FRAME_SIZE; i++) {
                float sample = (float) (Math.sin(phase) * amplitude);
                for (int channel = 0; channel < CHANNELS; channel++) {
                    buffer[channel][i] = sample;
                }
                phase += 2.0 * Math.PI * 1000.0 / SAMPLE_RATE;
            }
            filter.process(buffer, 0, FRAME_SIZE);
        }
    }

    @Test
    void boostsQuietSignalTowardTarget() throws InterruptedException {
        Sink sink = new Sink();
        LoudnessNormalizationFilter filter = createFilter(sink);
        feedSine(filter, 0.05, 4.0);
        double inputRms = 0.05 / Math.sqrt(2.0);
        assertTrue(sink.rms() > inputRms * 3.0, "expected loudness boost, rms=" + sink.rms());
        assertTrue(sink.lastPeak <= 0.95, "peak exceeded limiter: " + sink.lastPeak);
    }

    @Test
    void cutsLoudSignalTowardTarget() throws InterruptedException {
        Sink sink = new Sink();
        LoudnessNormalizationFilter filter = createFilter(sink);
        feedSine(filter, 0.9, 4.0);
        double inputRms = 0.9 / Math.sqrt(2.0);
        assertTrue(sink.rms() < inputRms * 0.5, "expected loudness cut, rms=" + sink.rms());
        assertTrue(sink.lastPeak <= 0.95, "peak exceeded limiter: " + sink.lastPeak);
    }

    @Test
    void limiterCapsBoostedTransientPeak() throws InterruptedException {
        Sink sink = new Sink();
        LoudnessNormalizationFilter filter = createFilter(sink);
        feedSine(filter, 0.02, 4.0);
        float[][] spike = new float[CHANNELS][FRAME_SIZE];
        for (int channel = 0; channel < CHANNELS; channel++) {
            spike[channel][0] = 0.9f;
        }
        filter.process(spike, 0, FRAME_SIZE);
        double peak = 0.0;
        for (float[] channel : spike) {
            for (float sample : channel) {
                peak = Math.max(peak, Math.abs(sample));
            }
        }
        assertTrue(peak <= 0.95 + 1e-4, "limiter did not cap peak: " + peak);
    }

    @Test
    void resumeAfterSilenceSnapsToTarget() throws InterruptedException {
        Sink sink = new Sink();
        LoudnessNormalizationFilter filter = createFilter(sink);
        feedSine(filter, 0.05, 4.0);
        feedSine(filter, 0.0, 1.0);
        sink.sumSquares = 0.0;
        sink.lastPeak = 0.0;
        sink.samples = 0;
        feedSine(filter, 0.9, 0.02);
        double inputRms = 0.9 / Math.sqrt(2.0);
        assertTrue(sink.rms() < inputRms * 0.5, "expected loud onset to be cut immediately, rms=" + sink.rms());
        assertTrue(sink.lastPeak < 0.5, "loud onset should not hit limiter, peak=" + sink.lastPeak);
    }

    @Test
    void quietIntroDoesNotOverboostLoudOnset() throws InterruptedException {
        Sink sink = new Sink();
        LoudnessNormalizationFilter filter = createFilter(sink);
        feedSine(filter, 0.03, 0.5);
        sink.sumSquares = 0.0;
        sink.lastPeak = 0.0;
        sink.samples = 0;
        feedSine(filter, 0.9, 0.02);
        assertTrue(sink.rms() < 0.3, "loud onset was over-boosted, rms=" + sink.rms());
        assertTrue(sink.lastPeak <= 0.95 + 1e-4, "peak exceeded limiter: " + sink.lastPeak);
    }

    @Test
    void extensionDisablesFilterForInvalidParameters() {
        LoudnessNormalizationFilterExtension extension = new LoudnessNormalizationFilterExtension();
        assertTrue(extension.isEnabled(Json.Default.parseToJsonElement("{}")));
        assertTrue(extension.isEnabled(Json.Default.parseToJsonElement("{\"maxBoostDb\": 100}")));
        assertFalse(extension.isEnabled(Json.Default.parseToJsonElement("{\"enabled\": false}")));
        assertFalse(extension.isEnabled(Json.Default.parseToJsonElement("{\"maxBoostDb\": -1}")));
        assertFalse(extension.isEnabled(Json.Default.parseToJsonElement("{\"limiterMaxAmplitude\": 0}")));
        assertFalse(extension.isEnabled(Json.Default.parseToJsonElement("{\"targetLufs\": \"abc\"}")));
        assertFalse(extension.isEnabled(Json.Default.parseToJsonElement("[]")));
    }
}
