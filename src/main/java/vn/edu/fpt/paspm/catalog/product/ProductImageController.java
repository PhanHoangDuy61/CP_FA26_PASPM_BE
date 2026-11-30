package vn.edu.fpt.paspm.catalog.product;

import java.util.Map;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import vn.edu.fpt.paspm.catalog.CatalogContracts.ProductView;

@RestController
public class ProductImageController {
    private final ProductImageService images;

    public ProductImageController(ProductImageService images) {
        this.images = images;
    }

    @PostMapping(path = "/api/products/{id}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('STORE_ADMIN')")
    @Operation(operationId = "uploadProductImage", summary = "Upload or replace the product image",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true),
            description = "STORE_ADMIN in the owning Store. Multipart file: PNG/JPEG, up to 2 MiB by default "
                    + "(PASPM_PRODUCT_IMAGE_MAX_BYTES), at most 4000×4000 pixels. Invalid or oversized uploads return 400.")
    public ProductView upload(@AuthenticationPrincipal Jwt jwt, @PathVariable int id,
                              @RequestParam("file") MultipartFile file) {
        return images.replace(jwt, id, file);
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<Map<String, String>> missingFile() {
        return ResponseEntity.badRequest().body(Map.of("error", "Image file is required"));
    }

    @DeleteMapping("/api/products/{id}/image")
    @PreAuthorize("hasRole('STORE_ADMIN')")
    @Operation(operationId = "deleteProductImage", summary = "Clear the product image URL",
            description = "STORE_ADMIN in the owning Store. Deletes a managed uploaded file after commit.")
    public ProductView delete(@AuthenticationPrincipal Jwt jwt, @PathVariable int id) {
        return images.remove(jwt, id);
    }

    @GetMapping(path = "/api/public/products/{productId}/images/{fileName}",
            produces = {MediaType.IMAGE_PNG_VALUE, MediaType.IMAGE_JPEG_VALUE})
    @SecurityRequirements
    @Operation(operationId = "getPublicProductImage", summary = "Read the current uploaded product image",
            description = "Anonymous GET. Serves only the current file of a non-deleted product in an ACTIVE Store.", security = {})
    public ResponseEntity<byte[]> getPublic(@PathVariable int productId, @PathVariable String fileName) {
        var stored = images.readPublic(productId, fileName);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(stored.contentType()))
                .header("Cache-Control", "public, max-age=31536000, immutable")
                .header("X-Content-Type-Options", "nosniff")
                .body(stored.content());
    }
}
