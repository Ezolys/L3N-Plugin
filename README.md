# L3N-Plugin

Loudness normalization (L3N) plugin for Lavalink v4.

Provides the `loudnessNormalization` audio filter, which measures K-weighted momentary loudness (ITU-R BS.1770) and dynamically adjusts gain toward a target LUFS, with a peak limiter to prevent clipping.

## Usage

Add the plugin to `application.yml`:

```yaml
lavalink:
  plugins:
    - dependency: "com.github.Ezolys:L3N-Plugin:<commit>"
      repository: "https://jitpack.io"
```

Set the filter from the player's `filters` payload (Lavalink WebSocket `filters` op):

```json
{
  "filters": {
    "pluginFilters": {
      "loudnessNormalization": {
        "targetLufs": -14,
        "maxBoostDb": 14,
        "maxCutDb": 10,
        "limiterMaxAmplitude": 0.95
      }
    }
  }
}
```

All parameters are optional; the values above are the defaults. `targetLufs` is clamped to -70..0, `maxBoostDb` / `maxCutDb` to 0..40, and `limiterMaxAmplitude` to (0, 1]. Non-finite values, negative `maxBoostDb` / `maxCutDb`, or non-positive `limiterMaxAmplitude` disable the filter; `"enabled": false` also disables it.

## Behavior

- K-weighting (high-shelf + high-pass biquad) computed for the audio format's sample rate
- Momentary loudness smoothed with a 400ms time constant
- Gain smoothed with a 100ms attack (gain reduction) and 500ms release (gain increase); a per-frame guard immediately reduces gain when a frame would exceed the target by more than 1.5 dB
- Signals below -70 LUFS hold the current gain; when audio resumes after silence, gain snaps to the measured target so onsets are not boosted with stale gain
- Peak limiter caps output at `limiterMaxAmplitude` with instant attack and 100ms release
- Loudness sums all channels with equal weight (intended for Lavalink's stereo/mono output)

## License

[Apache License 2.0](LICENSE)
