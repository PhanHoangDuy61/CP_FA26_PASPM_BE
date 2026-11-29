package vn.edu.fpt.paspm.catalog.product;

import java.io.IOException;
import java.nio.file.NoSuchFileException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import vn.edu.fpt.paspm.catalog.CatalogAccess;
import vn.edu.fpt.paspm.catalog.CatalogContracts.ProductView;
import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.common.media.ImageUploadSupport;
import vn.edu.fpt.paspm.common.media.LocalMediaStorage;
import vn.edu.fpt.paspm.common.media.MediaStorage;
import vn.edu.fpt.paspm.common.media.ProductImageUploadLimit;

@Service
public class ProductImageService {
    private static final Logger logger = LoggerFactory.getLogger(ProductImageService.class);

    private final ProductRepository products;
    private final CatalogAccess access;
    private final MediaStorage media;
    private final ProductImageUploadLimit limit;

    public ProductImageService(ProductRepository products, CatalogAccess access, MediaStorage media,
                               ProductImageUploadLimit limit) {
        this.products = products;
        this.access = access;
        this.media = media;
        this.limit = limit;
    }

    @Transactional
    public ProductView replace(Jwt jwt, int id, MultipartFile upload) {
        int storeId = access.currentStoreId(jwt);
        var previous = products.lockImage(storeId, id).orElseThrow(ProductService::missing);
        if (upload == null || upload.isEmpty()) throw new ApiException(400, "Image file is required");
        if (upload.getSize() > limit.maxBytes()) throw new ApiException(400, limit.errorMessage());
        byte[] bytes;
        try {
            bytes = upload.getBytes();
        } catch (IOException exception) {
            throw new ApiException(400, "Unable to read the uploaded image");
        }
        String extension = ImageUploadSupport.validate(bytes);
        String fileName;
        try {
            fileName = media.put(folder(id), bytes, extension);
        } catch (IOException exception) {
            logger.warn("Product image write failed ({})", exception.getClass().getSimpleName());
            throw new ApiException(503, "Media storage unavailable");
        }
        ImageUploadSupport.afterCompletion(
                () -> deleteQuietly(id, uploadedFileName(id, previous.url())),
                () -> deleteQuietly(id, fileName));
        return updateImage(storeId, id, urlPrefix(id) + fileName);
    }

    @Transactional
    public ProductView remove(Jwt jwt, int id) {
        int storeId = access.currentStoreId(jwt);
        var previous = products.lockImage(storeId, id).orElseThrow(ProductService::missing);
        if (previous.url() == null) return products.find(storeId, id);
        removeAfterCommit(id, previous.url());
        return updateImage(storeId, id, null);
    }

    private ProductView updateImage(int storeId, int id, String url) {
        if (!products.updateImage(storeId, id, url)) throw ProductService.missing();
        return products.find(storeId, id);
    }

    void removeAfterCommit(int id, String url) {
        String fileName = uploadedFileName(id, url);
        if (fileName != null) {
            ImageUploadSupport.afterCompletion(() -> deleteQuietly(id, fileName), () -> {});
        }
    }

    @Transactional(readOnly = true)
    public MediaStorage.StoredMedia readPublic(int id, String fileName) {
        if (!LocalMediaStorage.isFileName(fileName)
                || !(urlPrefix(id) + fileName).equals(products.publicImageUrl(id))) throw missingImage();
        try {
            return media.get(folder(id), fileName);
        } catch (NoSuchFileException exception) {
            throw missingImage();
        } catch (IOException exception) {
            logger.warn("Product image read failed ({})", exception.getClass().getSimpleName());
            throw new ApiException(503, "Media storage unavailable");
        }
    }

    private static ApiException missingImage() {
        return new ApiException(404, "Product image not found");
    }

    private static String folder(int id) {
        return "products/" + id;
    }

    private static String urlPrefix(int id) {
        return "/api/public/products/" + id + "/images/";
    }

    static boolean isUploadedUrl(int id, String url) {
        return uploadedFileName(id, url) != null;
    }

    private static String uploadedFileName(int id, String url) {
        String prefix = urlPrefix(id);
        if (url == null || !url.startsWith(prefix)) return null;
        String name = url.substring(prefix.length());
        return LocalMediaStorage.isFileName(name) ? name : null;
    }

    private void deleteQuietly(int id, String fileName) {
        if (fileName == null) return;
        try {
            media.delete(folder(id), fileName);
        } catch (IOException | RuntimeException exception) {
            logger.warn("Product image cleanup failed ({})", exception.getClass().getSimpleName());
        }
    }
}
