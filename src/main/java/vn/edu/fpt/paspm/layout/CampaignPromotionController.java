package vn.edu.fpt.paspm.layout;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import static vn.edu.fpt.paspm.layout.PromotionContracts.*;

@RestController
@RequestMapping("/api/campaigns/{campaignId}/promotions")
@PreAuthorize("hasAnyRole('MERCHANDISER','STORE_ADMIN')")
@Tag(name = "F07/F08 Campaign Promotions", description = "Store-scoped product and bundle promotion management")
public class CampaignPromotionController {
    private final CampaignPromotionService service;

    CampaignPromotionController(CampaignPromotionService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(operationId = "listCampaignPromotions", summary = "List promotions configured for a campaign")
    public List<PromotionView> list(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive long campaignId) {
        return service.list(jwt, campaignId);
    }

    @GetMapping("/{promotionId}")
    @Operation(operationId = "getCampaignPromotion", summary = "Read a campaign promotion")
    public PromotionView get(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive long campaignId, @PathVariable @Positive long promotionId) {
        return service.get(jwt, campaignId, promotionId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('MERCHANDISER')")
    @Operation(operationId = "createCampaignPromotion", summary = "Create a product or bundle promotion on a DRAFT campaign")
    public PromotionView create(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive long campaignId, @Valid @RequestBody CreatePromotionRequest request) {
        return service.create(jwt, campaignId, request);
    }

    @PutMapping("/{promotionId}")
    @PreAuthorize("hasRole('MERCHANDISER')")
    @Operation(operationId = "updateCampaignPromotion", summary = "Update an unfrozen promotion using expectedVersion")
    public PromotionView update(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive long campaignId, @PathVariable @Positive long promotionId,
            @Valid @RequestBody UpdatePromotionRequest request) {
        return service.update(jwt, campaignId, promotionId, request);
    }

    @DeleteMapping("/{promotionId}")
    @PreAuthorize("hasRole('MERCHANDISER')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "deleteCampaignPromotion", summary = "Remove an unfrozen promotion from a DRAFT campaign")
    public void delete(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Positive long campaignId, @PathVariable @Positive long promotionId) {
        service.delete(jwt, campaignId, promotionId);
    }

    @PostMapping("/validation")
    @Operation(operationId = "checkCampaignPromotions", summary = "Check promotion targets, prices and time conflicts before publish or activation")
    public PromotionCheck check(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long campaignId,
            @RequestParam(required = false) @Positive Long layoutId) {
        return service.check(jwt, campaignId, layoutId);
    }
}
