package vn.edu.fpt.paspm.layout;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowCallbackHandler;
import vn.edu.fpt.paspm.common.ApiException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OfflineLayoutSimulationTest {
    private static final Timestamp FROM = Timestamp.from(Instant.parse("2026-11-20T17:00:00Z"));
    private static final Timestamp TO = Timestamp.from(Instant.parse("2026-11-27T17:00:00Z"));

    @Test
    void measuresBothSavedProductSetsOnTheSameCohortWithoutDoubleCountingReusedProducts() throws Exception {
        var repository = mock(LayoutCampaignRepository.class);
        var simulation = new OfflineLayoutSimulation(repository);
        doAnswer(invocation -> {
            RowCallbackHandler handler = invocation.getArgument(4);
            handler.processRow(row(1, 102, 2, "10", "3"));
            handler.processRow(row(1, 103, 1, "20", "6"));
            handler.processRow(row(1, 104, 1, "9", "3"));
            handler.processRow(row(2, 102, 1, "6", "4"));
            return null;
        }).when(repository).evaluationRows(eq(11), eq(22), eq(FROM), eq(TO), any(RowCallbackHandler.class));

        var measured = simulation.evaluateSavedLayouts(11, 22, FROM, TO,
                List.of(101, 102, 102), List.of(103, 103, 105, 106), List.of(Set.of(103, 105)), "existing cohort");
        var legacy = simulation.evaluate(11, 22, FROM, TO,
                Set.of(101), Set.of(103, 105, 106), List.of(Set.of(103, 105)), "existing cohort");

        assertEquals(3, measured.placementCountA());
        assertEquals(2, measured.distinctProductCountA());
        assertEquals(4, measured.placementCountB());
        assertEquals(3, measured.distinctProductCountB());
        assertEquals(2, measured.outcome().evaluationCount());
        assertEquals(2, measured.outcome().layoutA().hitCount());
        assertEquals(1, measured.outcome().layoutB().hitCount());
        assertEquals(new BigDecimal("16.000000"), measured.outcome().layoutA().capturedUtilityNumerator());
        assertEquals(new BigDecimal("14.000000"), measured.outcome().layoutB().capturedUtilityNumerator());
        assertEquals(new BigDecimal("36.000000"), measured.outcome().layoutB().capturedUtilityDenominator());
        assertEquals(0, measured.outcome().layoutB().bundleConversionCount());
        assertEquals(0, legacy.layoutA().hitCount());
        assertEquals(legacy.datasetHash(), measured.outcome().datasetHash(), "Cohort provenance is unchanged");
    }

    @Test
    void returnsAnExplicitUnavailableReasonForAnEmptyEvaluationCohort() {
        var repository = mock(LayoutCampaignRepository.class);
        var simulation = new OfflineLayoutSimulation(repository);

        var error = assertThrows(ApiException.class, () -> simulation.evaluateSavedLayouts(11, 22,
                FROM, TO, List.of(1, 2), List.of(3), List.of(), "existing cohort"));

        assertEquals(409, error.status());
        assertEquals("SIMULATION_UNAVAILABLE_NO_EVALUATION_DATA", error.code());
        verify(repository).evaluationRows(eq(11), eq(22), eq(FROM), eq(TO), any(RowCallbackHandler.class));
        assertEquals(0, simulation.evaluate(11, 22, FROM, TO,
                Set.of(1), Set.of(3), List.of(), "existing cohort").evaluationCount(),
                "Historical endpoint preserves its zero-cohort behavior");
    }

    private static ResultSet row(int transactionId, int productId, int quantity, String price, String cost)
            throws Exception {
        var row = mock(ResultSet.class);
        when(row.getInt("transaction_id")).thenReturn(transactionId);
        when(row.getTimestamp("occurred_at")).thenReturn(FROM);
        when(row.getInt("product_id")).thenReturn(productId);
        when(row.getInt("quantity")).thenReturn(quantity);
        when(row.getBigDecimal("unit_price")).thenReturn(new BigDecimal(price));
        when(row.getBigDecimal("unit_cost")).thenReturn(new BigDecimal(cost));
        return row;
    }
}
