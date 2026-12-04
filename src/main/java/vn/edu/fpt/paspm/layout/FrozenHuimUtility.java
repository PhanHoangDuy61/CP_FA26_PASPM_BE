package vn.edu.fpt.paspm.layout;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import vn.edu.fpt.paspm.utility.UtilityMath;

/** Scores products whose HUIM provenance the caller has verified against this campaign. */
final class FrozenHuimUtility {
    record Result(BigDecimal score, int evaluatedProductCount, String explanation) {}

    private FrozenHuimUtility() {}

    static Result evaluate(Collection<Integer> provenHuimProductIds, Map<Integer, BigDecimal> frozenUtility) {
        BigDecimal score = BigDecimal.ZERO;
        int count = 0;
        for (int productId : new HashSet<>(provenHuimProductIds)) {
            BigDecimal utility = frozenUtility.get(productId);
            if (utility != null) {
                score = score.add(utility);
                count++;
            }
        }
        String explanation = count == 0
                ? "No HUIM products are evaluated."
                : "Weighted utility is calculated from distinct HUIM products covered by the frozen Utility Snapshot.";
        return new Result(score.setScale(UtilityMath.SCALE, RoundingMode.HALF_UP), count, explanation);
    }
}
