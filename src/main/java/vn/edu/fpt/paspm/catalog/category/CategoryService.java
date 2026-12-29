package vn.edu.fpt.paspm.catalog.category;

import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import org.springframework.security.oauth2.jwt.Jwt;
import vn.edu.fpt.paspm.catalog.CatalogAccess;
import vn.edu.fpt.paspm.catalog.CatalogContracts.CategoryRequest;
import vn.edu.fpt.paspm.catalog.CatalogContracts.CategoryView;
import vn.edu.fpt.paspm.catalog.CatalogLimits;
import vn.edu.fpt.paspm.common.ApiException;

@Service
public class CategoryService {
    private static final Set<String> STATUSES = Set.of("ACTIVE", "INACTIVE");
    private final CategoryRepository categories;
    private final CatalogAccess access;
    private final CatalogLimits limits;

    public CategoryService(CategoryRepository categories, CatalogAccess access, CatalogLimits limits) {
        this.categories = categories; this.access = access; this.limits = limits;
    }

    public List<CategoryView> list(Jwt jwt) { return categories.findAll(access.currentStoreId(jwt)); }

    public CategoryView get(Jwt jwt, int id) { return requireCategory(access.currentStoreId(jwt), id); }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CategoryView create(Jwt jwt, CategoryRequest request) {
        int storeId = access.currentStoreId(jwt);
        validateStatus(request.status());
        limits.lockStore(storeId);
        requireAvailableName(storeId, null, request.name());
        if ("ACTIVE".equals(request.status())) limits.requireActiveCategorySlot(storeId);
        return categories.create(storeId, request.name(), request.status());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CategoryView update(Jwt jwt, int id, CategoryRequest request) {
        int storeId = access.currentStoreId(jwt);
        validateStatus(request.status());
        limits.lockStore(storeId);
        CategoryView current = requireCategory(storeId, id);
        requireAvailableName(storeId, current, request.name());
        if (!"ACTIVE".equals(current.status()) && "ACTIVE".equals(request.status())) {
            limits.requireActiveCategorySlot(storeId);
        }
        if (!categories.update(storeId, id, request.name(), request.status())) throw missing();
        return requireCategory(storeId, id);
    }

    @Transactional
    public CategoryView updateStatus(Jwt jwt, int id, String status) {
        int storeId = access.currentStoreId(jwt);
        validateStatus(status);
        limits.lockStore(storeId);
        CategoryView current = requireCategory(storeId, id);
        if (!"ACTIVE".equals(current.status()) && "ACTIVE".equals(status)) {
            limits.requireActiveCategorySlot(storeId);
        }
        if (!categories.updateStatus(storeId, id, status)) throw missing();
        return requireCategory(storeId, id);
    }

    // The Store write lock serialises creates and renames. Preserve exact legacy names.
    private void requireAvailableName(int storeId, CategoryView current, String name) {
        if (current != null && current.name().equals(name)) return;
        String candidate = name.strip();
        for (CategoryView other : categories.findAll(storeId)) {
            if (current != null && other.id() == current.id()) continue;
            if (other.name().strip().equalsIgnoreCase(candidate)) {
                throw new ApiException(409, "This category name is already in use.", "CATEGORY_NAME_DUPLICATE");
            }
        }
    }

    private CategoryView requireCategory(int storeId, int id) {
        CategoryView category = categories.find(storeId, id);
        if (category == null) throw missing();
        return category;
    }

    private void validateStatus(String status) {
        if (status == null || !STATUSES.contains(status)) throw new ApiException(400, "Invalid category status");
    }

    private ApiException missing() { return new ApiException(404, "Category not found"); }
}
