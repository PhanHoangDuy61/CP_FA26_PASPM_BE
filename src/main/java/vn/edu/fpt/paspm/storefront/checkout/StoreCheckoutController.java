package vn.edu.fpt.paspm.storefront.checkout;

import static vn.edu.fpt.paspm.storefront.checkout.CheckoutContracts.*;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.fpt.paspm.catalog.CatalogAccess;
import vn.edu.fpt.paspm.common.ApiException;

@RestController
@RequestMapping("/api/store")
public class StoreCheckoutController {
    private static final Pattern IDEMPOTENCY = Pattern.compile("[A-Za-z0-9._:-]{1,128}");
    private final CheckoutService checkout;
    private final CatalogAccess access;

    public StoreCheckoutController(CheckoutService checkout, CatalogAccess access) {
        this.checkout = checkout;
        this.access = access;
    }

    @GetMapping("/orders")
    @PreAuthorize("hasAnyRole('STORE_ADMIN','MERCHANDISER')")
    @Operation(operationId = "listStoreOrders", summary = "List orders in the authenticated Store")
    public List<OrderSummary> orders(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String status) {
        return checkout.storeOrders(access.currentStoreId(jwt), page, pageSize, status);
    }

    @GetMapping("/orders/{orderId}")
    @PreAuthorize("hasAnyRole('STORE_ADMIN','MERCHANDISER')")
    @Operation(operationId = "getStoreOrder", summary = "Read an order in the authenticated Store")
    public OrderView order(@AuthenticationPrincipal Jwt jwt, @PathVariable long orderId) {
        return checkout.getStoreOrder(access.currentStoreId(jwt), orderId);
    }

    @PatchMapping("/orders/{orderId}/status")
    @PreAuthorize("hasAnyRole('STORE_ADMIN','MERCHANDISER')")
    @Operation(operationId = "updateStoreOrderStatus", summary = "Advance fulfillment or complete payment at pickup",
            description = "Store Admin can send COMPLETED on an unpaid pending pickup order to collect payment, consume held inventory and create the F04 sale atomically.")
    public OrderView status(@AuthenticationPrincipal Jwt jwt, Authentication authentication,
            @PathVariable long orderId, @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody OrderStatusRequest request) {
        String role = authentication.getAuthorities().stream().map(a -> a.getAuthority())
                .filter(a -> a.equals("ROLE_STORE_ADMIN") || a.equals("ROLE_MERCHANDISER"))
                .map(a -> a.substring(5)).findFirst().orElseThrow(() -> new ApiException(403, "Permission denied"));
        return checkout.updateStatus(access.currentStoreId(jwt), orderId, userId(jwt), role,
                request.expectedVersion(), request.status(), key(idempotencyKey));
    }

    @GetMapping("/payments/sepay/account")
    @PreAuthorize("hasRole('STORE_ADMIN')")
    @Operation(operationId = "getStoreSepayAccount", summary = "Read this Store's receiving-account configuration")
    public PaymentAccountView account(@AuthenticationPrincipal Jwt jwt) {
        return checkout.paymentAccount(access.currentStoreId(jwt));
    }

    @PutMapping("/payments/sepay/account")
    @PreAuthorize("hasRole('STORE_ADMIN')")
    @Operation(operationId = "updateStoreSepayAccount", summary = "Configure this Store's receiving bank account")
    public PaymentAccountView account(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody PaymentAccountRequest request) {
        return checkout.putPaymentAccount(access.currentStoreId(jwt), request);
    }

    @PostMapping("/orders/{orderId}/refunds")
    @PreAuthorize("hasRole('STORE_ADMIN')")
    @Operation(operationId = "recordManualRefund", summary = "Record an auditable manual refund; no provider call")
    public RefundView refund(@AuthenticationPrincipal Jwt jwt, @PathVariable long orderId,
            @RequestHeader("Idempotency-Key") String idempotencyKey, @Valid @RequestBody RefundRequest request) {
        return checkout.refund(access.currentStoreId(jwt), orderId, userId(jwt), request, key(idempotencyKey));
    }

    @GetMapping("/payments/reconciliation")
    @PreAuthorize("hasRole('STORE_ADMIN')")
    @Operation(operationId = "listStorePaymentReconciliation", summary = "List payment exceptions assigned to this Store")
    public List<ReconciliationView> reconciliation(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int pageSize) {
        return checkout.reconciliation(access.currentStoreId(jwt), page, pageSize, false);
    }

    @PostMapping("/payments/reconciliation/{eventId}/resolve")
    @PreAuthorize("hasRole('STORE_ADMIN')")
    @Operation(operationId = "resolveStorePaymentReconciliation", summary = "Record an audit-only Store reconciliation decision")
    public void resolve(@AuthenticationPrincipal Jwt jwt, @PathVariable long eventId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody ReconciliationRequest request) {
        int storeId = access.currentStoreId(jwt);
        checkout.resolveReconciliation(storeId, (long) storeId, eventId, userId(jwt), request, key(idempotencyKey));
    }

    private static int userId(Jwt jwt) { return Integer.parseInt(jwt.getSubject()); }
    private static String key(String value) {
        if (value == null || !IDEMPOTENCY.matcher(value).matches()) {
            throw new ApiException(400, "Idempotency-Key must be 1-128 ASCII letters, digits, dot, underscore, colon or hyphen");
        }
        return value;
    }
}
