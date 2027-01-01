package vn.edu.fpt.paspm.storefront.checkout;

import static vn.edu.fpt.paspm.storefront.checkout.CheckoutContracts.*;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.fpt.paspm.common.ApiException;

@RestController
@RequestMapping("/api/storefront/{storeSlug}/checkout")
@PreAuthorize("hasRole('END_CUSTOMER')")
public class CustomerCheckoutController {
    private static final Pattern IDEMPOTENCY = Pattern.compile("[A-Za-z0-9._:-]{1,128}");
    private final CheckoutService checkout;

    public CustomerCheckoutController(CheckoutService checkout) {
        this.checkout = checkout;
    }

    @GetMapping("/payment-methods")
    @Operation(operationId = "listCheckoutPaymentMethods")
    public List<String> methods(@PathVariable String storeSlug) {
        return checkout.methods(storeSlug);
    }

    @PostMapping("/quotes")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "createCheckoutQuote", summary = "Create a five-minute server-priced checkout quote")
    public QuoteView quote(@AuthenticationPrincipal Jwt jwt, @PathVariable String storeSlug) {
        return checkout.createQuote(storeSlug, customerId(jwt));
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(PickupContact.InvalidContact.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ContactError invalidContact(PickupContact.InvalidContact error) {
        return new ContactError(error.getMessage(), error.errors);
    }

    @PostMapping("/orders")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Invalid request or pickup contact",
            content = @io.swagger.v3.oas.annotations.media.Content(mediaType = "application/json", schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = ContactError.class)))
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "createCheckoutOrder", summary = "Create an order from a confirmed quote",
            description = "Holds sellable batches FEFO (DEC-20261219-02): earliest expiry date, then oldest receipt, then lowest batch ID; "
                    + "batches without an expiry date last; expired and BLOCKED batches are never held. The hold lasts at most 15 minutes "
                    + "and ends at the expiry-day boundary of the earliest-expiring held batch.")
    public OrderView createOrder(@AuthenticationPrincipal Jwt jwt, @PathVariable String storeSlug,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {
        return checkout.createOrder(storeSlug, customerId(jwt), key(idempotencyKey), request.quoteId(),
                request.paymentMethod(), PickupContact.parse(request.contact()));
    }

    @GetMapping("/orders")
    @Operation(operationId = "listCustomerOrders", summary = "List the authenticated customer's Store orders")
    public List<OrderSummary> orders(@AuthenticationPrincipal Jwt jwt, @PathVariable String storeSlug,
            @io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(type = "integer", format = "int32", defaultValue = "0", minimum = "0"))
            @RequestParam(defaultValue = "0") int page, @io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(type = "integer", format = "int32", defaultValue = "20", minimum = "1", maximum = "100"))
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(defaultValue = "ALL") String filter) {
        return checkout.customerOrders(storeSlug, customerId(jwt), page, pageSize, filter);
    }

    @GetMapping("/orders/{orderId}")
    @Operation(operationId = "getCustomerOrder", summary = "Read an order owned by the authenticated customer")
    public OrderDetail order(@AuthenticationPrincipal Jwt jwt, @PathVariable String storeSlug,
            @PathVariable long orderId) {
        return checkout.getCustomerOrderDetail(storeSlug, customerId(jwt), orderId);
    }

    @GetMapping("/orders/{orderId}/payment")
    @Operation(operationId = "getCustomerOrderPayment", summary = "Read order payment and active transfer instructions")
    public PaymentView payment(@AuthenticationPrincipal Jwt jwt, @PathVariable String storeSlug,
            @PathVariable long orderId) {
        return checkout.payment(storeSlug, customerId(jwt), orderId);
    }

    @PostMapping("/orders/{orderId}/payment-attempts")
    @Operation(operationId = "createCustomerPaymentAttempt", summary = "Create or reuse a SePay transfer")

    public PaymentView attempt(@AuthenticationPrincipal Jwt jwt, @PathVariable String storeSlug,
            @PathVariable long orderId, @RequestHeader("Idempotency-Key") String idempotencyKey) {
        return checkout.onlineAttempt(storeSlug, customerId(jwt), orderId, key(idempotencyKey));
    }

    @PostMapping("/orders/{orderId}/cancel")
    @Operation(operationId = "cancelCustomerOrder", summary = "Cancel an unpaid order")
    public OrderView cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable String storeSlug,
            @PathVariable long orderId, @RequestHeader("Idempotency-Key") String idempotencyKey) {
        return checkout.cancel(storeSlug, customerId(jwt), orderId, key(idempotencyKey));
    }

    private static int customerId(Jwt jwt) {
        return Integer.parseInt(jwt.getSubject());
    }

    private static String key(String value) {
        if (value == null || !IDEMPOTENCY.matcher(value).matches()) {
            throw new ApiException(400, "Idempotency-Key must be 1-128 ASCII letters, digits, dot, underscore, colon or hyphen");
        }
        return value;
    }
}
