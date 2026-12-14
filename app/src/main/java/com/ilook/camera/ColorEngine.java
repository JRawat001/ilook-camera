package com.ilook.camera;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Turns a flat phone photo into an iPhone-style one. Plain Java, works on an array of ARGB pixels.
 *
 * Per pixel, in order:
 *  1. Brightness curve on luma (punchy mid-tone contrast, open shadows, soft highlights, deep blacks).
 *  2. Warmth.
 *  3. Colour: vibrance + saturation, richer skies and greens, noise-safe in dark areas, neutrals stay neutral.
 *  4. Skin tones: detected by colour (hue, saturation, brightness), then pulled towards a healthy peach hue,
 *     kept from getting too orange/red, and given a small glow. Skin gets only a small share of the colour boost.
 */
final class ColorEngine {
    private ColorEngine() {}

    /** Hue (degrees) at the centre of the skin-colour detector. Covers light to dark skin. */
    private static final float SKIN_CENTER = 22f;

    /** Processes the pixels in place, using every CPU core. */
    static void process(int[] px, int w, int h, Style st) throws Exception {
        if (st.identity) return;
        final float[] tone = toneLut(st);
        int n = Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors()));
        ExecutorService ex = Executors.newFixedThreadPool(n);
        try {
            List<Future<?>> jobs = new ArrayList<>();
            int chunk = Math.max(1, (h + n * 4 - 1) / (n * 4));
            for (int y0 = 0; y0 < h; y0 += chunk) {
                final int a = y0, b = Math.min(h, y0 + chunk);
                jobs.add(ex.submit(() -> rows(px, w, a, b, st, tone)));
            }
            for (Future<?> f : jobs) f.get();
        } finally {
            ex.shutdown();
        }
    }

    /** Brightness curve as a 1024-entry table: input luma 0..1 -> output luma 0..1. */
    static float[] toneLut(Style st) {
        float[] t = new float[1024];
        float g = 1f / (1f + 1.5f * st.exposure);
        for (int i = 0; i < 1024; i++) {
            float y = i / 1023f;
            y = (float) Math.pow(y, g);                                  // brighter mid-tones, ends stay put
            float sc = y * y * (3f - 2f * y);
            y += st.contrast * (sc - y);                                 // S-curve contrast
            y += st.shadowLift * 1.5f * y * (1f - y) * (1f - y);         // open up dark mid-tones
            y -= st.highlightRoll * 0.8f * y * y * (1f - y);             // soften bright mid-tones
            t[i] = clamp01(y);
        }
        return t;
    }

    private static void rows(int[] px, int w, int y0, int y1, Style st, float[] tone) {
        final float gainR = 1f + 0.06f * st.warmth, gainB = 1f - 0.08f * st.warmth;
        final float inv = 1f / 255f;

        for (int y = y0; y < y1; y++) {
            int i = y * w;
            for (int x = 0; x < w; x++, i++) {
                int c = px[i];
                float r = ((c >> 16) & 255) * inv, g = ((c >> 8) & 255) * inv, b = (c & 255) * inv;

                // 1) Brightness curve on luma; colours follow so the hue is kept.
                float l = 0.2126f * r + 0.7152f * g + 0.0722f * b;
                if (l > 0.004f) {
                    float k = tone[(int) (l * 1023f + 0.5f)] / l;
                    if (k > 3f) k = 3f;
                    r = clamp01(r * k);
                    g = clamp01(g * k);
                    b = clamp01(b * k);
                }

                // 2) Warmth.
                r = clamp01(r * gainR);
                b = clamp01(b * gainB);

                // 3) To hue / saturation / value.
                float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
                float d = max - min;
                float v = max, s = max > 0f ? d / max : 0f, hue = 0f;
                if (d > 1e-5f) {
                    if (max == r) hue = 60f * ((g - b) / d);
                    else if (max == g) hue = 60f * ((b - r) / d + 2f);
                    else hue = 60f * ((r - g) / d + 4f);
                    if (hue < 0f) hue += 360f;
                }

                // How much is this pixel skin / sky / grass? (0..1, smooth edges)
                float dh = Math.abs(hue - SKIN_CENTER);
                if (dh > 180f) dh = 360f - dh;
                float skin = (1f - smooth(16f, 40f, dh))
                        * smooth(0.08f, 0.20f, s) * (1f - smooth(0.66f, 0.86f, s))
                        * smooth(0.14f, 0.30f, v);
                float sky = smooth(185f, 205f, hue) * (1f - smooth(245f, 265f, hue));
                float grass = smooth(65f, 90f, hue) * (1f - smooth(150f, 175f, hue));
                float dark = smooth(0.04f, 0.20f, v);       // fade colour boosts in the dark (noise)
                float notGrey = smooth(0.02f, 0.12f, s);    // greys and whites stay neutral

                // 4) Skin: hue towards the healthy target, saturation capped, small glow.
                if (skin > 0.001f) {
                    float diff = st.skinTarget - hue;
                    if (diff > 180f) diff -= 360f;
                    else if (diff < -180f) diff += 360f;
                    hue += skin * st.skinPull * diff;
                    if (s > st.skinSatCap) s -= skin * 0.65f * (s - st.skinSatCap);
                    v += skin * st.skinGlow * 4f * v * (1f - v);
                }

                // 5) Colour: vibrance + saturation (skin gets only a quarter of it), then sky/grass richness.
                float mult = 1f + st.saturation + st.vibrance * (1f - s);
                mult = 1f + (mult - 1f) * (1f - 0.75f * skin);
                mult = 1f + (mult - 1f) * dark * notGrey;
                mult += (st.skyBoost * sky + st.greenBoost * grass) * dark * notGrey;
                s = Math.min(1f, s * mult);
                v *= 1f - 0.35f * st.skyBoost * sky * s;    // slightly deeper blue skies
                v = clamp01(v);

                // 6) Back to RGB.
                hue = hue % 360f;
                if (hue < 0f) hue += 360f;
                float hh = hue / 60f;
                int hi = (int) hh;
                float f = hh - hi;
                float p = v * (1f - s), q = v * (1f - s * f), t = v * (1f - s * (1f - f));
                switch (hi) {
                    case 0: r = v; g = t; b = p; break;
                    case 1: r = q; g = v; b = p; break;
                    case 2: r = p; g = v; b = t; break;
                    case 3: r = p; g = q; b = v; break;
                    case 4: r = t; g = p; b = v; break;
                    default: r = v; g = p; b = q; break;
                }
                px[i] = 0xFF000000 | (to8(r) << 16) | (to8(g) << 8) | to8(b);
            }
        }
    }

    private static float smooth(float e0, float e1, float x) {
        float t = (x - e0) / (e1 - e0);
        if (t <= 0f) return 0f;
        if (t >= 1f) return 1f;
        return t * t * (3f - 2f * t);
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static int to8(float v) {
        int n = (int) (v * 255f + 0.5f);
        return n < 0 ? 0 : (n > 255 ? 255 : n);
    }
}
