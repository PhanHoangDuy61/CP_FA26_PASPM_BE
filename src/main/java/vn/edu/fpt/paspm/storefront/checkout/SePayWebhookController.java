package vn.edu.fpt.paspm.storefront.checkout;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.bind.annotation.*;
import vn.edu.fpt.paspm.common.ApiException;

@RestController
@RequestMapping("/api/webhooks/sepay")
public class SePayWebhookController {
    private final CheckoutService checkout;
    private final SePayConfig config;
    private final ObjectMapper json = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    public SePayWebhookController(CheckoutService checkout, SePayConfig config) {
        this.checkout = checkout;
        this.config = config;
    }

    @PostMapping
    @Operation(operationId = "receiveSepayWebhook", summary = "Receive signed SePay transfer")
    public Map<String, Boolean> receive(
            @RequestHeader(value = "X-SePay-Timestamp", required = false) String timestamp,
            @RequestHeader(value = "X-SePay-Signature", required = false) String signature,
            @RequestBody(required = false) byte[] body) throws GeneralSecurityException {
        config.requireReady();
        if (body == null || body.length > 65536) throw invalid();
        if (timestamp == null || !timestamp.matches("[0-9]{10}")
                || Math.abs(Instant.now().getEpochSecond() - Long.parseLong(timestamp)) > 300
                || signature == null || !signature.matches("sha256=[0-9a-fA-F]{64}")) throw unauthorized();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(config.secret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update((timestamp + ".").getBytes(StandardCharsets.US_ASCII));
        if (!MessageDigest.isEqual(mac.doFinal(body), HexFormat.of().parseHex(signature.substring(7))))
            throw unauthorized();

        JsonNode data;
        try {
            data = json.readTree(body);
        } catch (java.io.IOException ex) {
            throw invalid();
        }
        if (data == null || !data.isObject()) throw invalid();
        var id = data.path("id");
        var amount = data.path("transferAmount");
        if (!id.isIntegralNumber() || !id.canConvertToLong() || id.longValue() <= 0
                || !amount.isNumber() || amount.decimalValue().signum() <= 0
                || amount.decimalValue().stripTrailingZeros().scale() > 0
                || amount.decimalValue().compareTo(java.math.BigDecimal.TEN.pow(22)) >= 0) throw invalid();
        String number = data.path("accountNumber").textValue();
        String gateway = data.path("gateway").textValue();
        if (number == null || number.isBlank() || number.length() > 64 || gateway == null) throw invalid();
        var receiver = config.resolve(gateway, number);
        String direction = switch (data.path("transferType").asText("")) {
            case "in" -> "INCOMING";
            case "out" -> "OUTGOING";
            default -> "UNKNOWN";
        };
        String code = data.path("code").asText("");
        if (!code.matches(config.prefix() + "[A-F0-9]{16}")) code = null;
        var transfer = new CheckoutService.VerifiedTransfer(config.mode() + "-" + id.asText(), direction,
                receiver == null ? null : receiver.bank(), number, code, amount.decimalValue(),
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body)));
        try {
            checkout.receiveTransfer(transfer, receiver);
        } catch (DuplicateKeyException concurrentDelivery) {
            if (!checkout.recorded(transfer.providerTransactionId())) throw concurrentDelivery;
        }
        return Map.of("success", true);
    }

    private static ApiException invalid() { return new ApiException(400, "Invalid SePay payload"); }
    private static ApiException unauthorized() { return new ApiException(401, "Invalid SePay signature"); }
}
