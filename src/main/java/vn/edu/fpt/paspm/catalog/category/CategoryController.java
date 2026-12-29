package vn.edu.fpt.paspm.catalog.category;

import java.util.List;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ResponseStatus;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import vn.edu.fpt.paspm.catalog.CatalogContracts.CategoryRequest;
import vn.edu.fpt.paspm.catalog.CatalogContracts.CategoryView;
import vn.edu.fpt.paspm.catalog.CatalogContracts.StatusRequest;

@RestController
@PreAuthorize("hasRole('STORE_ADMIN')")
public class CategoryController {
    private final CategoryService categories;

    public CategoryController(CategoryService categories) { this.categories = categories; }

    @Operation(operationId = "listCategories", summary = "List categories for the authenticated Store")
    @GetMapping("/api/categories")
    @PreAuthorize("hasAnyRole('STORE_ADMIN','MERCHANDISER')")
    public List<CategoryView> list(@AuthenticationPrincipal Jwt jwt) { return categories.list(jwt); }

    @Operation(operationId = "getCategory", summary = "Get a Store category")
    @GetMapping("/api/categories/{id}")
    @PreAuthorize("hasAnyRole('STORE_ADMIN','MERCHANDISER')")
    public CategoryView get(@AuthenticationPrincipal Jwt jwt, @PathVariable int id) { return categories.get(jwt, id); }

    @Operation(operationId = "createCategory", summary = "Create a category in the authenticated Store",
            description = "A Store may have at most 30 ACTIVE categories. Creating ACTIVE at capacity returns 409 CATEGORY_ACTIVE_LIMIT_EXCEEDED. Duplicate names in this Store return CATEGORY_NAME_DUPLICATE.")
    @ApiResponse(responseCode = "409",
            description = "Creating an ACTIVE category when the Store already has 30 ACTIVE categories returns {code: CATEGORY_ACTIVE_LIMIT_EXCEEDED, error}. INACTIVE categories do not count. Duplicate names in this Store return CATEGORY_NAME_DUPLICATE.")
    @PostMapping("/api/categories")
    @ResponseStatus(HttpStatus.CREATED)
    public CategoryView create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CategoryRequest request) {
        return categories.create(jwt, request);
    }

    @Operation(operationId = "updateCategory", summary = "Update a Store category",
            description = "Activating an INACTIVE category when the Store already has 30 ACTIVE categories returns 409 CATEGORY_ACTIVE_LIMIT_EXCEEDED. Deactivation remains allowed. Duplicate names in this Store return CATEGORY_NAME_DUPLICATE.")
    @ApiResponse(responseCode = "409",
            description = "Changing an INACTIVE category to ACTIVE when the Store already has 30 ACTIVE categories returns {code: CATEGORY_ACTIVE_LIMIT_EXCEEDED, error}. Duplicate names in this Store return CATEGORY_NAME_DUPLICATE.")
    @PutMapping("/api/categories/{id}")
    public CategoryView update(@AuthenticationPrincipal Jwt jwt, @PathVariable int id,
                               @Valid @RequestBody CategoryRequest request) {
        return categories.update(jwt, id, request);
    }

    @Operation(operationId = "updateCategoryStatus", summary = "Activate or deactivate a Store category",
            description = "A Store may have at most 30 ACTIVE categories. Activation at capacity returns 409 CATEGORY_ACTIVE_LIMIT_EXCEEDED; deactivation is allowed.")
    @ApiResponse(responseCode = "409",
            description = "Activating a category when the Store already has 30 ACTIVE categories returns {code: CATEGORY_ACTIVE_LIMIT_EXCEEDED, error}; deactivation is always allowed.")
    @PatchMapping("/api/categories/{id}/status")
    public CategoryView updateStatus(@AuthenticationPrincipal Jwt jwt, @PathVariable int id,
                                     @Valid @RequestBody StatusRequest request) {
        return categories.updateStatus(jwt, id, request.status());
    }
}
