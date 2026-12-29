package vn.edu.fpt.paspm.storefront;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;
import vn.edu.fpt.paspm.common.ApiException;

@Component
class InteractionKeys {
    private static final byte[] DOMAIN = "PASPM/F09/interaction/v1:".getBytes(StandardCharsets.UTF_8);
    private static final Base64.Encoder ENCODE = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODE = Base64.getUrlDecoder();

    enum BlockType {
        BANNER, BUNDLE, CROSS_SELL, FBT, FOR_YOU, BUY_AGAIN;
        boolean suggestion() { return this == FOR_YOU || this == BUY_AGAIN; }
    }

    // The signed numeric slot identifies a layout block or, for a suggestion, the exact product.
    record Context(int storeId, long campaignId, long layoutId, long layoutVersion, BlockType type, int blockNo) {}

    private final SecretKeySpec signingKey;

    InteractionKeys(SecretKeySpec signingKey) {
        this.signingKey = signingKey;
    }

    String issue(Context context) {
        String contents = context.storeId() + ":" + context.campaignId() + ":" + context.layoutId() + ":"
                + context.layoutVersion() + ":" + context.type() + ":" + context.blockNo();
        byte[] payload = contents.getBytes(StandardCharsets.UTF_8);
        return ENCODE.encodeToString(payload) + "." + ENCODE.encodeToString(sign(payload));
    }

    Context read(String key) {
        try {
            String[] segments = key.split("\\.", -1);
            if (segments.length != 2) throw unavailable();
            byte[] payload = DECODE.decode(segments[0]);
            if (!MessageDigest.isEqual(sign(payload), DECODE.decode(segments[1]))) throw unavailable();
            String[] fields = new String(payload, StandardCharsets.UTF_8).split(":");
            if (fields.length != 6) throw unavailable();
            Context context = new Context(Integer.parseInt(fields[0]), Long.parseLong(fields[1]), Long.parseLong(fields[2]),
                    Long.parseLong(fields[3]), BlockType.valueOf(fields[4]), Integer.parseInt(fields[5]));
            if (!key.equals(issue(context))) throw unavailable();
            return context;
        } catch (IllegalArgumentException exception) {
            throw unavailable();
        }
    }

    private byte[] sign(byte[] payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(signingKey);
            mac.update(DOMAIN);
            return mac.doFinal(payload);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Cannot sign storefront interaction keys", exception);
        }
    }

    static ApiException unavailable() {
        return new ApiException(404, "Recommendation interaction context not found");
    }
}
