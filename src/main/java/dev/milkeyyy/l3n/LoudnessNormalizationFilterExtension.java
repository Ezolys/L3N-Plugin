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
import com.sedmelluq.discord.lavaplayer.format.AudioDataFormat;
import dev.arbjerg.lavalink.api.AudioFilterExtension;
import kotlinx.serialization.json.JsonElement;
import kotlinx.serialization.json.JsonObject;
import kotlinx.serialization.json.JsonPrimitive;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class LoudnessNormalizationFilterExtension implements AudioFilterExtension {
    private static final Logger LOG = LoggerFactory.getLogger(LoudnessNormalizationFilterExtension.class);

    private static final float DEFAULT_TARGET_LUFS = -14.0f;
    private static final float DEFAULT_MAX_BOOST_DB = 14.0f;
    private static final float DEFAULT_MAX_CUT_DB = 10.0f;
    private static final float DEFAULT_LIMITER_MAX_AMPLITUDE = 0.95f;
    private static final float MAX_GAIN_DB = 40.0f;
    private static final float MIN_TARGET_LUFS = -70.0f;
    private static final float MAX_TARGET_LUFS = 0.0f;

    public LoudnessNormalizationFilterExtension() {
        LOG.info("Loaded audio filter: loudnessNormalization");
    }

    @NotNull
    @Override
    public String getName() {
        return "loudnessNormalization";
    }

    @Nullable
    @Override
    public FloatPcmAudioFilter build(@NotNull JsonElement data, @Nullable AudioDataFormat format, @Nullable FloatPcmAudioFilter output) {
        if (format == null || output == null || !(data instanceof JsonObject object) || isExplicitlyDisabled(object)) {
            return null;
        }

        Parameters parameters = parseParameters(object);
        if (parameters == null) {
            LOG.warn("Invalid loudnessNormalization parameters, filter disabled: {}", object);
            return null;
        }

        return new LoudnessNormalizationFilter(
                output,
                format.sampleRate,
                format.channelCount,
                parameters.targetLufs(),
                parameters.maxBoostDb(),
                parameters.maxCutDb(),
                parameters.limiterMaxAmplitude());
    }

    @Override
    public boolean isEnabled(@NotNull JsonElement data) {
        if (!(data instanceof JsonObject object)) {
            return false;
        }
        return !isExplicitlyDisabled(object) && parseParameters(object) != null;
    }

    private static boolean isExplicitlyDisabled(JsonObject object) {
        JsonElement enabled = object.get("enabled");
        return enabled instanceof JsonPrimitive
                && "false".equalsIgnoreCase(((JsonPrimitive) enabled).getContent());
    }

    @Nullable
    private static Parameters parseParameters(JsonObject object) {
        float targetLufs = parseFloat(object, "targetLufs", DEFAULT_TARGET_LUFS);
        float maxBoostDb = parseFloat(object, "maxBoostDb", DEFAULT_MAX_BOOST_DB);
        float maxCutDb = parseFloat(object, "maxCutDb", DEFAULT_MAX_CUT_DB);
        float limiterMaxAmplitude = parseFloat(object, "limiterMaxAmplitude", DEFAULT_LIMITER_MAX_AMPLITUDE);

        if (!Float.isFinite(targetLufs) || !Float.isFinite(maxBoostDb) || !Float.isFinite(maxCutDb) || !Float.isFinite(limiterMaxAmplitude)) {
            return null;
        }
        if (maxBoostDb < 0.0f || maxCutDb < 0.0f || limiterMaxAmplitude <= 0.0f) {
            return null;
        }

        targetLufs = Math.max(MIN_TARGET_LUFS, Math.min(MAX_TARGET_LUFS, targetLufs));
        maxBoostDb = Math.min(MAX_GAIN_DB, maxBoostDb);
        maxCutDb = Math.min(MAX_GAIN_DB, maxCutDb);
        limiterMaxAmplitude = Math.min(1.0f, limiterMaxAmplitude);

        return new Parameters(targetLufs, maxBoostDb, maxCutDb, limiterMaxAmplitude);
    }

    private record Parameters(float targetLufs, float maxBoostDb, float maxCutDb, float limiterMaxAmplitude) {
    }

    private static float parseFloat(JsonObject object, String key, float defaultValue) {
        JsonElement element = object.get(key);
        if (element == null) {
            return defaultValue;
        }
        if (!(element instanceof JsonPrimitive)) {
            return Float.NaN;
        }
        try {
            return Float.parseFloat(((JsonPrimitive) element).getContent());
        } catch (NumberFormatException e) {
            return Float.NaN;
        }
    }
}
