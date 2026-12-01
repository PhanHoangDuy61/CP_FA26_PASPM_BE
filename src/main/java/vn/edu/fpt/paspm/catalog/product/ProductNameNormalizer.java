package vn.edu.fpt.paspm.catalog.product;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Locale;

/**
 * F02 Product name key V1. Keep this normalization stable because its UTF-8 bytes are persisted and uniquely indexed.
 * A future change to these rules requires a new key version and data migration.
 */
public final class ProductNameNormalizer {
    private ProductNameNormalizer() {}

    public static String normalize(String name) {
        String unicode = Normalizer.normalize(name == null ? "" : name, Normalizer.Form.NFC);
        String compact = unicode.replaceAll("(?U)\\s+", " ").strip().toLowerCase(Locale.ROOT);
        return Normalizer.normalize(compact, Normalizer.Form.NFC);
    }

    public static byte[] key(String name) {
        return normalize(name).getBytes(StandardCharsets.UTF_8);
    }
}
