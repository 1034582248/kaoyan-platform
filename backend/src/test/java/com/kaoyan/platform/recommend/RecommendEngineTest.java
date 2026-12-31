package com.kaoyan.platform.recommend;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.data.Offset.offset;

/**
 * 推荐算法引擎单元测试：AHP 一致性检验、熵权法、TOPSIS 单调性与组合赋权。
 */
class RecommendEngineTest {

    @Test
    @DisplayName("默认判断矩阵通过一致性检验（CR < 0.1），权重和为 1")
    void ahpWeightsPassConsistency() {
        Object[] result = RecommendEngine.ahpWeightsWithCR();
        double[] w = (double[]) result[0];
        double cr = (double) result[1];

        assertThat(w.length).isEqualTo(5);
        for (double v : w) {
            assertThat(v).isGreaterThan(0).isLessThan(1);
        }
        assertThat(sum(w)).isCloseTo(1.0, offset(1e-9));
        assertThat(cr).isLessThan(0.1);
    }

    @Test
    @DisplayName("权重顺序符合判断矩阵语义：分数匹配 > 层次 > 地区 ≈ 科目 > 竞争稳定度")
    void ahpWeightsOrder() {
        double[] w = (double[]) RecommendEngine.ahpWeightsWithCR()[0];
        assertThat(w[0]).isGreaterThan(w[1]);
        assertThat(w[1]).isGreaterThan(w[2]);
        assertThat(w[2]).isGreaterThan(w[4]);
        assertThat(w[2]).isCloseTo(w[3], offset(1e-9));
    }

    @Test
    @DisplayName("严重不一致的判断矩阵会被检出（CR >= 0.1）")
    void inconsistentMatrixDetected() {
        // 违反传递性：a12=9、a23=9 但 a13=9（应为 81）
        double[][] bad = {
                {1, 9, 9, 9, 9},
                {1 / 9.0, 1, 9, 9, 9},
                {1 / 9.0, 1 / 9.0, 1, 9, 9},
                {1 / 9.0, 1 / 9.0, 1 / 9.0, 1, 9},
                {1 / 9.0, 1 / 9.0, 1 / 9.0, 1 / 9.0, 1}
        };
        double cr = (double) RecommendEngine.ahpWeightsWithCR(bad)[1];
        assertThat(cr).isGreaterThanOrEqualTo(0.1);
    }

    @Test
    @DisplayName("不支持的矩阵阶数抛出异常")
    void unsupportedMatrixSize() {
        assertThatThrownBy(() -> RecommendEngine.ri(11))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RecommendEngine.ri(0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("熵权法：权重非负且和为 1；无差异指标权重最低")
    void entropyWeights() {
        double[][] matrix = {
                {0.9, 1, 0},
                {0.8, 1, 0},
                {0.1, 1, 0}
        };
        double[] w = RecommendEngine.entropyWeights(matrix);

        assertThat(w.length).isEqualTo(3);
        for (double v : w) {
            assertThat(v).isGreaterThanOrEqualTo(0);
        }
        assertThat(sum(w)).isCloseTo(1.0, offset(1e-9));
        // 第 2 列取值全相同（无差异），信息熵最大，权重应最低
        assertThat(w[1]).isLessThan(w[0]);
    }

    @Test
    @DisplayName("TOPSIS：各指标均最优的候选贴近度最高，最差的最低")
    void topsisRanksIdealFirst() {
        double[][] normalized = {
                {1.0, 1.0, 1.0},
                {0.5, 0.5, 0.5},
                {0.0, 0.0, 0.0}
        };
        double[] weights = {0.4, 0.3, 0.3};
        double[] c = RecommendEngine.topsis(normalized, weights);

        assertThat(c.length).isEqualTo(3);
        assertThat(c[0]).isGreaterThan(c[1]);
        assertThat(c[1]).isGreaterThan(c[2]);
        assertThat(c[0]).isCloseTo(1.0, offset(1e-9));
        assertThat(c[2]).isCloseTo(0.0, offset(1e-9));
    }

    @Test
    @DisplayName("组合赋权：α=1 退化为纯 AHP，α=0 退化为纯熵权")
    void combineWeightsRespectsAlpha() {
        double[] ahp = {0.5, 0.3, 0.2};
        double[] entropy = {0.2, 0.3, 0.5};

        assertThat(RecommendEngine.combineWeights(ahp, entropy, 1.0)).containsExactly(ahp);
        assertThat(RecommendEngine.combineWeights(ahp, entropy, 0.0)).containsExactly(entropy);

        double[] mixed = RecommendEngine.combineWeights(ahp, entropy, 0.6);
        assertThat(mixed[0]).isCloseTo(0.6 * 0.5 + 0.4 * 0.2, offset(1e-9));
        assertThat(sum(mixed)).isCloseTo(1.0, offset(1e-9));
    }

    @Test
    @DisplayName("deepCopy 不影响原矩阵（熵权法会原位归一化）")
    void deepCopyIsolated() {
        double[][] src = {{1, 2}, {3, 4}};
        double[][] copy = RecommendEngine.deepCopy(src);
        RecommendEngine.entropyWeights(copy);
        assertThat(src[0][0]).isEqualTo(1);
        assertThat(src[1][1]).isEqualTo(4);
    }

    private double sum(double[] arr) {
        double s = 0;
        for (double v : arr) {
            s += v;
        }
        return s;
    }
}
