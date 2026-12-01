package com.walkrawing.engine;

import java.util.Arrays;

/** 스테레오 소리(왼쪽·오른쪽). 곡 하나가 수백만 샘플이라 float로 담는다(파이썬도 float32) */
public final class Stereo {
    public final float[] l, r;

    public Stereo(float[] l, float[] r) { this.l = l; this.r = r; }

    public Stereo(int n) { this(new float[n], new float[n]); }

    public float[] getL() { return l; }
    public float[] getR() { return r; }
    public int getSize() { return l.length; }

    public Stereo copy() { return new Stereo(l.clone(), r.clone()); }

    /** 길이를 n으로(늘리면 0, 줄이면 자름) */
    public Stereo resized(int n) { return new Stereo(Arrays.copyOf(l, n), Arrays.copyOf(r, n)); }

    public Stereo scale(double g) {
        for (int i = 0; i < l.length; i++) { l[i] = (float) (l[i] * g); r[i] = (float) (r[i] * g); }
        return this;
    }

    /** this[i0 + k] += x[k] * g */
    public void addAt(Stereo x, int i0, double g) {
        int size = l.length;
        if (i0 >= size) return;
        int s = Math.max(0, -i0), m = Math.min(x.l.length, size - i0);
        for (int k = s; k < m; k++) {
            l[i0 + k] = (float) (l[i0 + k] + x.l[k] * g);
            r[i0 + k] = (float) (r[i0 + k] + x.r[k] * g);
        }
    }

    public void addAt(Stereo x, int i0) { addAt(x, i0, 1.0); }

    public void add(Stereo x, double g) { addAt(x, 0, g); }

    public void add(Stereo x) { addAt(x, 0, 1.0); }

    public double peak() {
        float p = 0f;
        for (int i = 0; i < l.length; i++) { p = Math.max(p, Math.abs(l[i])); p = Math.max(p, Math.abs(r[i])); }
        return p;
    }
}
