package com.kaoyan.platform.recommend;

import java.util.Arrays;

/**
 * 推荐算法引擎：AHP 层次分析法（主观权重）+ 熵权法（客观权重）组合赋权，TOPSIS 贴近度排序。
 * 五个评价指标（均为效益型指标，越大越好）：
 * 0-分数匹配度  1-院校层次匹配度  2-地区匹配度  3-初试科目一致性  4-竞争稳定度
 *
 * <p>判断矩阵与组合系数 α 由调用方传入（来自配置），便于调参与消融实验。</p>
 */
public final class RecommendEngine {

    /** 默认 AHP 判断矩阵（5x5，1-9 标度） */
    public static final double[][] DEFAULT_AHP_MATRIX = {
            {1,      2,      3,   3,   4},
            {0.5,    1,      2,   2,   3},
            {1 / 3.0, 0.5,   1,   1,   2},
            {1 / 3.0, 0.5,   1,   1,   2},
            {0.25,   1 / 3.0, 0.5, 0.5, 1}
    };

    /** 随机一致性指标 RI（n=1..10） */
    private static final double[] RI_TABLE = {0, 0, 0.58, 0.90, 1.12, 1.24, 1.32, 1.41, 1.45, 1.49, 1.51};

    private RecommendEngine() {
    }

    public static double ri(int n) {
        if (n < 1 || n >= RI_TABLE.length) {
            throw new IllegalArgumentException("不支持的判断矩阵阶数 n=" + n);
        }
        return RI_TABLE[n];
    }

    /** 使用默认判断矩阵 */
    public static Object[] ahpWeightsWithCR() {
        return ahpWeightsWithCR(DEFAULT_AHP_MATRIX);
    }

    /**
     * AHP 几何平均法求权重，并做一致性检验。
     * 返回 [weights, CR]，CR >= 0.1 时由调用方决定是否拒绝。
     */
    public static Object[] ahpWeightsWithCR(double[][] matrix) {
        int n = matrix.length;
        double[] geo = new double[n];
        for (int i = 0; i < n; i++) {
            double prod = 1;
            for (int j = 0; j < n; j++) {
                prod *= matrix[i][j];
            }
            geo[i] = Math.pow(prod, 1.0 / n);
        }
        double sum = Arrays.stream(geo).sum();
        double[] w = new double[n];
        for (int i = 0; i < n; i++) {
            w[i] = geo[i] / sum;
        }
        // λmax = (1/n) * Σ (Aw)i / wi
        double lambda = 0;
        for (int i = 0; i < n; i++) {
            double awi = 0;
            for (int j = 0; j < n; j++) {
                awi += matrix[i][j] * w[j];
            }
            lambda += awi / w[i];
        }
        lambda /= n;
        double ci = n <= 2 ? 0 : (lambda - n) / (n - 1);
        double cr = n <= 2 ? 0 : ci / ri(n);
        return new Object[]{w, cr};
    }

    /**
     * 熵权法：按列 min-max 归一化后计算信息熵，差异系数归一化得到客观权重。
     * 注意：会原位修改 matrix（归一化结果写回），调用方如需保留原始值请先深拷贝。
     *
     * @param matrix rows=候选, cols=指标
     */
    public static double[] entropyWeights(double[][] matrix) {
        int m = matrix.length;
        int n = matrix[0].length;
        double[] w = new double[n];
        double[] d = new double[n];
        for (int j = 0; j < n; j++) {
            double min = Double.MAX_VALUE;
            double max = -Double.MAX_VALUE;
            for (double[] row : matrix) {
                min = Math.min(min, row[j]);
                max = Math.max(max, row[j]);
            }
            double range = max - min;
            double sum = 0;
            for (double[] row : matrix) {
                double v = range == 0 ? 1.0 : (row[j] - min) / range;
                v += 1e-9; // 防 0
                row[j] = v;
                sum += v;
            }
            double e = 0;
            for (double[] row : matrix) {
                double p = row[j] / sum;
                e += -p * Math.log(p);
            }
            e = m <= 1 ? 0 : e / Math.log(m);
            d[j] = 1 - e;
        }
        double dSum = Arrays.stream(d).sum();
        if (dSum <= 0) {
            Arrays.fill(w, 1.0 / n);
        } else {
            for (int j = 0; j < n; j++) {
                w[j] = d[j] / dSum;
            }
        }
        return w;
    }

    /**
     * TOPSIS：matrix 须已归一化（entropyWeights 已完成 min-max 归一化并原位更新）。
     * 返回各候选的贴近度 C = D-/(D+ + D-)，越大越优。
     */
    public static double[] topsis(double[][] normalized, double[] weights) {
        int m = normalized.length;
        int n = weights.length;
        double[][] z = new double[m][n];
        for (int i = 0; i < m; i++) {
            for (int j = 0; j < n; j++) {
                z[i][j] = normalized[i][j] * weights[j];
            }
        }
        double[] best = new double[n];
        double[] worst = new double[n];
        for (int j = 0; j < n; j++) {
            double min = Double.MAX_VALUE;
            double max = -Double.MAX_VALUE;
            for (int i = 0; i < m; i++) {
                min = Math.min(min, z[i][j]);
                max = Math.max(max, z[i][j]);
            }
            best[j] = max;
            worst[j] = min;
        }
        double[] c = new double[m];
        for (int i = 0; i < m; i++) {
            double dp = 0;
            double dm = 0;
            for (int j = 0; j < n; j++) {
                dp += Math.pow(z[i][j] - best[j], 2);
                dm += Math.pow(z[i][j] - worst[j], 2);
            }
            dp = Math.sqrt(dp);
            dm = Math.sqrt(dm);
            c[i] = (dp + dm) == 0 ? 0.5 : dm / (dp + dm);
        }
        return c;
    }

    /** 组合权重 = α·AHP + (1-α)·熵权 */
    public static double[] combineWeights(double[] ahp, double[] entropy, double alpha) {
        double[] w = new double[ahp.length];
        for (int j = 0; j < ahp.length; j++) {
            w[j] = alpha * ahp[j] + (1 - alpha) * entropy[j];
        }
        return w;
    }

    public static double[][] deepCopy(double[][] src) {
        double[][] dst = new double[src.length][];
        for (int i = 0; i < src.length; i++) {
            dst[i] = Arrays.copyOf(src[i], src[i].length);
        }
        return dst;
    }
}
