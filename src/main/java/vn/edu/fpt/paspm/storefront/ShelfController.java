package vn.edu.fpt.paspm.storefront;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import vn.edu.fpt.paspm.common.ApiException;
import static vn.edu.fpt.paspm.storefront.StorefrontContracts.*;

@RestController
@RequestMapping("/api/storefront/{storeSlug}")
@Tag(name = "F09 Public Storefront")
public class ShelfController {
    private final ShelfService shelves;

    ShelfController(ShelfService shelves) {
        this.shelves = shelves;
    }

    @GetMapping("/category-shelves")
    @Operation(operationId = "storefrontCategoryShelves", summary = "List up to " + ShelfService.HOME_LIMIT + " public category shelves")
    @SecurityRequirements
    public List<CategoryShelf> home(@PathVariable String storeSlug) {
        return shelves.categories(storeSlug, null, null, List.of(), false);
    }

    @GetMapping("/products/{productId}/category-shelf")
    @Operation(operationId = "storefrontCategoryShelf", summary = "List other available products in this category")
    @SecurityRequirements
    public List<CategoryShelf> detail(@PathVariable String storeSlug, @PathVariable @Positive int productId,
            @RequestParam(defaultValue = "") @Size(max = 8) List<Integer> exclude,
            @RequestParam(defaultValue = "false") boolean standalone) {
        return shelves.categories(storeSlug, productId, null, exclude, standalone);
    }

    @GetMapping("/cart/category-shelf")
    @PreAuthorize("hasRole('END_CUSTOMER')")
    @Operation(operationId = "cartCategoryShelf", summary = "Rotate categories from the current cart")
    public List<CategoryShelf> cart(@PathVariable String storeSlug, @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "") @Size(max = 8) List<Integer> exclude,
            @RequestParam(defaultValue = "false") boolean standalone,
            HttpServletRequest request, HttpServletResponse response) {
        privateRead(request, response);
        return shelves.categories(storeSlug, null, Integer.valueOf(jwt.getSubject()), exclude, standalone);
    }

    @GetMapping("/products/{productId}/related-products")
    @PreAuthorize("isAnonymous() or hasRole('END_CUSTOMER')")
    @SecurityRequirements
    @Operation(operationId = "storefrontRelatedProducts", summary = "Read fallback products for this detail page")
    public List<ProductCard> detailRelated(@PathVariable String storeSlug, @PathVariable @Positive int productId,
            @AuthenticationPrincipal Jwt jwt, HttpServletRequest request, HttpServletResponse response) {
        privateRead(request, response);
        return shelves.related(storeSlug, productId, jwt == null ? null : Integer.valueOf(jwt.getSubject()));
    }

    @GetMapping("/cart/related-products")
    @PreAuthorize("hasRole('END_CUSTOMER')")
    @Operation(operationId = "cartRelatedProducts", summary = "Read fallback products for the current cart")
    public List<ProductCard> cartRelated(@PathVariable String storeSlug, @AuthenticationPrincipal Jwt jwt,
            HttpServletRequest request, HttpServletResponse response) {
        privateRead(request, response);
        return shelves.related(storeSlug, null, Integer.valueOf(jwt.getSubject()));
    }

    private static void privateRead(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        if (request.getParameterMap().containsKey("customerId")) throw new ApiException(400, "Unexpected parameter");
    }
}
