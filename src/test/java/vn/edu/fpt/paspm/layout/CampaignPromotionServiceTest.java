package vn.edu.fpt.paspm.layout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static vn.edu.fpt.paspm.layout.PromotionContracts.PromotionDiscountType.PERCENT;
import static vn.edu.fpt.paspm.layout.PromotionContracts.PromotionType.BUNDLE;
import static vn.edu.fpt.paspm.layout.PromotionContracts.PromotionType.PRODUCT;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import vn.edu.fpt.paspm.catalog.CatalogAccess;
import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.layout.PromotionContracts.CreatePromotionRequest;
import vn.edu.fpt.paspm.layout.PromotionRepository.CampaignState;
import vn.edu.fpt.paspm.layout.PromotionRepository.ProductPrice;
import vn.edu.fpt.paspm.layout.PromotionRepository.PromotionRow;
import vn.edu.fpt.paspm.storefront.StorefrontRepository;
import vn.edu.fpt.paspm.storefront.StorefrontRepository.AvailabilityRow;
import vn.edu.fpt.paspm.utility.UtilityTimeZone;

class CampaignPromotionServiceTest {
    private static final int STORE = 1, ACTOR = 2, PRODUCT_ID = 3;
    private static final long CAMPAIGN = 4, LAYOUT_A = 5, LAYOUT_B = 6;
    private static final LocalDate DATE = LocalDate.of(2026, 12, 4);
    private static final Instant START = Instant.parse("2026-12-04T01:00:00Z");
    private static final Instant END = START.plusSeconds(3600);

    private final CatalogAccess access = mock(CatalogAccess.class);
    private final PromotionRepository repository = mock(PromotionRepository.class);
    private final StorefrontRepository storefront = mock(StorefrontRepository.class);
    private final UtilityTimeZone timeZone = mock(UtilityTimeZone.class);
    private final CampaignPromotionService service = new CampaignPromotionService(access, repository, storefront, timeZone);
    private final Jwt actor = mock(Jwt.class);

    @BeforeEach
    void fixtures() {
        when(access.currentStoreId(actor)).thenReturn(STORE);
        when(actor.getSubject()).thenReturn(Integer.toString(ACTOR));
        when(timeZone.today()).thenReturn(DATE);
        when(repository.ownsProduct(STORE, PRODUCT_ID)).thenReturn(true);
        when(repository.layoutRole(STORE, CAMPAIGN, LAYOUT_A)).thenReturn("A");
        when(repository.layoutRole(STORE, CAMPAIGN, LAYOUT_B)).thenReturn("B");
        when(repository.targetProducts(STORE, LAYOUT_A, PRODUCT, 1, PRODUCT_ID)).thenReturn(prices());
        when(repository.targetProducts(STORE, LAYOUT_B, PRODUCT, 1, PRODUCT_ID)).thenReturn(prices());
        when(storefront.availability(STORE, List.of(PRODUCT_ID), DATE))
                .thenReturn(Map.of(PRODUCT_ID, new AvailabilityRow(true, 7L, false)));
    }

    @Test
    void operationalLayoutAAcceptsSellableProductAndEnforcesLayoutAndStockBoundaries() {
        when(repository.campaign(STORE, CAMPAIGN, true)).thenReturn(new CampaignState("DRAFT", null, "OPERATIONAL"));
        var product = new CreatePromotionRequest(PRODUCT, PRODUCT_ID, LAYOUT_A, 1,
                PERCENT, BigDecimal.TEN, START, END, false, null);
        when(repository.insert(STORE, CAMPAIGN, product, ACTOR)).thenReturn(100L);
        when(repository.promotion(STORE, CAMPAIGN, 100L, false)).thenReturn(offer(100L, LAYOUT_A, "10", false));
        assertEquals(LAYOUT_A, service.create(actor, CAMPAIGN, product).layoutId());

        var bundle = new CreatePromotionRequest(BUNDLE, null, LAYOUT_A, 1,
                PERCENT, BigDecimal.TEN, START, END, false, null);
        assertEquals(404, assertThrows(ApiException.class, () -> service.create(actor, CAMPAIGN, bundle)).status());
        var foreignLayout = new CreatePromotionRequest(PRODUCT, PRODUCT_ID, 99L, 1,
                PERCENT, BigDecimal.TEN, START, END, false, null);
        assertEquals(404, assertThrows(ApiException.class, () -> service.create(actor, CAMPAIGN, foreignLayout)).status());

        when(storefront.availability(STORE, List.of(PRODUCT_ID), DATE))
                .thenReturn(Map.of(PRODUCT_ID, new AvailabilityRow(true, 0L, false)));
        assertEquals(409, assertThrows(ApiException.class, () -> service.create(actor, CAMPAIGN, product)).status());
    }

    @Test
    void alternativeLayoutOfferDoesNotConflictOrFreezeAndBelowCostNeedsApprovalForSelectedLayout() {
        PromotionRow selected = offer(100L, LAYOUT_A, "20", true);
        PromotionRow alternative = offer(200L, LAYOUT_B, "50", false);
        when(repository.campaign(STORE, CAMPAIGN, false)).thenReturn(new CampaignState("PUBLISHED", LAYOUT_A, "ANALYSIS"));
        when(repository.promotionsForLayout(STORE, CAMPAIGN, LAYOUT_A)).thenReturn(List.of(selected));
        when(repository.promotions(STORE, CAMPAIGN)).thenReturn(List.of(selected, alternative));

        ApiException denied = assertThrows(ApiException.class,
                () -> service.activate(STORE, CAMPAIGN, LAYOUT_A, ACTOR, false));
        assertEquals("PROMOTION_BELOW_COST", denied.code());
        org.junit.jupiter.api.Assertions.assertTrue(denied.getMessage().contains("Milk"));
        verify(repository, never()).freeze(eq(STORE), any(), any(), any(), any(), any(), any());

        service.activate(STORE, CAMPAIGN, LAYOUT_A, ACTOR, true);
        verify(repository).freeze(eq(STORE), eq(selected), eq(new BigDecimal("10.00")),
                eq(new BigDecimal("9.00")), eq(new BigDecimal("8.00")), any(), eq(ACTOR));
        verify(repository, never()).freeze(eq(STORE), eq(alternative), any(), any(), any(), any(), any());
    }

    @Test
    void sameLayoutOffersOnSameProductStillConflict() {
        when(repository.campaign(STORE, CAMPAIGN, false)).thenReturn(new CampaignState("DRAFT", LAYOUT_A, "ANALYSIS"));
        when(repository.promotionsForLayout(STORE, CAMPAIGN, LAYOUT_A))
                .thenReturn(List.of(offer(100L, LAYOUT_A, "5", false), offer(200L, LAYOUT_A, "10", false)));
        ApiException error = assertThrows(ApiException.class, () -> service.requirePublishable(STORE, CAMPAIGN, LAYOUT_A));
        assertEquals("PROMOTION_VALIDATION_FAILED", error.code());
        org.junit.jupiter.api.Assertions.assertTrue(error.getMessage().contains("overlap"));
    }

    @Test
    void restorationReusesFrozenPricesAndApprovalWithoutRequiringExpiredOffersToOverlap() {
        Instant now = Instant.now();
        when(repository.campaign(STORE, CAMPAIGN, false)).thenReturn(new CampaignState("ENDED", LAYOUT_A, "ANALYSIS"));
        PromotionRow expired = frozenOffer(100L, now.minusSeconds(120), now.minusSeconds(1), ACTOR);
        PromotionRow ongoing = frozenOffer(200L, now.minusSeconds(60), now.plusSeconds(600), ACTOR);
        when(repository.promotionsForLayout(STORE, CAMPAIGN, LAYOUT_A)).thenReturn(List.of(expired, ongoing));
        // Live pricing now differs substantially; rollback must not reprice or update the historical records.
        when(repository.targetProducts(STORE, LAYOUT_A, PRODUCT, 1, PRODUCT_ID))
                .thenReturn(List.of(new ProductPrice(PRODUCT_ID, "Milk", BigDecimal.ONE, BigDecimal.TEN, "ACTIVE", false)));

        service.requireRestorable(STORE, CAMPAIGN, LAYOUT_A);
        verify(repository, never()).freeze(eq(STORE), any(), any(), any(), any(), any(), any());

        var withoutApproval = frozenOffer(200L, ongoing.startsAt(), ongoing.endsAt(), null);
        when(repository.promotionsForLayout(STORE, CAMPAIGN, LAYOUT_A)).thenReturn(List.of(withoutApproval));
        ApiException error = assertThrows(ApiException.class, () -> service.requireRestorable(STORE, CAMPAIGN, LAYOUT_A));
        assertEquals("PROMOTION_VALIDATION_FAILED", error.code());
        org.junit.jupiter.api.Assertions.assertTrue(error.getMessage().contains("frozen below-cost approval"));
    }

    private static PromotionRow frozenOffer(long id, Instant startsAt, Instant endsAt, Integer approvedBy) {
        return new PromotionRow(id, CAMPAIGN, PRODUCT, PRODUCT_ID, LAYOUT_A, 1, PERCENT, new BigDecimal("20.00"),
                new BigDecimal("10.00"), new BigDecimal("9.00"), new BigDecimal("8.00"), startsAt, endsAt,
                true, "Clearance", approvedBy, startsAt, 2L);
    }

    private static List<ProductPrice> prices() {
        return List.of(new ProductPrice(PRODUCT_ID, "Milk", new BigDecimal("10.00"), new BigDecimal("9.00"), "ACTIVE", false));
    }

    private static PromotionRow offer(long id, long layout, String percent, boolean allowBelowCost) {
        return new PromotionRow(id, CAMPAIGN, PRODUCT, PRODUCT_ID, layout, 1, PERCENT, new BigDecimal(percent),
                null, null, null, START, END, allowBelowCost, allowBelowCost ? "Clearance" : null, null, null, 1L);
    }
}
