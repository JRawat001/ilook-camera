package com.ilook.camera;

/**
 * One camera "look". Plain Java (no Android classes) so the colour maths can be tested on a computer.
 *
 * TUNING GUIDE (all values are small numbers, change one at a time and re-test):
 *  exposure      brightens the mid-tones (0.10 = a little brighter). Blacks and whites stay put.
 *  contrast      0 = flat, 0.5 = punchy S-curve.
 *  shadowLift    opens up dark areas without turning blacks grey.
 *  highlightRoll keeps bright areas from looking harsh.
 *  vibrance      boosts dull colours more than already-strong ones (this is the iPhone "pop").
 *  saturation    boosts every colour equally.
 *  warmth        -1 cool ... +1 warm.
 *  skinTarget    the skin hue (degrees) that skin is gently pulled towards. 24 = healthy peach.
 *  skinPull      0..1, how strongly skin hue is pulled towards skinTarget.
 *  skinSatCap    skin colour is never allowed to be more saturated than this (stops orange/red faces).
 *  skinGlow      small brightness lift on skin only.
 *  skyBoost / greenBoost  deeper blue skies, richer greens.
 */
final class Style {
    final String name;
    final boolean identity;
    final float exposure, contrast, shadowLift, highlightRoll;
    final float vibrance, saturation, warmth;
    final float skinTarget, skinPull, skinSatCap, skinGlow;
    final float skyBoost, greenBoost;

    private Style(String name, boolean identity,
                  float exposure, float contrast, float shadowLift, float highlightRoll,
                  float vibrance, float saturation, float warmth,
                  float skinTarget, float skinPull, float skinSatCap, float skinGlow,
                  float skyBoost, float greenBoost) {
        this.name = name;
        this.identity = identity;
        this.exposure = exposure;
        this.contrast = contrast;
        this.shadowLift = shadowLift;
        this.highlightRoll = highlightRoll;
        this.vibrance = vibrance;
        this.saturation = saturation;
        this.warmth = warmth;
        this.skinTarget = skinTarget;
        this.skinPull = skinPull;
        this.skinSatCap = skinSatCap;
        this.skinGlow = skinGlow;
        this.skyBoost = skyBoost;
        this.greenBoost = greenBoost;
    }

    //                                              name       id?   exp    con   shad  high  vib   sat   warm  skinT pull  cap   glow  sky   green
    static final Style VIVID    = new Style("Vivid",    false, 0.09f, 0.50f, 0.07f, 0.25f, 0.35f, 0.02f, 0.15f, 24f, 0.35f, 0.52f, 0.03f, 0.12f, 0.06f);
    static final Style NATURAL  = new Style("Natural",  false, 0.05f, 0.30f, 0.05f, 0.20f, 0.20f, 0.00f, 0.05f, 24f, 0.25f, 0.55f, 0.015f, 0.05f, 0.03f);
    static final Style BRIGHT   = new Style("Bright",   false, 0.18f, 0.30f, 0.09f, 0.30f, 0.28f, 0.01f, 0.10f, 25f, 0.30f, 0.50f, 0.04f, 0.08f, 0.05f);
    static final Style WARM     = new Style("Warm",     false, 0.09f, 0.45f, 0.07f, 0.25f, 0.32f, 0.02f, 0.55f, 22f, 0.30f, 0.55f, 0.03f, 0.08f, 0.08f);
    static final Style ORIGINAL = new Style("Original", true,  0f,    0f,    0f,    0f,    0f,    0f,    0f,    24f, 0f,    1f,    0f,    0f,    0f);

    static final Style[] ALL = {VIVID, NATURAL, BRIGHT, WARM, ORIGINAL};

    /**
     * A quick colour-only approximation of the look for the live viewfinder, as a 4x5 Android ColorMatrix.
     * (The saved photo gets the full treatment, including the skin-tone handling, so it looks better than the preview.)
     */
    float[] previewMatrix() {
        float[] m = {1, 0, 0, 0, 0,   0, 1, 0, 0, 0,   0, 0, 1, 0, 0,   0, 0, 0, 1, 0};
        if (identity) return m;
        float s = 1f + saturation + 0.4f * vibrance;
        float c = 1f + 0.55f * contrast;
        float off = 128f * (1f - c) + 255f * 0.35f * exposure;
        float[] gain = {c * (1f + 0.06f * warmth), c, c * (1f - 0.08f * warmth)};
        final float rw = 0.213f, gw = 0.715f, bw = 0.072f;
        float[][] sat = {
                {rw * (1 - s) + s, gw * (1 - s), bw * (1 - s)},
                {rw * (1 - s), gw * (1 - s) + s, bw * (1 - s)},
                {rw * (1 - s), gw * (1 - s), bw * (1 - s) + s}};
        for (int o = 0; o < 3; o++) {
            for (int i = 0; i < 3; i++) m[o * 5 + i] = gain[o] * sat[o][i];
            m[o * 5 + 4] = off;
        }
        return m;
    }
}
