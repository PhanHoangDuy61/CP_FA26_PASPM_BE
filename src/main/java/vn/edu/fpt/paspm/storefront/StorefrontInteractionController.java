package vn.edu.fpt.paspm.storefront;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.fpt.paspm.security.RateLimits;

@RestController
@Tag(name = "F09 Public Storefront")
class StorefrontInteractionController {
    public record InteractionRequest(
            @NotBlank @Pattern(regexp = "[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}") String interactionId,
            @NotBlank @Pattern(regexp = "CLICK|ADD_TO_CART_CLICK") String eventType,
            @NotBlank @Size(max = 200) String interactionKey,
            @Positive Integer productId) {}

    private final StorefrontInteractions interactions;
    private final RateLimits limits;

    StorefrontInteractionController(StorefrontInteractions interactions, RateLimits limits) {
        this.interactions = interactions;
        this.limits = limits;
    }

    @PostMapping("/api/storefront/{storeSlug}/interactions")
    @PreAuthorize("isAnonymous() or hasRole('END_CUSTOMER')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "recordStorefrontInteraction", summary = "Record recommendation interaction intent")
    @SecurityRequirements
    public void record(@PathVariable String storeSlug, @Valid @RequestBody InteractionRequest event,
            HttpServletRequest request) {
        limits.hit("storefront-interaction-ip:" + request.getRemoteAddr(), 120, 60);
        interactions.record(storeSlug, event);
    }
}
