package dev.seomyeongin.ott.embed;

import java.util.List;

/** pgvector 문자열 ↔ float[] 과 간단한 벡터 계산 */
public final class Vectors {

    private Vectors() {
    }

    /** pgvector 입력 형식 "[0.1,0.2,...]" */
    public static String literal(float[] v) {
        StringBuilder sb = new StringBuilder(v.length * 10).append('[');
        for (int i = 0; i < v.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(v[i]);
        }
        return sb.append(']').toString();
    }

    public static float[] parse(String text) {
        String body = text.strip();
        body = body.substring(1, body.length() - 1);
        String[] parts = body.split(",");
        float[] v = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            v[i] = Float.parseFloat(parts[i]);
        }
        return v;
    }

    public static float[] normalize(float[] v) {
        double norm = 0;
        for (float x : v) norm += x * x;
        norm = Math.sqrt(norm);
        if (norm == 0) return v;
        float[] out = new float[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (float) (v[i] / norm);
        return out;
    }

    public static double dot(float[] a, float[] b) {
        double s = 0;
        for (int i = 0; i < a.length; i++) s += a[i] * b[i];
        return s;
    }

    /** 가중 합 (가중치가 음수면 빼기) → 정규화 */
    public static float[] weightedSum(List<float[]> vectors, List<Double> weights) {
        float[] out = new float[vectors.getFirst().length];
        for (int k = 0; k < vectors.size(); k++) {
            float[] v = vectors.get(k);
            double w = weights.get(k);
            for (int i = 0; i < out.length; i++) out[i] += (float) (w * v[i]);
        }
        return normalize(out);
    }
}
