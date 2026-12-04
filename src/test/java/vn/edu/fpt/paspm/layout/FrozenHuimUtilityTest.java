package vn.edu.fpt.paspm.layout;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FrozenHuimUtilityTest {
    @Test
    void countsDistinctHuimProductsCoveredByTheFrozenSnapshot() {
        var snapshot = Map.of(11, new BigDecimal("13.300000"),
                12, new BigDecimal("8.120001"), 13, new BigDecimal("190.000000"));

        // Product 11 also appears in expiry and promotion, and product 13 is promotion-only.
        var score = FrozenHuimUtility.evaluate(List.of(11, 11, 12, 14), snapshot);

        assertEquals(new BigDecimal("21.420001"), score.score());
        assertEquals(2, score.evaluatedProductCount());
        assertEquals("Weighted utility is calculated from distinct HUIM products covered by the frozen Utility Snapshot.",
                score.explanation());
    }

    @Test
    void explainsAnEmptyEvaluationAndDoesNotConfuseItWithARealFrozenZero() {
        var snapshot = Map.of(11, BigDecimal.ZERO, 12, new BigDecimal("17.5"));

        var empty = FrozenHuimUtility.evaluate(List.of(), snapshot);
        var uncovered = FrozenHuimUtility.evaluate(List.of(13), snapshot);
        var zero = FrozenHuimUtility.evaluate(List.of(11), snapshot);

        assertEquals(new BigDecimal("0.000000"), empty.score());
        assertEquals(0, empty.evaluatedProductCount());
        assertEquals("No HUIM products are evaluated.", empty.explanation());
        assertEquals(empty, uncovered);
        assertEquals(empty.score(), zero.score());
        assertEquals(1, zero.evaluatedProductCount());
    }
}
