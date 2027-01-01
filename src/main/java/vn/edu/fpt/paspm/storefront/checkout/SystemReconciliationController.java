package vn.edu.fpt.paspm.storefront.checkout;

import static vn.edu.fpt.paspm.storefront.checkout.CheckoutContracts.ReconciliationRequest;
import static vn.edu.fpt.paspm.storefront.checkout.CheckoutContracts.ReconciliationView;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.fpt.paspm.common.ApiException;

@RestController
@RequestMapping("/api/system/payments/reconciliation")
@PreAuthorize("hasRole('SYSTEM_ADMIN')")
public class SystemReconciliationController {
    private static final Pattern IDEMPOTENCY = Pattern.compile("[A-Za-z0-9._:-]{1,128}");
    private final CheckoutService checkout;

    public SystemReconciliationController(CheckoutService checkout) {
        this.checkout = checkout;
    }

    @GetMapping
    @Operation(operationId = "listUnassignedPaymentReconciliation", summary = "List payment exceptions not assigned to a Store")
    public List<ReconciliationView> list(@io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(type = "integer", format = "int32", defaultValue = "0", minimum = "0"))
            @RequestParam(defaultValue = "0") int page,
            @io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(type = "integer", format = "int32", defaultValue = "20", minimum = "1", maximum = "100"))
            @RequestParam(defaultValue = "20") int pageSize) {
        return checkout.reconciliation(0, page, pageSize, true);
    }

    @PostMapping("/{eventId}/resolve")
    @Operation(operationId = "resolveUnassignedPaymentReconciliation", summary = "Record an audit-only decision for an unassigned event")
    public void resolve(@AuthenticationPrincipal Jwt jwt, @PathVariable long eventId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody ReconciliationRequest request) {
        if (idempotencyKey == null || !IDEMPOTENCY.matcher(idempotencyKey).matches()) {
            throw new ApiException(400, "Invalid Idempotency-Key");
        }
        checkout.resolveReconciliation(0, null, eventId, Integer.parseInt(jwt.getSubject()), request, idempotencyKey);
    }
}
