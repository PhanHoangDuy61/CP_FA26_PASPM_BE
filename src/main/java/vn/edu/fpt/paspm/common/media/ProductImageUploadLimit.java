package vn.edu.fpt.paspm.common.media;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class ProductImageUploadLimit {
    private final long maxBytes;

    public ProductImageUploadLimit(@Value("${paspm.product-image.max-bytes:2097152}") long maxBytes) {
        if (maxBytes < 1) throw new IllegalArgumentException("The product image upload limit must be positive");
        this.maxBytes = maxBytes;
    }

    public long maxBytes() {
        return maxBytes;
    }

    public String errorMessage() {
        return "Product image must be at most " + maxBytes + " bytes";
    }
}
