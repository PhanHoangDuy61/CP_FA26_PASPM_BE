package vn.edu.fpt.paspm.common;

import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mail.MailException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import vn.edu.fpt.paspm.catalog.product.ProductDeleteBlockedException;
import vn.edu.fpt.paspm.catalog.product.ProductNameConfirmationRequiredException;
import vn.edu.fpt.paspm.common.media.ProductImageUploadLimit;

@RestControllerAdvice
public class ApiError {
    private final ProductImageUploadLimit productImage;

    public ApiError(ProductImageUploadLimit productImage) {
        this.productImage = productImage;
    }

    @ExceptionHandler(UnsupportedScoringVersion.class)
    public ResponseEntity<Map<String,String>> unsupportedVersion(UnsupportedScoringVersion exception) {
        org.slf4j.LoggerFactory.getLogger(ApiError.class).error("Stored scoring model is unsupported",exception);
        return ResponseEntity.status(exception.status()).body(Map.of("code",UnsupportedScoringVersion.CODE,"error",exception.getMessage()));
    }

    @ExceptionHandler(ProductNameConfirmationRequiredException.class)
    public ResponseEntity<Map<String, Object>> productNameConfirmation(
            ProductNameConfirmationRequiredException exception) {
        return ResponseEntity.status(exception.status()).body(Map.of(
                "code", ProductNameConfirmationRequiredException.CODE,
                "error", exception.getMessage(),
                "confirmWith", "confirmSimilarName=true"));
    }

    @ExceptionHandler(ProductDeleteBlockedException.class)
    public ResponseEntity<Map<String, Object>> productDeleteBlocked(ProductDeleteBlockedException exception) {
        return ResponseEntity.status(exception.status()).body(Map.of(
                "code", exception.code(),
                "error", exception.getMessage(),
                "reason", exception.reason(),
                "sellableQuantity", exception.sellableQuantity(),
                "campaigns", exception.campaigns()));
    }

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, String>> api(ApiException exception) {
        return ResponseEntity.status(exception.status())
                .body(exception.code() == null
                        ? Map.of("error", exception.getMessage())
                        : Map.of("error", exception.getMessage(), "code", exception.code()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> invalidFields(MethodArgumentNotValidException exception) {
        var errors = exception.getBindingResult().getFieldErrors().stream()
                .map(error -> Map.of("field", error.getField(), "message", safeMessage(error)))
                .distinct().toList();
        return ResponseEntity.badRequest().body(Map.of("error", "Invalid request fields",
                "code", "VALIDATION_ERROR", "fieldErrors", errors));
    }

    private static String safeMessage(org.springframework.validation.FieldError error) {
        // Never interpolate rejected input, including passwords and OTPs.
        return switch (String.valueOf(error.getCode())) {
            case "NotBlank", "NotNull", "NotEmpty" -> "This field is required.";
            case "Email" -> "Enter a valid email address.";
            case "Size" -> "Length is outside the allowed range.";
            case "Positive" -> "Must be greater than zero.";
            case "PositiveOrZero" -> "Must be zero or greater.";
            case "Pattern" -> switch (error.getField()) {
                case "password", "newPassword" -> "Use 12-72 characters with uppercase, lowercase and a digit.";
                default -> "Invalid format.";
            };
            default -> "Invalid value.";
        };
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> input(Exception exception) {
        return ResponseEntity.badRequest()
                .body(Map.of("error", "Invalid request fields"));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, String>> conflict(Exception exception) {
        return ResponseEntity.status(409)
                .body(Map.of("error", "Resource already exists or violates a data constraint"));
    }

    @ExceptionHandler(MailException.class)
    public ResponseEntity<Map<String, String>> mail(Exception exception) {
        return ResponseEntity.status(503)
                .body(Map.of("error", "Email delivery unavailable; retry later"));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, String>> uploadTooLarge(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if ("POST".equals(request.getMethod()) && path.matches("/api/products/[^/]+/image")) {
            return ResponseEntity.badRequest().body(Map.of("error", productImage.errorMessage()));
        }
        return ResponseEntity.status(413)
                .body(Map.of("error", "Uploaded file exceeds the 5 MiB limit"));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, String>> denied(Exception exception) {
        return ResponseEntity.status(403)
                .body(Map.of("error", "Forbidden"));
    }
}
