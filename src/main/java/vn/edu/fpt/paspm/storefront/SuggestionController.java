package vn.edu.fpt.paspm.storefront;

import jakarta.servlet.http.HttpServletRequest;
import vn.edu.fpt.paspm.security.RateLimits;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.function.BiFunction;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.common.StrictIntegerDeserializer;
import vn.edu.fpt.paspm.storefront.StorefrontContracts.ProductCard;
import vn.edu.fpt.paspm.storefront.StorefrontRepository.ProductRow;
import vn.edu.fpt.paspm.storefront.personalisation.SuggestionRepository;
import vn.edu.fpt.paspm.storefront.personalisation.SuggestionRules;
import vn.edu.fpt.paspm.utility.UtilityTimeZone;
import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;
import static vn.edu.fpt.paspm.storefront.personalisation.SuggestionRules.*;

@RestController
public class SuggestionController {
    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record SuggestionRequest(@NotNull @Size(max=10) @JsonDeserialize(contentUsing=StrictIntegerDeserializer.class)
                          List<@NotNull @Positive Integer> viewedProductIds) {
        @Override public String toString() { return "Suggestion request"; }
    }
    /** reasonType says why; reasonName, reasonCategory and reasonCount are present only when that reason uses them. */
    public record Suggestion(ProductCard product, int level, String reason, ReasonType reasonType,
                             @JsonInclude(NON_NULL) String reasonName, @JsonInclude(NON_NULL) String reasonCategory,
                             @JsonInclude(NON_NULL) Integer reasonCount, String interactionKey) {}
    public record Sections(List<Suggestion> forYou, List<Suggestion> buyAgain) {}

    private final StorefrontRepository stores;
    private final SuggestionRepository data;
    private final StorefrontService storefront;
    private final UtilityTimeZone zone;
    private final InteractionKeys keys;
    private final RateLimits limits;

    SuggestionController(StorefrontRepository stores, SuggestionRepository data, StorefrontService storefront,
                         UtilityTimeZone zone, InteractionKeys keys, RateLimits limits) {
        this.limits = limits;
        this.keys = keys;
        this.stores = stores;
        this.data = data;
        this.storefront = storefront;
        this.zone = zone;
    }

    @PostMapping("/api/storefront/{storeSlug}/suggestions")
    @PreAuthorize("isAnonymous() or hasRole('END_CUSTOMER')")
    @SecurityRequirements
    @Operation(operationId="storefrontSuggestions", summary="Suggest products for a guest or signed-in customer")
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Sections suggestions(@PathVariable String storeSlug, @Valid @RequestBody SuggestionRequest request,
                                @AuthenticationPrincipal Jwt jwt, HttpServletRequest http) {
        limits.hit("storefront-suggestion-ip:" + http.getRemoteAddr(), 120, 60);
        var store = stores.publicStore(storeSlug);
        if (store == null) throw new ApiException(404, "Storefront not found");
        int id = store.id();
        var active = stores.activeLayout(id);
        if (active == null || !"READY".equals(active.status()))
            return new Sections(List.of(), List.of());
        var now = Instant.now();
        Integer user = jwt == null ? null : Integer.valueOf(jwt.getSubject());
        List<Integer> cart = user == null ? List.of() : data.cart(id,user);
        List<Purchase> orders = user == null ? List.of() : data.purchases(id,user,now);
        var rows = new HashMap<Integer,ProductRow>();
        for (var row : stores.activeProductsByCategory(id)) rows.put(row.id(),row);
        var stock = stores.availability(id,List.copyOf(rows.keySet()),zone.today());
        var weights = data.frozen(id,active.snapshotId());
        var items = new HashMap<Integer,Item>();
        for (var p : rows.values()) {
            var a = stock.get(p.id());
            var w = weights.getOrDefault(p.id(),new SuggestionRepository.Frozen(BigDecimal.ONE,0));
            items.put(p.id(),new Item(p.id(),p.name(),p.categoryId(),p.categoryName(),
                    a != null && a.productActive() && a.sellableQuantity()>0 && !a.missingRequiredExpiry(),
                    w.weight(),w.baskets()));
        }
        boolean related = switch (store.industry()) { case ELECTRONICS, OTHER -> false; default -> true; };
        var picks = SuggestionRules.suggest(items,data.groups(id,active.campaignId()),cart,
                request.viewedProductIds(),orders,related);
        var selected = new ArrayList<Integer>();
        picks.forYou().forEach(p -> selected.add(p.id()));
        picks.buyAgain().forEach(p -> selected.add(p.id()));
        var offers = stores.activeProductPromotions(id,selected,now);
        BiFunction<Pick,InteractionKeys.BlockType,Suggestion> card = (p,type) -> new Suggestion(
                storefront.card(rows.get(p.id()),stock.get(p.id()),offers.get(p.id())),p.level(),p.reason(),
                p.why().type(),p.why().name(),p.why().category(),p.why().count(),
                keys.issue(new InteractionKeys.Context(id,active.campaignId(),active.layoutId(),active.layoutVersion(),type,p.id())));
        return new Sections(picks.forYou().stream().map(p -> card.apply(p,InteractionKeys.BlockType.FOR_YOU)).toList(),
                picks.buyAgain().stream().map(p -> card.apply(p,InteractionKeys.BlockType.BUY_AGAIN)).toList());
    }
}
