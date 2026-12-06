package vn.edu.fpt.paspm.storefront.checkout;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.HexFormat;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.storefront.checkout.CheckoutService.VerifiedTransfer;

@RestController
@RequestMapping("/api/webhooks/sepay")
public class SePayWebhookController {
    private static final int MAX_BODY_BYTES = 16 * 1024;
    private static final long MAX_SIGNATURE_AGE_SECONDS = 300;
    private static final Pattern UNIX_TIMESTAMP = Pattern.compile("[0-9]{1,12}");
    private static final Pattern TRANSFER_REFERENCE =
            Pattern.compile("(?<![A-Za-z0-9._:-])(F12-[1-9][0-9]*-[A-F0-9]{8})(?![A-Za-z0-9._:-])");
    private static final Set<String> PAYLOAD_FIELDS = Set.of(
            "id", "gateway", "transactionDate", "accountNumber", "subAccount", "code",
            "content", "transferType", "description", "transferAmount", "accumulated", "referenceCode");
    private static final DateTimeFormatter TRANSACTION_DATE =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT);

    private final CheckoutService checkout;
    private final ObjectMapper objectMapper;
    private final String webhookSecret;

    public SePayWebhookController(CheckoutService checkout, ObjectMapper objectMapper,
            @Value("${paspm.sepay.webhook-secret:}") String webhookSecret) {
        this.checkout = checkout;
        this.objectMapper = objectMapper;
        this.webhookSecret = webhookSecret;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "receiveSepayWebhook",
            summary = "Receive an authenticated SePay HMAC-SHA256 webhook",
            description = "Verifies X-SePay-Signature over the raw JSON body with the signed Unix timestamp.",
            security = {},
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    required = true, content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = SePayWebhookPayload.class))))
    @SecurityRequirements
    public ResponseEntity<WebhookAcknowledgement> receive(
            @Parameter(name = "X-SePay-Signature", in = ParameterIn.HEADER, required = true,
                    description = "sha256={hex HMAC-SHA256} over {timestamp}.{raw body}")
            @RequestHeader(value = "X-SePay-Signature", required = false) String signature,
            @Parameter(name = "X-SePay-Timestamp", in = ParameterIn.HEADER, required = true,
                    description = "Unix timestamp in seconds; requests older than five minutes are rejected")
            @RequestHeader(value = "X-SePay-Timestamp", required = false) String timestamp,
            HttpServletRequest request) {
        if (webhookSecret.isBlank()) {
            throw new ApiException(503, "SePay webhook authentication is not configured");
        }
        byte[] rawBody = readRawBody(request);
        verifySignature(rawBody, signature, timestamp);

        JsonNode payload;
        try {
            payload = objectMapper.readTree(rawBody);
        } catch (IOException exception) {
            throw invalidPayload();
        }
        VerifiedPayload transfer = parsePayload(payload);
        String payloadHash = sha256(rawBody);
        checkout.processVerifiedTransfer(new VerifiedTransfer(
                Long.toString(transfer.id()), transfer.direction(), transfer.gateway(),
                transfer.accountNumber(), transfer.transferReference(), transfer.amount(), payloadHash));
        return ResponseEntity.ok(new WebhookAcknowledgement(true));
    }

    private static byte[] readRawBody(HttpServletRequest request) {
        try {
            byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
            if (body.length == 0 || body.length > MAX_BODY_BYTES) {
                throw invalidPayload();
            }
            return body;
        } catch (IOException exception) {
            throw invalidPayload();
        }
    }

    private void verifySignature(byte[] rawBody, String signature, String timestamp) {
        if (signature == null || timestamp == null || !UNIX_TIMESTAMP.matcher(timestamp).matches()) {
            throw invalidAuthentication();
        }
        long signedAt;
        try {
            signedAt = Long.parseLong(timestamp);
        } catch (NumberFormatException exception) {
            throw invalidAuthentication();
        }
        if (Math.abs(Instant.now().getEpochSecond() - signedAt) > MAX_SIGNATURE_AGE_SECONDS) {
            throw invalidAuthentication();
        }

        byte[] expected;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] signedContent = new byte[timestamp.length() + 1 + rawBody.length];
            byte[] prefix = (timestamp + ".").getBytes(StandardCharsets.US_ASCII);
            System.arraycopy(prefix, 0, signedContent, 0, prefix.length);
            System.arraycopy(rawBody, 0, signedContent, prefix.length, rawBody.length);
            expected = ("sha256=" + HexFormat.of().formatHex(mac.doFinal(signedContent)))
                    .getBytes(StandardCharsets.US_ASCII);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", exception);
        }
        if (!MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.US_ASCII))) {
            throw invalidAuthentication();
        }
    }

    private static VerifiedPayload parsePayload(JsonNode payload) {
        if (payload == null || !payload.isObject()) {
            throw invalidPayload();
        }
        payload.fieldNames().forEachRemaining(field -> {
            if (!PAYLOAD_FIELDS.contains(field)) {
                throw invalidPayload();
            }
        });

        long id = requiredLong(payload, "id");
        long amount = requiredLong(payload, "transferAmount");
        String gateway = requiredText(payload, "gateway", 32);
        String transactionDate = requiredText(payload, "transactionDate", 32);
        String accountNumber = requiredText(payload, "accountNumber", 64);
        String transferType = requiredText(payload, "transferType", 8);
        String code = optionalText(payload, "code", 128);
        String content = optionalText(payload, "content", 4096);
        optionalText(payload, "subAccount", 256);
        optionalText(payload, "description", 4096);
        optionalText(payload, "referenceCode", 255);
        optionalLong(payload, "accumulated");
        if (id <= 0 || amount <= 0) {
            throw invalidPayload();
        }
        try {
            LocalDateTime.parse(transactionDate, TRANSACTION_DATE);
        } catch (DateTimeParseException exception) {
            throw invalidPayload();
        }

        String direction = switch (transferType) {
            case "in" -> "INCOMING";
            case "out" -> "OUTGOING";
            default -> throw invalidPayload();
        };
        return new VerifiedPayload(id, direction, gateway, accountNumber,
                findTransferReference(code, content), BigDecimal.valueOf(amount));
    }

    private static String findTransferReference(String code, String content) {
        if (code != null && isTransferReference(code)) {
            return code;
        }
        if (content == null) {
            return null;
        }
        Matcher matcher = TRANSFER_REFERENCE.matcher(content);
        String match = null;
        while (matcher.find()) {
            if (match != null && !match.equals(matcher.group(1))) {
                return null;
            }
            match = matcher.group(1);
        }
        return match;
    }

    private static boolean isTransferReference(String value) {
        return TRANSFER_REFERENCE.matcher(value).matches();
    }

    private static long requiredLong(JsonNode payload, String field) {
        JsonNode value = payload.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) {
            throw invalidPayload();
        }
        return value.longValue();
    }

    private static void optionalLong(JsonNode payload, String field) {
        JsonNode value = payload.get(field);
        if (value != null && !value.isNull() && (!value.isIntegralNumber() || !value.canConvertToLong())) {
            throw invalidPayload();
        }
    }

    private static String requiredText(JsonNode payload, String field, int maxLength) {
        String value = optionalText(payload, field, maxLength);
        if (value == null || value.isBlank()) {
            throw invalidPayload();
        }
        return value;
    }

    private static String optionalText(JsonNode payload, String field, int maxLength) {
        JsonNode value = payload.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual() || value.textValue().length() > maxLength) {
            throw invalidPayload();
        }
        return value.textValue();
    }

    private static String sha256(byte[] rawBody) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(rawBody));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static ApiException invalidAuthentication() {
        return new ApiException(401, "Invalid SePay webhook authentication");
    }

    private static ApiException invalidPayload() {
        return new ApiException(400, "Invalid SePay webhook payload");
    }

    public record WebhookAcknowledgement(boolean success) {}
    @Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE,
            requiredProperties = {"id", "transactionDate", "gateway", "accountNumber", "transferType", "transferAmount"})
    public record SePayWebhookPayload(
            @Schema(description = "Positive SePay transaction ID", example = "70001") Long id,
            @Schema(description = "Bank gateway name", example = "MBBank") String gateway,
            @Schema(description = "Bank transaction time, Asia/Ho_Chi_Minh", example = "2026-12-04 21:33:41")
            String transactionDate,
            @Schema(description = "Receiving bank account number") String accountNumber,
            @Schema(description = "Virtual-account identifier; may be empty") String subAccount,
            @Schema(description = "SePay payment code; may be null") String code,
            @Schema(description = "Original bank transfer content") String content,
            @Schema(description = "in or out", example = "in") String transferType,
            @Schema(description = "Bank-provided transaction description") String description,
            @Schema(description = "Positive integer VND amount", example = "200000") Long transferAmount,
            @Schema(description = "Accumulated balance, may be zero") Long accumulated,
            @Schema(description = "Bank transaction reference, not the F12 transfer reference") String referenceCode) {}
    private record VerifiedPayload(long id, String direction, String gateway, String accountNumber,
            String transferReference, BigDecimal amount) {}
}
