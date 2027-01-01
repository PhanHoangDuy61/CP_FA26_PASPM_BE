package vn.edu.fpt.paspm.storefront.checkout;

import static vn.edu.fpt.paspm.storefront.checkout.CheckoutContracts.*;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.security.access.prepost.PreAuthorize;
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
            @io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(type = "integer", format = "int32", defaultValue = "0", minimum = "0"))
            @RequestParam(defaultValue = "0") int page, @io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(type = "integer", format = "int32", defaultValue = "20", minimum = "1", maximum = "100"))
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String status) {
        return checkout.storeOrders(access.currentStoreId(jwt), page, pageSize, status);
    }

    @GetMapping("/orders/{orderId}")
    @PreAuthorize("hasAnyRole('STORE_ADMIN','MERCHANDISER')")
    @Operation(operationId = "getStoreOrder", summary = "Read an order in the authenticated Store",
            description = "STORE_ADMIN receives the pickup contact. MERCHANDISER receives the same order with contact null "
                    + "(DEC-20261230-02). An order of another Store returns 404.")
    public OrderDetail order(@AuthenticationPrincipal Jwt jwt, @PathVariable long orderId) {
        return checkout.getStoreOrderDetail(access.currentStoreId(jwt), orderId, access.isStoreAdmin(jwt));
    }

    @PatchMapping("/orders/{orderId}/status")
    @PreAuthorize("hasRole('STORE_ADMIN')")
    @Operation(operationId = "updateStoreOrderStatus", summary = "Move an order to its next status (Store Admin only)",
            description = "Unpaid orders: PENDING_PAYMENT -> PREPARING -> READY -> COMPLETED; COMPLETED collects payment, "
                    + "consumes the held inventory and creates one F04 sale atomically. Unpaid PENDING_PAYMENT, PREPARING "
                    + "and READY orders can be CANCELLED, which releases the hold. Paid orders: CONFIRMED -> PREPARING -> "
                    + "READY -> COMPLETED. Any other transition returns 409 ORDER_STATUS_CONFLICT; MERCHANDISER gets 403.")
    public OrderView status(@AuthenticationPrincipal Jwt jwt, @PathVariable long orderId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody OrderStatusRequest request) {
        return checkout.updateStatus(access.currentStoreId(jwt), orderId, userId(jwt),
                request.expectedVersion(), request.status(), key(idempotencyKey), request.reason(), request.note());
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
            @io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(type = "integer", format = "int32", defaultValue = "0", minimum = "0"))
            @RequestParam(defaultValue = "0") int page, @io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(type = "integer", format = "int32", defaultValue = "20", minimum = "1", maximum = "100"))
            @RequestParam(defaultValue = "20") int pageSize) {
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
