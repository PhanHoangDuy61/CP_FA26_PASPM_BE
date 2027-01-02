package vn.edu.fpt.paspm.storefront.checkout;

import vn.edu.fpt.paspm.notification.Inbox;
import static vn.edu.fpt.paspm.notification.Notice.*;
import static vn.edu.fpt.paspm.storefront.checkout.CheckoutContracts.*;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.storefront.StorefrontRepository;
import vn.edu.fpt.paspm.storefront.StorefrontRepository.StoreRow;
import vn.edu.fpt.paspm.storefront.cart.CartContracts.CartLineState;
import vn.edu.fpt.paspm.storefront.cart.CartContracts.CartLineView;
import vn.edu.fpt.paspm.storefront.cart.CartContracts.CartView;
import vn.edu.fpt.paspm.storefront.cart.CartService;

@Service
public class CheckoutService {
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final int QUOTE_SECONDS = 300;
    private static final int RESERVATION_SECONDS = 900;

    @org.springframework.beans.factory.annotation.Autowired
    private SePayConfig sepay;
    private static final String ONLINE = "SEPAY_TRANSFER";
    private static final String PICKUP = "PAY_AT_PICKUP";

    public List<String> methods(String slug) {
        int id = requireStore(slug).id();
        return sepay.accepts(id, account(id)) ? List.of(PICKUP, ONLINE) : List.of(PICKUP);
    }

    private void requireOnline(int id) {
        if (!sepay.accepts(id, account(id))) {
            throw new ApiException(503, "SePay unavailable", "SEPAY_DISABLED");
        }
    }

    private void lockOrder(int store, int customer, long order) {
        jdbc.queryForList("SELECT order_id FROM customer_order WHERE store_id=? AND customer_user_id=? AND order_id=? FOR UPDATE",
                store, customer, order);
    }

    private final Inbox inbox;
    private final JdbcTemplate jdbc;
    private final CartService carts;
    private final StorefrontRepository storefront;
    private final ZoneId storeZone;

    public CheckoutService(JdbcTemplate jdbc, CartService carts, StorefrontRepository storefront,
            @org.springframework.beans.factory.annotation.Value("${paspm.store-time-zone:Asia/Ho_Chi_Minh}")
            String storeTimeZone) {
        this.jdbc = jdbc; this.inbox = new Inbox(jdbc);
        this.carts = carts;
        this.storefront = storefront;
        this.storeZone = ZoneId.of(storeTimeZone);
    }

    @Transactional
    public QuoteView createQuote(String slug, int customerId) {
        StoreRow store = requireStore(slug);
        CartView cart = carts.get(slug, customerId);
        if (cart.cartId() == null || cart.items().isEmpty() || cart.subtotal() == null) {
            throw new ApiException(409, "Cart has no payable items", "EMPTY_CHECKOUT_CART");
        }
        for (var item : cart.items()) {
            if (item.state() != CartLineState.AVAILABLE || item.unitPrice() == null || item.lineTotal() == null) {
                throw new ApiException(409, "Cart contains an unavailable item", "CHECKOUT_ITEM_UNAVAILABLE");
            }
        }
        Instant now = Instant.now();
        Instant expires = now.plusSeconds(QUOTE_SECONDS);
        long quoteId = insert("""
                INSERT INTO checkout_quote(store_id,customer_user_id,cart_id,cart_version,subtotal,savings,
                    total_amount,quoted_at,expires_at)
                VALUES (?,?,?,?,?,?,?,?,?)
                """, "quote_id", store.id(), customerId, cart.cartId(), cart.version(), cart.subtotal(),
                cart.savings(), cart.subtotal(), timestamp(now), timestamp(expires));
        for (var item : cart.items()) {
            jdbc.update("""
                    INSERT INTO checkout_quote_item(store_id,quote_id,product_id,product_name,quantity,
                        unit_price,discount_amount,line_total)
                    VALUES (?,?,?,?,?,?,?,?)
                    """, store.id(), quoteId, item.productId(), item.name(), item.quantity(),
                    item.unitPrice(), item.discountAmount(), item.lineTotal());
        }
        return quote(store.id(), customerId, quoteId);
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public OrderView createOrder(String slug, int customerId, String idempotencyKey, long quoteId,
            String method, PickupContact contact) {
        if (method == null) method = PICKUP;
        if (!PICKUP.equals(method) && !ONLINE.equals(method)) throw new ApiException(400, "Invalid payment method");
        StoreRow store = requireStore(slug);
        lockCustomer(customerId);
        var existing = jdbc.query("""
                SELECT order_id,quote_id FROM customer_order
                WHERE store_id=? AND customer_user_id=? AND idempotency_key=?
                """, (rs, row) -> new long[] {rs.getLong(1), rs.getLong(2)},
                store.id(), customerId, idempotencyKey).stream().findFirst().orElse(null);
        if (existing != null) {
            if (existing[1] != quoteId) throw idempotencyConflict();
            var previous = customerOrder(store.id(), customerId, existing[0]);
            if (!method.equals(previous.paymentMethod()) || !contact.equals(contactOf(store.id(), existing[0]))) throw idempotencyConflict();
            return previous;
        }
        if (ONLINE.equals(method)) requireOnline(store.id());
        var quote = jdbc.query("""
                SELECT cart_id,cart_version,total_amount,status,expires_at
                FROM checkout_quote WHERE store_id=? AND customer_user_id=? AND quote_id=? FOR UPDATE
                """, (rs, row) -> new QuoteRow(rs.getLong("cart_id"), rs.getLong("cart_version"),
                        rs.getBigDecimal("total_amount"), rs.getString("status"),
                        rs.getTimestamp("expires_at").toInstant()),
                store.id(), customerId, quoteId).stream().findFirst().orElse(null);
        if (quote == null) throw new ApiException(404, "Checkout quote not found");
        Long alreadyOrdered = jdbc.query("""
                SELECT order_id FROM customer_order WHERE store_id=? AND quote_id=?
                """, (rs, row) -> rs.getLong(1), store.id(), quoteId).stream().findFirst().orElse(null);
        if (alreadyOrdered != null) {
            throw new ApiException(409, "Checkout quote has already been used", "CHECKOUT_QUOTE_STALE");
        }
        Instant now = Instant.now();
        if (!"ACTIVE".equals(quote.status()) || !quote.expiresAt().isAfter(now)) {
            throw new ApiException(409, "Checkout quote expired", "CHECKOUT_QUOTE_STALE");
        }
        lockQuotedProductsAndPromotions(store.id(), quoteId);
        CartView cart = carts.get(slug, customerId);
        if (cart.cartId() == null || cart.cartId() != quote.cartId() || cart.version() != quote.cartVersion()
                || cart.subtotal() == null) {
            throw new ApiException(409, "Cart changed; request and confirm a new quote", "CHECKOUT_QUOTE_STALE");
        }
        if (cart.subtotal().compareTo(quote.totalAmount()) != 0) {
            throw new ApiException(409, "Price changed; request and confirm a new quote", "CHECKOUT_QUOTE_STALE");
        }
        if (cart.subtotal().signum() == 0) {
            throw new ApiException(409, "Zero-total orders are not payable by transfer", "ZERO_TOTAL_NOT_PAYABLE");
        }
        for (var item : cart.items()) {
            if (item.state() != CartLineState.AVAILABLE || item.unitPrice() == null || item.lineTotal() == null) {
                throw new ApiException(409, "Cart contains an unavailable item", "INSUFFICIENT_SELLABLE_STOCK");
            }
        }

        if (!sameQuotePricing(quoteItems(store.id(), quoteId), cart.items())) {
            throw new ApiException(409, "Line prices changed; request and confirm a new quote", "CHECKOUT_QUOTE_STALE");
        }

        List<Allocation> allocations = new ArrayList<>();
        Instant expiresAt = now.plusSeconds(RESERVATION_SECONDS);
        for (var item : cart.items()) {
            List<Allocation> productAllocations = allocate(store.id(), item.productId(), item.quantity(), now);
            allocations.addAll(productAllocations);
            for (Allocation allocation : productAllocations) {
                if (allocation.expiryDate() != null) {
                    Instant batchDeadline = allocation.expiryDate().plusDays(1).atStartOfDay(storeZone)
                            .toInstant();
                    if (batchDeadline.isBefore(expiresAt)) expiresAt = batchDeadline;
                }
            }
        }
        if (!expiresAt.isAfter(now)) {
            throw new ApiException(409, "Sellable inventory expires before the reservation can be created",
                    "INSUFFICIENT_SELLABLE_STOCK");
        }
        long orderId = insert("""
                INSERT INTO customer_order(store_id,customer_user_id,quote_id,idempotency_key,
                    subtotal,savings,total_amount,paid_amount,created_at,expires_at,
                    contact_full_name,contact_phone,contact_email,contact_note)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, "order_id", store.id(), customerId, quoteId, idempotencyKey,
                cart.subtotal(), cart.savings(), cart.subtotal(), ZERO, timestamp(now), timestamp(expiresAt),
                contact.fullName(), contact.phone(), contact.email(), contact.note());
        if (ONLINE.equals(method)) {
            if (cart.subtotal().stripTrailingZeros().scale() > 0)
                throw new ApiException(409, "Transfer requires whole VND", "INVALID_TRANSFER_AMOUNT");
            jdbc.update("UPDATE customer_order SET payment_method=?,sepay_mode=? WHERE store_id=? AND order_id=?",
                    method, sepay.mode(), store.id(), orderId);
        }
        long reservationId = insert("""
                INSERT INTO inventory_reservation(store_id,order_id,created_at,expires_at)
                VALUES (?,?,?,?)
                """, "reservation_id", store.id(), orderId, timestamp(now), timestamp(expiresAt));
        for (Allocation allocation : allocations) {
            jdbc.update("""
                    INSERT INTO inventory_reservation_batch(store_id,reservation_id,product_id,batch_id,quantity)
                    VALUES (?,?,?,?,?)
                    """, store.id(), reservationId, allocation.productId(), allocation.batchId(), allocation.quantity());
        }
        for (var item : cart.items()) {
            BigDecimal cost = jdbc.queryForObject("""
                    SELECT cost_price FROM product WHERE store_id=? AND product_id=? FOR UPDATE
                    """, BigDecimal.class, store.id(), item.productId());
            addOrderItems(store.id(), orderId, item.productId(), item.name(), item.quantity(),
                    item.unitPrice(), cost, item.lineTotal());
        }
        jdbc.update("UPDATE checkout_quote SET status='CONSUMED' WHERE store_id=? AND quote_id=?",
                store.id(), quoteId);
        carts.consumeOrderCart(store.id(), quote.cartId());
        inbox.order(store.id(),orderId,ORDER_CREATED,0);
        return customerOrder(store.id(), customerId, orderId);
    }

    @Transactional(readOnly = true)
    public List<OrderSummary> customerOrders(String slug, int customerId, int page, int pageSize) {
        return customerOrders(slug, customerId, page, pageSize, "ALL");
    }

    @Transactional(readOnly = true)
    public List<OrderSummary> customerOrders(String slug, int customerId, int page, int pageSize, String filter) {
        int storeId = requireStore(slug).id();
        String clause = switch (filter) {
            case "ALL" -> "";
            case "IN_PROGRESS" -> " AND (fulfillment_status IN ('CONFIRMED','PREPARING','READY') OR (" + OPEN + "))";
            case "COMPLETED" -> " AND fulfillment_status='COMPLETED'";
            case "CANCELLED" -> " AND (fulfillment_status IN ('CANCELLED','EXPIRED') OR (" + OVERDUE + "))";
            default -> throw new ApiException(400, "Invalid order filter");
        };
        return orderSummaries("store_id=? AND customer_user_id=?" + clause, storeId, customerId, page, pageSize);
    }

    @Transactional(readOnly = true)
    public List<OrderSummary> storeOrders(int storeId, int page, int pageSize, String status) {
        if (status != null && !List.of("PENDING_PAYMENT","CONFIRMED","PREPARING","READY","COMPLETED","CANCELLED","EXPIRED")
                .contains(status)) throw new ApiException(400, "Invalid order status filter");
        if (status == null) return orderSummaries("store_id=?", storeId, page, pageSize);
        if ("EXPIRED".equals(status)) {
            // Each half reads one status in index order; an OR would sort every expired order of the Store.
            String half = "(SELECT * FROM customer_order WHERE store_id=" + storeId
                    + " AND %s ORDER BY created_at DESC,order_id DESC LIMIT "
                    + ((long) pageOffset(page, pageSize) + pageSize) + ")";
            return orderSummariesFrom("(" + half.formatted("fulfillment_status='EXPIRED'") + " UNION ALL "
                    + half.formatted(OVERDUE) + ") expired", "store_id=?", storeId, page, pageSize);
        }
        return orderSummaries("store_id=? AND " + ("PENDING_PAYMENT".equals(status) ? OPEN
                : "fulfillment_status='" + status + "'"), storeId, page, pageSize);
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public OrderDetail getCustomerOrderDetail(String slug, int customerId, long orderId) {
        int storeId = requireStore(slug).id();
        lockOrder(storeId, customerId, orderId);
        return detail(storeId, customerOrder(storeId, customerId, orderId), true);
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public OrderDetail getStoreOrderDetail(int storeId, long orderId, boolean withContact) {
        lockStoreOrder(storeId, orderId);
        return detail(storeId, storeOrder(storeId, orderId), withContact);
    }

    private PickupLocation location(int store) {
        return jdbc.queryForObject("SELECT name,address,phone FROM store WHERE store_id=?",
                (rs,n) -> new PickupLocation(rs.getString(1),rs.getString(2),rs.getString(3)), store);
    }

    private OrderDetail detail(int store, OrderView order, boolean withContact) {
        long id = order.orderId();
        if (expireIfNeeded(store, id, order)) order = storeOrder(store, id);
        List<StatusEvent> events = new ArrayList<>();
        events.add(new StatusEvent("PENDING_PAYMENT", order.createdAt(), "CUSTOMER", null, null));
        events.addAll(jdbc.query("""
                SELECT h.to_status,h.created_at,
                  CASE WHEN h.actor_type='SYSTEM' THEN 'SYSTEM'
                       WHEN h.actor_user_id=o.customer_user_id THEN 'CUSTOMER' ELSE 'STORE' END,
                  h.cancellation_reason,h.cancellation_note
                FROM customer_order_status_history h JOIN customer_order o
                    ON h.store_id=o.store_id AND h.order_id=o.order_id
                WHERE h.store_id=? AND h.order_id=? ORDER BY h.history_id
                """, (rs,n) -> new StatusEvent(rs.getString(1),rs.getTimestamp(2).toInstant(),
                        rs.getString(3),rs.getString(4),rs.getString(5)), store,id));
        return new OrderDetail(order, withContact ? contactOf(store,id) : null, location(store), List.copyOf(events));
    }

    private void lockStoreOrder(int store, long id) {
        jdbc.queryForList("SELECT order_id FROM customer_order WHERE store_id=? AND order_id=? FOR UPDATE", store, id);
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public void expirePending(int store, long id) {
        var locked = jdbc.queryForList("""
                SELECT order_id FROM customer_order WHERE store_id=? AND order_id=?
                  AND fulfillment_status='PENDING_PAYMENT' AND expires_at<=CURRENT_TIMESTAMP(6) FOR UPDATE
                """, store,id);
        if (!locked.isEmpty()) expireIfNeeded(store,id,storeOrder(store,id));
    }

    private PickupContact contactOf(int storeId, long orderId) {
        return jdbc.queryForObject("""
                SELECT contact_full_name,contact_phone,contact_email,contact_note
                FROM customer_order WHERE store_id=? AND order_id=?
                """, (rs, row) -> rs.getString(1) == null ? null
                : new PickupContact(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)), storeId, orderId);
    }

    @Transactional(readOnly = true)
    public OrderView getCustomerOrder(String slug, int customerId, long orderId) {
        int storeId = requireStore(slug).id();
        return customerOrder(storeId, customerId, orderId);
    }

    @Transactional(readOnly = true)
    public OrderView getStoreOrder(int storeId, long orderId) {
        return storeOrder(storeId, orderId);
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public PaymentView payment(String slug, int customerId, long orderId) {
        int storeId = requireStore(slug).id();
        lockOrder(storeId, customerId, orderId);
        expireIfNeeded(storeId, orderId, customerOrder(storeId, customerId, orderId));
        return paymentView(storeId, orderId, false);
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED,
            noRollbackFor = ExpiredOrderException.class)
    public PaymentView onlineAttempt(String slug, int customerId, long orderId, String key) {
        sepay.requireReady();
        if (!key.matches("[A-Za-z0-9._:-]{1,128}")) throw new ApiException(400, "Invalid idempotency key");
        int store = requireStore(slug).id();
        lockOrder(store, customerId, orderId);
        var order = customerOrder(store, customerId, orderId);
        if (!ONLINE.equals(order.paymentMethod()) || !sepay.mode().equals(jdbc.queryForObject(
                "SELECT sepay_mode FROM customer_order WHERE store_id=? AND order_id=?", String.class, store, orderId)))
            throw invalidTransition();
        jdbc.queryForList("SELECT store_id FROM store_payment_account WHERE store_id=? FOR UPDATE", store);
        requireOnline(store);
        return createAttempt(slug, customerId, orderId, key);
    }

    @Transactional(noRollbackFor = ExpiredOrderException.class)
    public PaymentView createAttempt(String slug, int customerId, long orderId, String idempotencyKey) {
        int storeId = requireStore(slug).id();
        OrderView order = customerOrder(storeId, customerId, orderId);
        if (expireIfNeeded(storeId, orderId, order)) {
            throw new ExpiredOrderException("Order is not payable", "PAYMENT_REVIEW_REQUIRED");
        }
        if (!"PENDING_PAYMENT".equals(order.fulfillmentStatus()) || !"UNPAID".equals(order.paymentStatus())) {
            throw new ApiException(409, "Order is not payable", "PAYMENT_REVIEW_REQUIRED");
        }
        PaymentAccountView account = account(storeId);
        if (account == null) throw new ApiException(503, "Store payment account is not configured");
        var existing = jdbc.query("""
                SELECT payment_attempt_id FROM payment_attempt
                WHERE store_id=? AND order_id=? AND idempotency_key=?
                """, (rs, row) -> rs.getLong(1), storeId, orderId, idempotencyKey).stream().findFirst().orElse(null);
        if (existing == null) {
            existing = jdbc.query("""
                    SELECT payment_attempt_id FROM payment_attempt
                    WHERE store_id=? AND order_id=? AND status='PENDING'
                    ORDER BY created_at DESC,payment_attempt_id DESC
                    """, (rs, row) -> rs.getLong(1), storeId, orderId).stream().findFirst().orElse(null);
        }
        if (existing == null) {
            String reference = ONLINE.equals(order.paymentMethod())
                    ? sepay.prefix() + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase(java.util.Locale.ROOT)
                    : "F12-" + orderId + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
            long attemptId = insert("""
                    INSERT INTO payment_attempt(store_id,order_id,customer_user_id,idempotency_key,
                        transfer_reference,amount,expires_at)
                    VALUES (?,?,?,?,?,?,?)
                    """, "payment_attempt_id", storeId, orderId, customerId, idempotencyKey,
                    reference, order.totalAmount(), timestamp(order.expiresAt()));
            if (ONLINE.equals(order.paymentMethod())) inbox.order(storeId,orderId,PAYMENT_REQUIRED,attemptId);
        }
        return paymentView(storeId, orderId, true);
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED, noRollbackFor = ExpiredOrderException.class)
    public OrderView cancel(String slug, int customerId, long orderId, String idempotencyKey) {
        int storeId = requireStore(slug).id();
        lockCustomer(customerId);
        lockOrder(storeId, customerId, orderId);
        OrderView order = customerOrder(storeId, customerId, orderId);
        if (expireIfNeeded(storeId, orderId, order)) {
            throw new ExpiredOrderException("Only unpaid orders can be cancelled", "ORDER_NOT_CANCELLABLE");
        }
        order = customerOrder(storeId, customerId, orderId);
        if ("CANCELLED".equals(order.fulfillmentStatus())) return order;
        if (!"PENDING_PAYMENT".equals(order.fulfillmentStatus()) || !"UNPAID".equals(order.paymentStatus())) {
            throw new ApiException(409, "Only unpaid orders can be cancelled", "ORDER_NOT_CANCELLABLE");
        }
        changeOrderStatus(storeId, orderId, customerId, order.version(), "CANCELLED", idempotencyKey);
        jdbc.update("UPDATE inventory_reservation SET status='RELEASED',version=version+1 WHERE store_id=? AND order_id=? AND status='HELD'",
                storeId, orderId);
        jdbc.update("UPDATE payment_attempt SET status='EXPIRED' WHERE store_id=? AND order_id=? AND status='PENDING'",
                storeId, orderId);
        return customerOrder(storeId, customerId, orderId);
    }

    /**
     * Store Admin order status change (DEC-20261219-01).
     * Unpaid (pay at pickup): PENDING_PAYMENT -> PREPARING -> READY -> COMPLETED, and CANCELLED from any of the
     * first three. Paid (historical online transfer): CONFIRMED -> PREPARING -> READY -> COMPLETED.
     * COMPLETED, CANCELLED and EXPIRED are terminal. Any other request returns 409 ORDER_STATUS_CONFLICT.
     */
    @Transactional(noRollbackFor = ExpiredOrderException.class)
    public OrderView updateStatus(int storeId, long orderId, int actorId, long expectedVersion,
            String status, String idempotencyKey) {
        return updateStatus(storeId,orderId,actorId,expectedVersion,status,idempotencyKey,null,null);
    }

    @Transactional(noRollbackFor = ExpiredOrderException.class)
    public OrderView updateStatus(int storeId, long orderId, int actorId, long expectedVersion,
            String status, String idempotencyKey, String reason, String requestedNote) {
        // A note without text is no note, also when the same request is sent again.
        String note = requestedNote == null || requestedNote.isBlank() ? null : requestedNote;
        boolean cancel = "CANCELLED".equals(status);
        if (cancel ? reason == null || !List.of("OUT_OF_STOCK","CUSTOMER_REQUEST","NOT_COLLECTED","OTHER").contains(reason)
                || ("OTHER".equals(reason) && note == null) || (note != null && note.length() > 200)
                : reason != null || requestedNote != null) {
            throw new ApiException(400, "Invalid store cancellation reason or note");
        }
        jdbc.query("""
                SELECT order_id FROM customer_order WHERE store_id=? AND order_id=? FOR UPDATE
                """, (rs, row) -> rs.getLong(1), storeId, orderId).stream().findFirst()
                .orElseThrow(() -> new ApiException(404, "Order not found"));
        var prior = jdbc.query("""
                SELECT to_status FROM customer_order_status_history
                WHERE store_id=? AND order_id=? AND idempotency_key=?
                """, (rs, row) -> rs.getString(1), storeId, orderId, idempotencyKey)
                .stream().findFirst().orElse(null);
        if (prior != null) {
            if (!prior.equals(status)) throw idempotencyConflict();
            if (cancel && !jdbc.queryForObject("""
                    SELECT cancellation_reason,cancellation_note FROM customer_order_status_history
                    WHERE store_id=? AND order_id=? AND idempotency_key=?
                    """, (rs,n) -> reason.equals(rs.getString(1)) && java.util.Objects.equals(note,rs.getString(2)),
                    storeId, orderId, idempotencyKey)) throw idempotencyConflict();
            return storeOrder(storeId, orderId);
        }
        OrderView order = storeOrder(storeId, orderId);
        if (order.version() != expectedVersion) throw new ApiException(409, "Order version changed", "ORDER_VERSION_CONFLICT");
        String transition = order.fulfillmentStatus() + ">" + status;
        switch (order.paymentStatus()) {
            case "UNPAID" -> {
                switch (transition) {
                    case "PENDING_PAYMENT>PREPARING" -> {
                        if (ONLINE.equals(order.paymentMethod())) throw invalidTransition();
                        requireUnexpiredPending(storeId, orderId, order);
                        requireHeldReservation(storeId, orderId);
                        requireNoTransferAttempts(storeId, orderId);
                        changeOrderStatus(storeId, orderId, actorId, expectedVersion, status, idempotencyKey);
                    }
                    case "PREPARING>READY" ->
                            changeOrderStatus(storeId, orderId, actorId, expectedVersion, status, idempotencyKey);
                    case "READY>COMPLETED" -> completePickup(storeId, orderId, actorId, order, idempotencyKey);
                    case "PENDING_PAYMENT>CANCELLED", "PREPARING>CANCELLED", "READY>CANCELLED" -> {
                        if ("PENDING_PAYMENT".equals(order.fulfillmentStatus())) {
                            requireUnexpiredPending(storeId, orderId, order);
                        }
                        changeOrderStatus(storeId, orderId, actorId, expectedVersion, status, idempotencyKey);
                        jdbc.update("""
                                UPDATE customer_order_status_history SET cancellation_reason=?, cancellation_note=?
                                WHERE store_id=? AND order_id=? AND idempotency_key=?
                                """, reason,note,storeId,orderId,idempotencyKey);
                        jdbc.update("""
                                UPDATE inventory_reservation SET status='RELEASED',version=version+1
                                WHERE store_id=? AND order_id=? AND status='HELD'
                                """, storeId, orderId);
                        jdbc.update("""
                                UPDATE payment_attempt SET status='EXPIRED'
                                WHERE store_id=? AND order_id=? AND status='PENDING'
                                """, storeId, orderId);
                    }
                    default -> throw invalidTransition();
                }
            }
            case "PAID" -> {
                switch (transition) {
                    case "CONFIRMED>PREPARING", "PREPARING>READY" ->
                            changeOrderStatus(storeId, orderId, actorId, expectedVersion, status, idempotencyKey);
                    case "READY>COMPLETED" -> {
                        changeOrderStatus(storeId, orderId, actorId, expectedVersion, status, idempotencyKey);
                        createSaleTransaction(storeId, orderId);
                    }
                    default -> throw invalidTransition();
                }
            }
            default -> throw invalidTransition();
        }
        return storeOrder(storeId, orderId);
    }

    private void requireUnexpiredPending(int storeId, long orderId, OrderView order) {
        if (expireIfNeeded(storeId, orderId, order)) {
            throw new ExpiredOrderException("Order hold expired", "ORDER_STATUS_CONFLICT");
        }
    }

    private void requireHeldReservation(int storeId, long orderId) {
        Integer held = jdbc.queryForObject("""
                SELECT COUNT(*) FROM inventory_reservation WHERE store_id=? AND order_id=? AND status='HELD'
                """, Integer.class, storeId, orderId);
        if (held == null || held == 0) {
            throw new ApiException(409, "Order has no valid inventory reservation", "ORDER_STATUS_CONFLICT");
        }
    }

    private void requireNoTransferAttempts(int storeId, long orderId) {
        Integer attempts = jdbc.queryForObject("""
                SELECT COUNT(*) FROM payment_attempt WHERE store_id=? AND order_id=?
                """, Integer.class, storeId, orderId);
        if (attempts != null && attempts > 0) {
            throw new ApiException(409, "Existing transfer attempts require reconciliation", "PAYMENT_REVIEW_REQUIRED");
        }
    }

    private static ApiException invalidTransition() {
        return new ApiException(409, "Invalid order status transition", "ORDER_STATUS_CONFLICT");
    }

    @Transactional(readOnly = true)
    public PaymentAccountView paymentAccount(int storeId) {
        PaymentAccountView account = account(storeId);
        return account == null ? new PaymentAccountView(false, null, null, null, 0) : account;
    }

    @Transactional
    public PaymentAccountView putPaymentAccount(int storeId, PaymentAccountRequest request) {
        String bankCode = request.bankCode().trim().toUpperCase(java.util.Locale.ROOT);
        String accountNumber = request.accountNumber().trim();
        String accountName = request.accountName().trim();
        if (bankCode.length() > 32 || accountNumber.length() > 64 || accountName.length() > 160) {
            throw new ApiException(400, "Payment account field exceeds its maximum length");
        }
        jdbc.queryForList("SELECT store_id FROM store_payment_account WHERE store_id=? FOR UPDATE", storeId);
        if (!jdbc.queryForList("SELECT payment_attempt_id FROM payment_attempt WHERE store_id=? AND status='PENDING' AND expires_at>CURRENT_TIMESTAMP FOR UPDATE", storeId).isEmpty())
            throw new ApiException(409, "Pending transfers exist", "PAYMENT_ACCOUNT_BUSY");
        int updated = jdbc.update("""
                UPDATE store_payment_account SET bank_code=?,account_number=?,account_name=?,
                    version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE store_id=?
                """, bankCode, accountNumber, accountName, storeId);
        if (updated == 0) {
            jdbc.update("""
                    INSERT INTO store_payment_account(store_id,bank_code,account_number,account_name)
                    VALUES (?,?,?,?)
                    """, storeId, bankCode, accountNumber, accountName);
        }
        return account(storeId);
    }

    @Transactional
    public RefundView refund(int storeId, long orderId, int actorId, RefundRequest request, String idempotencyKey) {
        OrderView order = storeOrder(storeId, orderId);
        var old = jdbc.query("""
                SELECT refund_id,amount,reason,reference FROM manual_refund
                WHERE store_id=? AND order_id=? AND idempotency_key=?
                """, (rs, row) -> new Object[] {rs.getLong(1),rs.getBigDecimal(2),rs.getString(3),rs.getString(4)},
                storeId, orderId, idempotencyKey).stream().findFirst().orElse(null);
        if (old != null) {
            if (((BigDecimal) old[1]).compareTo(request.amount()) != 0
                    || !old[2].equals(request.reason().trim()) || !old[3].equals(request.reference().trim())) {
                throw idempotencyConflict();
            }
            return refundView(storeId, (long) old[0]);
        }
        if (!List.of("PAID","PARTIALLY_REFUNDED").contains(order.paymentStatus())) {
            throw new ApiException(409, "Only paid orders can be refunded");
        }
        BigDecimal refunded = jdbc.queryForObject("""
                SELECT COALESCE(SUM(amount),0) FROM manual_refund WHERE store_id=? AND order_id=?
                """, BigDecimal.class, storeId, orderId);
        BigDecimal remaining = order.paidAmount().subtract(refunded);
        if (request.amount().signum() <= 0 || request.amount().compareTo(remaining) > 0) {
            throw new ApiException(409, "Refund amount exceeds the remaining paid amount");
        }
        long id = insert("""
                INSERT INTO manual_refund(store_id,order_id,actor_user_id,amount,reason,reference,idempotency_key)
                VALUES (?,?,?,?,?,?,?)
                """, "refund_id", storeId, orderId, actorId, request.amount(), request.reason().trim(),
                request.reference().trim(), idempotencyKey);
        BigDecimal after = refunded.add(request.amount());
        jdbc.update("UPDATE customer_order SET payment_status=?,version=version+1 WHERE store_id=? AND order_id=?",
                after.compareTo(order.paidAmount()) == 0 ? "REFUNDED" : "PARTIALLY_REFUNDED", storeId, orderId);
        return refundView(storeId, id);
    }

    @Transactional(readOnly = true)
    public List<ReconciliationView> reconciliation(int storeId, int page, int pageSize, boolean unassigned) {
        int offset = pageOffset(page, pageSize);
        String storeFilter = unassigned ? "store_id IS NULL" : "store_id=?";
        Object[] args = unassigned ? new Object[] {pageSize, offset} : new Object[] {storeId, pageSize, offset};
        return jdbc.query("""
                SELECT webhook_event_id,status,direction,amount,received_at,transfer_reference
                FROM sepay_webhook_event WHERE""" + " " + storeFilter + " " + """
                ORDER BY received_at DESC,webhook_event_id DESC LIMIT ? OFFSET ?
                """, (rs, row) -> new ReconciliationView(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getBigDecimal(4), rs.getTimestamp(5).toInstant(), rs.getString(6)), args);
    }

    @Transactional
    public void resolveReconciliation(int storeId, Long scopeStoreId, long eventId, int actorId,
            ReconciliationRequest request, String idempotencyKey) {
        if (!List.of("ACKNOWLEDGED", "DISMISSED").contains(request.resolution())
                || request.reason().isBlank() || request.reason().length() > 1000
                || (request.reference() != null && request.reference().length() > 128)) {
            throw new ApiException(400, "Invalid reconciliation decision");
        }
        String scope = scopeStoreId == null ? "store_id IS NULL" : "store_id=?";
        List<Object> args = new ArrayList<>();
        if (scopeStoreId != null) args.add(scopeStoreId);
        args.add(eventId);
        String sql = "SELECT status FROM sepay_webhook_event WHERE " + scope
                + " AND webhook_event_id=? FOR UPDATE";
        String status = jdbc.query(sql, (rs, row) -> rs.getString(1), args.toArray())
                .stream().findFirst().orElse(null);
        if (status == null) throw new ApiException(404, "Payment event not found");
        if ("RESOLVED".equals(status)) {
            var prior = jdbc.query("""
                    SELECT resolution,reason,reference FROM payment_reconciliation
                    WHERE webhook_event_id=? AND idempotency_key=?
                    """, (rs, row) -> new Object[] {rs.getString(1),rs.getString(2),rs.getString(3)},
                    eventId, idempotencyKey).stream().findFirst().orElse(null);
            if (prior != null && prior[0].equals(request.resolution())
                    && prior[1].equals(request.reason().trim())
                    && java.util.Objects.equals(prior[2], request.reference())) return;
            throw idempotencyConflict();
        }
        if (!"MANUAL_REVIEW".equals(status)) throw new ApiException(409, "Payment event is not awaiting reconciliation");
        jdbc.update("""
                INSERT INTO payment_reconciliation(webhook_event_id,actor_user_id,resolution,reason,reference,idempotency_key)
                VALUES (?,?,?,?,?,?)
                """, eventId, actorId, request.resolution(), request.reason().trim(), request.reference(), idempotencyKey);
        jdbc.update("UPDATE sepay_webhook_event SET status='RESOLVED' WHERE webhook_event_id=?", eventId);
    }

    public boolean recorded(String id) {
        return !jdbc.queryForList("SELECT webhook_event_id FROM sepay_webhook_event WHERE provider_transaction_id=?", id).isEmpty();
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public void receiveTransfer(VerifiedTransfer transfer, SePayConfig.Receiver receiver) {
        boolean matched = false;
        if (receiver != null) {
            var ids = jdbc.queryForList("""
                    SELECT order_id FROM payment_attempt WHERE store_id=? AND transfer_reference=?
                    """, Long.class, receiver.store(), transfer.transferReference());
            if (!ids.isEmpty()) {
                matched = !jdbc.queryForList("""
                        SELECT order_id FROM customer_order WHERE store_id=? AND order_id=?
                        AND payment_method='SEPAY_TRANSFER' AND sepay_mode=? FOR UPDATE
                        """, receiver.store(), ids.get(0), sepay.mode()).isEmpty();
            }
            var stores = jdbc.queryForList("""
                    SELECT store_id FROM store_payment_account WHERE bank_code=? AND account_number=? FOR UPDATE
                    """, Integer.class, receiver.bank(), receiver.number());
            if (!stores.contains(receiver.store())) {
                receiver = null;
                matched = false;
            }
        }
        // Never attach another Store's attempt to a mismatched receiving account.
        processVerifiedTransfer(new VerifiedTransfer(transfer.providerTransactionId(), transfer.direction(),
                receiver == null ? null : receiver.bank(), transfer.accountNumber(),
                matched ? transfer.transferReference() : null, transfer.amount(), transfer.payloadSha256()));
    }

    @Transactional
    public TransferResult processVerifiedTransfer(VerifiedTransfer transfer) {
        if (transfer.providerTransactionId() == null || transfer.providerTransactionId().isBlank()
                || transfer.providerTransactionId().length() > 128
                || transfer.amount() == null || transfer.amount().signum() < 0
                || !List.of("INCOMING", "OUTGOING", "UNKNOWN").contains(transfer.direction())
                || transfer.payloadSha256() == null || !transfer.payloadSha256().matches("[a-fA-F0-9]{64}")) {
            throw new ApiException(400, "Invalid normalized provider transfer");
        }
        Long existingEvent = jdbc.query("""
                SELECT webhook_event_id FROM sepay_webhook_event WHERE provider_transaction_id=?
                """, (rs, row) -> rs.getLong(1), transfer.providerTransactionId())
                .stream().findFirst().orElse(null);
        if (existingEvent != null) {
            String state = jdbc.queryForObject("SELECT status FROM sepay_webhook_event WHERE webhook_event_id=?",
                    String.class, existingEvent);
            return new TransferResult(existingEvent, state, true);
        }

        Long accountStore = jdbc.query("""
                SELECT store_id FROM store_payment_account WHERE bank_code=? AND account_number=?
                """, (rs, row) -> rs.getLong(1), transfer.bankCode(), transfer.accountNumber())
                .stream().findFirst().orElse(null);
        var attempt = jdbc.query("""
                SELECT payment_attempt_id,store_id,order_id,amount,status,expires_at
                FROM payment_attempt WHERE transfer_reference=? FOR UPDATE
                """, (rs, row) -> new AttemptRow(rs.getLong(1),rs.getInt(2),rs.getLong(3),
                        rs.getBigDecimal(4),rs.getString(5),rs.getTimestamp(6).toInstant()),
                transfer.transferReference()).stream().findFirst().orElse(null);
        Long eventStore = accountStore != null ? accountStore : attempt == null ? null : (long) attempt.storeId();
        long eventId = insert("""
                INSERT INTO sepay_webhook_event(store_id,provider_transaction_id,direction,account_number,
                    transfer_reference,amount,status,payload_sha256)
                VALUES (?,?,?,?,?,?,'RECEIVED',?)
                """, "webhook_event_id", eventStore, transfer.providerTransactionId(), transfer.direction(),
                transfer.accountNumber(), transfer.transferReference(), transfer.amount(),
                transfer.payloadSha256().toLowerCase(java.util.Locale.ROOT));

        if (attempt == null || accountStore == null || !accountStore.equals((long) attempt.storeId())
                || !"INCOMING".equals(transfer.direction())
                || transfer.amount().compareTo(attempt.amount()) != 0) {
            markManualReview(eventId, attempt);
            return new TransferResult(eventId, "MANUAL_REVIEW", false);
        }

        OrderSettlement order = jdbc.query("""
                SELECT fulfillment_status,payment_status,expires_at,customer_user_id
                FROM customer_order WHERE store_id=? AND order_id=? FOR UPDATE
                """, (rs, row) -> new OrderSettlement(rs.getString(1),rs.getString(2),
                        rs.getTimestamp(3).toInstant(),rs.getInt(4)), attempt.storeId(), attempt.orderId())
                .stream().findFirst().orElse(null);
        var reservation = jdbc.query("""
                SELECT reservation_id,status,expires_at FROM inventory_reservation
                WHERE store_id=? AND order_id=? FOR UPDATE
                """, (rs, row) -> new ReservationRow(rs.getLong(1),rs.getString(2),rs.getTimestamp(3).toInstant()),
                attempt.storeId(), attempt.orderId()).stream().findFirst().orElse(null);
        Instant now = Instant.now();
        if (order == null || reservation == null || !"PENDING".equals(attempt.status())
                || !"PENDING_PAYMENT".equals(order.fulfillmentStatus()) || !"UNPAID".equals(order.paymentStatus())
                || !"HELD".equals(reservation.status()) || !attempt.expiresAt().isAfter(now)
                || !order.expiresAt().isAfter(now) || !reservation.expiresAt().isAfter(now)) {
            markManualReview(eventId, attempt);
            if (order != null && "PENDING_PAYMENT".equals(order.fulfillmentStatus())
                    && !order.expiresAt().isAfter(now)) {
                jdbc.update("""
                        UPDATE customer_order SET fulfillment_status='EXPIRED',payment_status='REVIEW_REQUIRED',
                            version=version+1 WHERE store_id=? AND order_id=? AND fulfillment_status='PENDING_PAYMENT'
                        """, attempt.storeId(), attempt.orderId());
                jdbc.update("""
                        INSERT INTO customer_order_status_history(store_id,order_id,actor_user_id,actor_type,
                            from_status,to_status,idempotency_key)
                        VALUES (?,?,NULL,'SYSTEM','PENDING_PAYMENT','EXPIRED',?)
                        """, attempt.storeId(), attempt.orderId(), "expiry-" + attempt.orderId());
                jdbc.update("""
                        UPDATE inventory_reservation SET status='EXPIRED',version=version+1
                        WHERE store_id=? AND reservation_id=? AND status='HELD'
                        """, attempt.storeId(), reservation.reservationId());
                inbox.order(attempt.storeId(), attempt.orderId(), ORDER_EXPIRED, 0);
            }
            return new TransferResult(eventId, "MANUAL_REVIEW", false);
        }

        if (!consumeHeldStock(attempt.storeId(), reservation.reservationId(), now)) {
            markManualReview(eventId, attempt);
            return new TransferResult(eventId, "MANUAL_REVIEW", false);
        }
        jdbc.update("""
                UPDATE payment_attempt SET status='PAID',provider_transaction_id=?
                WHERE store_id=? AND payment_attempt_id=? AND status='PENDING'
                """, transfer.providerTransactionId(), attempt.storeId(), attempt.id());
        jdbc.update("""
                UPDATE customer_order SET fulfillment_status='CONFIRMED',payment_status='PAID',
                    paid_amount=?,version=version+1
                WHERE store_id=? AND order_id=? AND fulfillment_status='PENDING_PAYMENT' AND payment_status='UNPAID'
                """, transfer.amount(), attempt.storeId(), attempt.orderId());
        jdbc.update("""
                INSERT INTO customer_order_status_history(store_id,order_id,actor_user_id,actor_type,
                    from_status,to_status,idempotency_key)
                VALUES (?,?,NULL,'SYSTEM','PENDING_PAYMENT','CONFIRMED',?)
                """, attempt.storeId(), attempt.orderId(), "payment-" + attempt.orderId());
        jdbc.update("""
                UPDATE sepay_webhook_event SET status='PROCESSED',processed_at=CURRENT_TIMESTAMP(6)
                WHERE webhook_event_id=?
                """, eventId);
        inbox.order(attempt.storeId(),attempt.orderId(),ORDER_PAYMENT_SUCCEEDED,0);
        return new TransferResult(eventId, "PROCESSED", false);
    }

    private boolean consumeHeldStock(int storeId, long reservationId, Instant now) {
        List<Allocation> allocations = jdbc.query("""
                SELECT rb.product_id,rb.batch_id,rb.quantity,b.remaining_quantity,b.status,b.expiry_date
                FROM inventory_reservation_batch rb
                JOIN inventory_batch b ON b.batch_id=rb.batch_id AND b.product_id=rb.product_id
                WHERE rb.store_id=? AND rb.reservation_id=?
                ORDER BY CASE WHEN b.expiry_date IS NULL THEN 1 ELSE 0 END,b.expiry_date,b.received_at,b.batch_id
                FOR UPDATE
                """, (rs, row) -> new Allocation(rs.getInt(1),rs.getInt(2),rs.getInt(3),
                        rs.getObject(6, LocalDate.class),rs.getInt(4),rs.getString(5)),
                storeId, reservationId);
        LocalDate today = now.atZone(storeZone).toLocalDate();
        boolean stockValid = !allocations.isEmpty() && allocations.stream().allMatch(allocation ->
                allocation.remaining() >= allocation.quantity() && "ACTIVE".equals(allocation.batchStatus())
                        && (allocation.expiryDate() == null || !allocation.expiryDate().isBefore(today)));
        if (!stockValid) return false;
        for (Allocation allocation : allocations) {
            jdbc.update("UPDATE inventory_batch SET remaining_quantity=remaining_quantity-?,updated_at=CURRENT_TIMESTAMP WHERE batch_id=?",
                    allocation.quantity(), allocation.batchId());
        }
        jdbc.update("""
                UPDATE inventory_reservation SET status='CONSUMED',version=version+1
                WHERE store_id=? AND reservation_id=? AND status='HELD'
                """, storeId, reservationId);
        return true;
    }

    /**
     * Collects payment for an unpaid READY order: consumes exactly the held batch allocation, marks the order
     * PAID and creates one F04 sale, all in the caller's transaction. Once an unpaid order left PENDING_PAYMENT
     * its hold no longer expires (DEC-20261219-01); held batches must still be ACTIVE and unexpired.
     */
    private void completePickup(int storeId, long orderId, int actorId, OrderView order, String key) {
        Instant now = Instant.now();
        var reservation = jdbc.query("""
                SELECT reservation_id,status,expires_at FROM inventory_reservation
                WHERE store_id=? AND order_id=? FOR UPDATE
                """, (rs, row) -> new ReservationRow(rs.getLong(1), rs.getString(2),
                        rs.getTimestamp(3).toInstant()), storeId, orderId).stream().findFirst().orElse(null);
        if (!"UNPAID".equals(order.paymentStatus()) || reservation == null || !"HELD".equals(reservation.status())) {
            throw new ApiException(409, "Order has no valid inventory reservation", "ORDER_STATUS_CONFLICT");
        }
        requireNoTransferAttempts(storeId, orderId);
        if (!consumeHeldStock(storeId, reservation.reservationId(), now)) {
            throw new ApiException(409, "Reserved stock is no longer sellable", "INSUFFICIENT_SELLABLE_STOCK");
        }
        inbox.order(storeId,orderId,ORDER_PAYMENT_SUCCEEDED,0);
        changeOrderStatus(storeId, orderId, actorId, order.version(), "COMPLETED", key);
        jdbc.update("""
                UPDATE customer_order SET payment_status='PAID',paid_amount=total_amount
                WHERE store_id=? AND order_id=?
                """, storeId, orderId);
        createSaleTransaction(storeId, orderId);
    }

    private void createSaleTransaction(int storeId, long orderId) {
        var items = jdbc.query("""
                SELECT product_id,quantity,actual_unit_price,unit_cost
                FROM customer_order_item WHERE store_id=? AND order_id=? ORDER BY product_id,actual_unit_price
                """, (rs, row) -> new SaleItem(rs.getInt(1), rs.getInt(2), rs.getBigDecimal(3), rs.getBigDecimal(4)),
                storeId, orderId);
        boolean eligible = items.stream().allMatch(item -> item.price().compareTo(item.cost()) >= 0);
        String content = items.stream().map(item -> item.productId() + "|" + item.quantity() + "|"
                + item.price().toPlainString() + "|" + item.cost().toPlainString()).reduce("", (a, b) -> a + b + "\n");
        String hash = sha256(content);
        BigDecimal total = jdbc.queryForObject("""
                SELECT total_amount FROM customer_order WHERE store_id=? AND order_id=?
                """, BigDecimal.class, storeId, orderId);
        long transactionId = insert("""
                INSERT INTO sales_transaction(store_id,import_batch_id,source_system,source_order_id,
                    occurred_at,status,f03_eligible,total_amount,content_sha256)
                VALUES (?,NULL,'F12',?,CURRENT_TIMESTAMP(6),'COMPLETED',?,?,?)
                """, "transaction_id", storeId, Long.toString(orderId), eligible, total, hash);
        for (SaleItem item : items) {
            jdbc.update("""
                    INSERT INTO transaction_item(store_id,transaction_id,product_id,quantity,unit_price,unit_cost)
                    VALUES (?,?,?,?,?,?)
                    """, storeId, transactionId, item.productId(), item.quantity(), item.price(), item.cost());
        }
        jdbc.update("""
                UPDATE customer_order SET sales_transaction_id=?,completed_at=CURRENT_TIMESTAMP(6)
                WHERE store_id=? AND order_id=? AND sales_transaction_id IS NULL
                """, transactionId, storeId, orderId);
    }

    private void addOrderItems(int storeId, long orderId, int productId, String name, int quantity,
            BigDecimal standardPrice, BigDecimal cost, BigDecimal lineTotal) {
        BigInteger cents = lineTotal.movePointRight(2).toBigIntegerExact();
        BigInteger[] divided = cents.divideAndRemainder(BigInteger.valueOf(quantity));
        int remainder = divided[1].intValueExact();
        int offset = 0;
        while (offset < quantity) {
            BigInteger unitCents = divided[0].add(offset < remainder ? BigInteger.ONE : BigInteger.ZERO);
            int tierQuantity = 1;
            while (offset + tierQuantity < quantity) {
                BigInteger next = divided[0].add(offset + tierQuantity < remainder
                        ? BigInteger.ONE : BigInteger.ZERO);
                if (!next.equals(unitCents)) break;
                tierQuantity++;
            }
            BigDecimal actual = new BigDecimal(unitCents, 2);
            // A restored frozen offer may exceed the current catalogue price.
            BigDecimal reference = standardPrice.max(actual);
            BigDecimal discount = reference.subtract(actual).multiply(BigDecimal.valueOf(tierQuantity));
            jdbc.update("""
                    INSERT INTO customer_order_item(store_id,order_id,product_id,product_name,quantity,
                        unit_price,actual_unit_price,unit_cost,discount_amount,line_total)
                    VALUES (?,?,?,?,?,?,?,?,?,?)
                    """, storeId, orderId, productId, name, tierQuantity, reference, actual, cost,
                    discount, actual.multiply(BigDecimal.valueOf(tierQuantity)));
            offset += tierQuantity;
        }
    }

    /**
     * Holds sellable batches FEFO (DEC-20261219-02, supersedes the FIFO rule of DEC-20261208-01): earliest expiry
     * date first, then oldest received_at, then lowest batch_id; batches without an expiry date go after every dated
     * batch. Only ACTIVE, unexpired batches with stock are eligible. consumeHeldStock locks in the same order.
     */
    private List<Allocation> allocate(int storeId, int productId, int requested, Instant now) {
        LocalDate today = now.atZone(storeZone).toLocalDate();
        var batches = jdbc.query("""
                SELECT batch_id,remaining_quantity,expiry_date
                FROM inventory_batch WHERE product_id=? AND status='ACTIVE' AND remaining_quantity>0
                    AND (expiry_date IS NULL OR expiry_date>=?)
                ORDER BY CASE WHEN expiry_date IS NULL THEN 1 ELSE 0 END,expiry_date,received_at,batch_id
                FOR UPDATE
                """, (rs, row) -> new BatchRow(rs.getInt(1), rs.getInt(2),
                        rs.getObject(3, LocalDate.class)), productId, today);
        int remaining = requested;
        List<Allocation> allocations = new ArrayList<>();
        for (BatchRow batch : batches) {
            Integer held = jdbc.queryForObject("""
                    SELECT COALESCE(SUM(rb.quantity),0)
                    FROM inventory_reservation_batch rb
                    JOIN inventory_reservation r ON r.store_id=rb.store_id AND r.reservation_id=rb.reservation_id
                    WHERE rb.store_id=? AND rb.batch_id=? AND r.status='HELD' AND (r.expires_at>?
                        OR EXISTS (SELECT 1 FROM customer_order o WHERE o.store_id=r.store_id
                            AND o.order_id=r.order_id AND o.fulfillment_status IN ('PREPARING','READY')))
                    """, Integer.class, storeId, batch.id(), timestamp(now));
            int available = Math.max(0, batch.remaining() - (held == null ? 0 : held));
            int take = Math.min(remaining, available);
            if (take > 0) {
                allocations.add(new Allocation(productId, batch.id(), take, batch.expiryDate()));
                remaining -= take;
            }
            if (remaining == 0) break;
        }
        if (remaining > 0) {
            throw new ApiException(409, "Insufficient sellable stock", "INSUFFICIENT_SELLABLE_STOCK");
        }
        return allocations;
    }

    private void changeOrderStatus(int storeId, long orderId, int actorId, long expectedVersion,
            String status, String idempotencyKey) {
        String from = jdbc.query("""
                SELECT fulfillment_status FROM customer_order WHERE store_id=? AND order_id=? FOR UPDATE
                """, (rs, row) -> rs.getString(1), storeId, orderId).stream()
                .findFirst().orElseThrow(() -> new ApiException(404, "Order not found"));
        int changed = jdbc.update("""
                UPDATE customer_order SET fulfillment_status=?,version=version+1
                WHERE store_id=? AND order_id=? AND version=?
                """, status, storeId, orderId, expectedVersion);
        if (changed != 1) throw new ApiException(409, "Order version changed", "ORDER_VERSION_CONFLICT");
        jdbc.update("""
                INSERT INTO customer_order_status_history(store_id,order_id,actor_user_id,actor_type,
                    from_status,to_status,idempotency_key)
                VALUES (?,?,?,'USER',?,?,?)
                """, storeId, orderId, actorId, from, status, idempotencyKey);
        switch (status) {
            case "PREPARING" -> inbox.order(storeId,orderId,ORDER_PREPARING,0);
            case "READY" -> inbox.order(storeId,orderId,ORDER_READY,0);
            case "COMPLETED" -> inbox.order(storeId,orderId,ORDER_COMPLETED,0);
            case "CANCELLED" -> inbox.order(storeId,orderId,ORDER_CANCELLED,0);
        }
    }

    private static final class ExpiredOrderException extends ApiException {
        private ExpiredOrderException(String message, String code) {
            super(409, message, code);
        }
    }

    private boolean expireIfNeeded(int storeId, long orderId, OrderView order) {
        if ("PENDING_PAYMENT".equals(order.fulfillmentStatus()) && !order.expiresAt().isAfter(Instant.now())) {
            int changed = jdbc.update("""
                    UPDATE customer_order SET fulfillment_status='EXPIRED',version=version+1
                    WHERE store_id=? AND order_id=? AND fulfillment_status='PENDING_PAYMENT'
                    """, storeId, orderId);
            if (changed == 0) return true;
            jdbc.update("""
                    INSERT INTO customer_order_status_history(store_id,order_id,actor_user_id,actor_type,
                        from_status,to_status,idempotency_key)
                    VALUES (?,?,NULL,'SYSTEM','PENDING_PAYMENT','EXPIRED',?)
                    """, storeId, orderId, "expiry-" + orderId);
            inbox.order(storeId, orderId, ORDER_EXPIRED, 0);
            jdbc.update("""
                    UPDATE inventory_reservation SET status='EXPIRED',version=version+1
                    WHERE store_id=? AND order_id=? AND status='HELD'
                    """, storeId, orderId);
            jdbc.update("""
                    UPDATE payment_attempt SET status='EXPIRED'
                    WHERE store_id=? AND order_id=? AND status='PENDING'
                    """, storeId, orderId);
            return true;
        }
        return false;
    }

    private PaymentView paymentView(int storeId, long orderId, boolean creating) {
        PaymentAccountView account = account(storeId);
        var attempt = jdbc.query("""
                SELECT status,amount,transfer_reference,created_at,expires_at FROM payment_attempt
                WHERE store_id=? AND order_id=? ORDER BY created_at DESC,payment_attempt_id DESC
                """, (rs, row) -> new Object[] {rs.getString(1), rs.getBigDecimal(2), rs.getString(3),
                        rs.getTimestamp(4).toInstant(), rs.getTimestamp(5).toInstant()},
                storeId, orderId).stream().findFirst().orElse(null);
        var order = storeOrder(storeId, orderId);
        String status = attempt == null ? null : (String) attempt[0];
        boolean online = ONLINE.equals(order.paymentMethod());
        boolean show = "PENDING".equals(status) && "UNPAID".equals(order.paymentStatus())
                && "PENDING_PAYMENT".equals(order.fulfillmentStatus()) && account != null
                && ((!online && creating) || (online && sepay.accepts(storeId, account) && ((String) attempt[2]).startsWith(sepay.prefix())));
        String reference = show ? (String) attempt[2] : null;
        String qr = show && online ? "https://qr.sepay.vn/img?acc=" + account.accountNumber()
                + "&bank=" + account.bankCode() + "&amount=" + order.totalAmount().toBigIntegerExact()
                + "&des=" + reference : null;
        return new PaymentView(orderId, order.paymentStatus(), status,
                show ? account.bankCode() : null, show ? account.accountNumber() : null,
                show ? account.accountName() : null, show ? (BigDecimal) attempt[1] : null,
                reference, reference, attempt == null ? null : (Instant) attempt[3],
                attempt == null ? null : (Instant) attempt[4], order.paymentMethod(), qr, order.fulfillmentStatus());
    }

    // Upgrade fixtures also read historical schemas predating V42.
    private static String method(java.sql.ResultSet rs) throws java.sql.SQLException {
        var metadata = rs.getMetaData();
        for (int i = metadata.getColumnCount(); i > 0; i--) {
            if ("payment_method".equalsIgnoreCase(metadata.getColumnLabel(i)))
                return ONLINE.equals(rs.getString(i)) ? ONLINE : PICKUP;
        }
        return PICKUP;
    }

    private OrderView customerOrder(int storeId, int customerId, long orderId) {
        return orderView("store_id=? AND customer_user_id=? AND order_id=?", storeId, customerId, orderId);
    }

    private OrderView storeOrder(int storeId, long orderId) {
        return orderView("store_id=? AND order_id=?", storeId, orderId);
    }

    private OrderView orderView(String where, Object... args) {
        var order = jdbc.query("""
                SELECT *
                FROM customer_order WHERE """ + " " + where,
                (rs, row) -> new OrderView(rs.getLong("order_id"), rs.getString("fulfillment_status"), rs.getString("payment_status"), rs.getString("currency"),
                        rs.getBigDecimal("subtotal"), rs.getBigDecimal("savings"), rs.getBigDecimal("total_amount"), rs.getBigDecimal("paid_amount"),
                        rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("expires_at").toInstant(), rs.getLong("version"), List.of(), method(rs)),
                args).stream().findFirst().orElseThrow(() -> new ApiException(404, "Order not found"));
        List<OrderItem> items = jdbc.query("""
                SELECT i.product_id,product_name,SUM(quantity) quantity,unit_price,
                    SUM(discount_amount) discount_amount,SUM(line_total) line_total
                 ,MAX(p.image_url)
                FROM customer_order_item i LEFT JOIN product p USING(store_id,product_id)
                WHERE i.store_id=? AND i.order_id=?
                GROUP BY i.product_id,product_name,unit_price ORDER BY i.product_id,unit_price
                """, (rs, row) -> new OrderItem(rs.getInt(1), rs.getString(2), rs.getInt(3),
                rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getString(7)), args[0],
                args[args.length - 1]);
        return new OrderView(order.orderId(), order.fulfillmentStatus(), order.paymentStatus(), order.currency(),
                order.subtotal(), order.savings(), order.totalAmount(), order.paidAmount(), order.createdAt(),
                order.expiresAt(), order.version(), items, order.paymentMethod());
    }

    private static int pageOffset(int page, int size) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new ApiException(400, "Expected page >= 0, pageSize 1 to 100 and offset <= 2147483647.",
                    "INVALID_PAGINATION");
        }
        return page * size;
    }

    /** A pending order that no sweep has closed yet is shown as expired. Stored columns keep the indexes usable. */
    private static final String OPEN = "fulfillment_status='PENDING_PAYMENT' AND expires_at>CURRENT_TIMESTAMP(6)";
    private static final String OVERDUE = "fulfillment_status='PENDING_PAYMENT' AND expires_at<=CURRENT_TIMESTAMP(6)";

    private List<OrderSummary> orderSummaries(String filter, Object... args) {
        return orderSummariesFrom("customer_order", filter, args);
    }

    private List<OrderSummary> orderSummariesFrom(String source, String filter, Object... args) {
        int page = (Integer) args[args.length - 2];
        int size = (Integer) args[args.length - 1];
        int offset = pageOffset(page, size);
        Object[] queryArgs = java.util.Arrays.copyOf(args, args.length - 2);
        Object[] all = java.util.Arrays.copyOf(queryArgs, queryArgs.length + 2);
        all[queryArgs.length] = size;
        all[queryArgs.length + 1] = offset;
        var orders = jdbc.query("""
                SELECT order_id,payment_status,total_amount,created_at,expires_at,version,payment_method,
                  CASE WHEN %s THEN 'EXPIRED' ELSE fulfillment_status END AS effective_status
                FROM %s WHERE %s ORDER BY created_at DESC,order_id DESC LIMIT ? OFFSET ?
                """.formatted(OVERDUE, source, filter),
                (rs, row) -> new OrderSummary(rs.getLong("order_id"), rs.getString("effective_status"), rs.getString("payment_status"),
                        rs.getBigDecimal("total_amount"), rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("expires_at").toInstant(),
                        rs.getLong("version"), method(rs), null, null, 0, 0), all);
        if (orders.isEmpty()) return orders;
        var ids = new ArrayList<Object>();
        ids.add(args[0]);
        orders.forEach(o -> ids.add(o.orderId()));
        record Preview(long id, String name, String image, int units, int products) {}
        var previews = jdbc.query("""
                SELECT i.order_id,i.product_name,p.image_url,SUM(i.quantity),i.product_id
                FROM customer_order_item i LEFT JOIN product p ON p.store_id=i.store_id AND p.product_id=i.product_id
                WHERE i.store_id=? AND i.order_id IN (%s)
                GROUP BY i.order_id,i.product_id,i.product_name,p.image_url ORDER BY i.product_id
                """.formatted(String.join(",", java.util.Collections.nCopies(orders.size(), "?"))),
                (rs,n) -> new Preview(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getInt(4),1),ids.toArray())
                .stream().collect(java.util.stream.Collectors.toMap(Preview::id, x -> x, (x,y) ->
                        new Preview(x.id(),x.name(),x.image(),x.units()+y.units(),x.products()+1)));
        return orders.stream().map(o -> {
            var p = previews.get(o.orderId());
            return p == null ? o : new OrderSummary(o.orderId(),o.fulfillmentStatus(),o.paymentStatus(),
                    o.totalAmount(),o.createdAt(),o.expiresAt(),o.version(),o.paymentMethod(),
                    p.name(),p.image(),p.units(),p.products());
        }).toList();
    }

    private QuoteView quote(int storeId, int customerId, long quoteId) {
        var header = jdbc.query("""
                SELECT cart_version,currency,quoted_at,expires_at,subtotal,savings,total_amount
                FROM checkout_quote WHERE store_id=? AND customer_user_id=? AND quote_id=?
                """, (rs, row) -> new Object[] {rs.getLong(1),rs.getString(2),rs.getTimestamp(3).toInstant(),
                        rs.getTimestamp(4).toInstant(),rs.getBigDecimal(5),rs.getBigDecimal(6),rs.getBigDecimal(7)},
                storeId, customerId, quoteId).stream().findFirst().orElseThrow();
        return new QuoteView(quoteId, (long) header[0], (String) header[1], (Instant) header[2],
                (Instant) header[3], quoteItems(storeId, quoteId), (BigDecimal) header[4],
                (BigDecimal) header[5], (BigDecimal) header[6], location(storeId));
    }

    private List<QuoteItem> quoteItems(int storeId, long quoteId) {
        return jdbc.query("""
                SELECT i.product_id,product_name,quantity,unit_price,discount_amount,line_total
                ,p.image_url FROM checkout_quote_item i LEFT JOIN product p USING(store_id,product_id)
                WHERE i.store_id=? AND i.quote_id=? ORDER BY quote_item_id
                """, (rs, row) -> new QuoteItem(rs.getInt(1),rs.getString(2),rs.getInt(3),
                        rs.getBigDecimal(4),rs.getBigDecimal(5),rs.getBigDecimal(6),rs.getString(7)), storeId, quoteId);
    }

    private static boolean sameQuotePricing(List<QuoteItem> frozen, List<CartLineView> current) {
        if (frozen.size() != current.size()) return false;
        var quotedByProduct = new HashMap<Integer, QuoteItem>();
        frozen.forEach(item -> quotedByProduct.put(item.productId(), item));
        for (CartLineView line : current) {
            QuoteItem quoted = quotedByProduct.get(line.productId());
            if (quoted == null || quoted.quantity() != line.quantity()
                    || quoted.unitPrice().compareTo(line.unitPrice()) != 0
                    || quoted.discountAmount().compareTo(line.discountAmount()) != 0
                    || quoted.lineTotal().compareTo(line.lineTotal()) != 0) return false;
        }
        return true;
    }

    private PaymentAccountView account(int storeId) {
        return jdbc.query("""
                SELECT bank_code,account_number,account_name,version FROM store_payment_account WHERE store_id=?
                """, (rs, row) -> new PaymentAccountView(true, rs.getString(1),rs.getString(2),rs.getString(3),rs.getLong(4)),
                storeId).stream().findFirst().orElse(null);
    }

    private RefundView refundView(int storeId, long refundId) {
        return jdbc.query("""
                SELECT refund_id,order_id,amount,reason,reference,created_at FROM manual_refund
                WHERE store_id=? AND refund_id=?
                """, (rs, row) -> new RefundView(rs.getLong(1),rs.getLong(2),rs.getBigDecimal(3),
                        rs.getString(4),rs.getString(5),rs.getTimestamp(6).toInstant()), storeId, refundId)
                .stream().findFirst().orElseThrow(() -> new ApiException(404, "Refund not found"));
    }

    private StoreRow requireStore(String slug) {
        StoreRow store = storefront.publicStore(slug);
        if (store == null) throw new ApiException(404, "Store not found");
        return store;
    }

    private void lockCustomer(int customerId) {
        jdbc.queryForObject("SELECT user_id FROM app_user WHERE user_id=? FOR UPDATE", Integer.class, customerId);
    }

    private void lockQuotedProductsAndPromotions(int storeId, long quoteId) {
        List<Integer> productIds = jdbc.queryForList("""
                SELECT product_id FROM checkout_quote_item WHERE store_id=? AND quote_id=? ORDER BY product_id
                """, Integer.class, storeId, quoteId);
        for (int productId : productIds) {
            jdbc.queryForObject("SELECT product_id FROM product WHERE store_id=? AND product_id=? FOR UPDATE",
                    Integer.class, storeId, productId);
        }
        jdbc.query("""
                SELECT p.promotion_id FROM campaign_promotion p JOIN campaign c
                    ON c.store_id=p.store_id AND c.campaign_id=p.campaign_id
                WHERE p.store_id=? AND c.status='ACTIVE' AND p.layout_id=c.selected_layout_id FOR UPDATE
                """, (rs, row) -> rs.getLong(1), storeId);
    }

    private long insert(String sql, String keyColumn, Object... values) {
        var key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement(sql, new String[] {keyColumn});
            for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
            return statement;
        }, key);
        Number value = key.getKey();
        if (value == null) throw new IllegalStateException("Database did not return generated " + keyColumn);
        return value.longValue();
    }

    private static java.sql.Timestamp timestamp(Instant value) { return java.sql.Timestamp.from(value); }
    private static ApiException idempotencyConflict() {
        return new ApiException(409, "Idempotency key was already used with a different request",
                "IDEMPOTENCY_KEY_CONFLICT");
    }
    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private void markManualReview(long eventId, AttemptRow attempt) {
        inbox.reconciliation(eventId);
        jdbc.update("""
                UPDATE sepay_webhook_event SET status='MANUAL_REVIEW',processed_at=CURRENT_TIMESTAMP(6)
                WHERE webhook_event_id=?
                """, eventId);
        if (attempt == null) return;
        jdbc.update("""
                UPDATE payment_attempt SET status='MANUAL_REVIEW'
                WHERE store_id=? AND payment_attempt_id=? AND status='PENDING'
                """, attempt.storeId(), attempt.id());
        jdbc.update("""
                UPDATE customer_order SET payment_status='REVIEW_REQUIRED',version=version+1
                WHERE store_id=? AND order_id=? AND payment_status='UNPAID'
                """, attempt.storeId(), attempt.orderId());
    }

    private record QuoteRow(long cartId, long cartVersion, BigDecimal totalAmount, String status, Instant expiresAt) {}
    private record BatchRow(int id, int remaining, LocalDate expiryDate) {}
    private record Allocation(int productId, int batchId, int quantity, LocalDate expiryDate,
            int remaining, String batchStatus) {
        Allocation(int productId, int batchId, int quantity, LocalDate expiryDate) {
            this(productId, batchId, quantity, expiryDate, 0, "ACTIVE");
        }
    }
    private record AttemptRow(long id, int storeId, long orderId, BigDecimal amount, String status, Instant expiresAt) {}
    private record OrderSettlement(String fulfillmentStatus, String paymentStatus, Instant expiresAt, int customerId) {}
    private record ReservationRow(long reservationId, String status, Instant expiresAt) {}
    public record VerifiedTransfer(String providerTransactionId, String direction, String bankCode,
            String accountNumber, String transferReference, BigDecimal amount, String payloadSha256) {}
    public record TransferResult(long eventId, String status, boolean duplicate) {}
    private record SaleItem(int productId, int quantity, BigDecimal price, BigDecimal cost) {}
}
