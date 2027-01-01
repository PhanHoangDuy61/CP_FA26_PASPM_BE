package vn.edu.fpt.paspm.notification;

public enum Notice {
    ANALYSIS_SYSTEM_ERROR("Analysis system error", "A system error interrupted analysis #%s.", "MINING_REQUEST", "SYSTEM_ADMIN"),
    CAMPAIGN_ACTIVATED("Campaign activated", "Campaign #%s is now active.", "CAMPAIGN", "STORE_ADMIN"),
    MINING_COMPLETED("Mining completed", "Results are ready for mining request #%s.", "MINING_REQUEST", "MERCHANDISER"),
    MINING_FAILED("Mining failed", "Mining request #%s failed.", "MINING_REQUEST", "MERCHANDISER"),
    ORDER_EXPIRED("Order expired", "Order #%s has expired. The items are no longer held.", "ORDER", "END_CUSTOMER"),
    ORDER_CANCELLED("Order cancelled", "Order #%s has been cancelled.", "ORDER", "END_CUSTOMER"),
    ORDER_COMPLETED("Order completed", "Order #%s is complete.", "ORDER", "END_CUSTOMER"),
    ORDER_CREATED("Order placed", "Your order #%s has been placed.", "ORDER", "END_CUSTOMER"),
    ORDER_PAYMENT_SUCCEEDED("Payment successful", "We received your payment for order #%s.", "ORDER", "END_CUSTOMER"),
    ORDER_PREPARING("Preparing your order", "The store is preparing order #%s.", "ORDER", "END_CUSTOMER"),
    ORDER_READY("Ready for pickup", "Order #%s is ready for pickup.", "ORDER", "END_CUSTOMER"),
    PAYMENT_RECONCILIATION_REQUIRED("Payment reconciliation required", "Review transaction #%s in the reconciliation list.", "RECONCILIATION_EVENT", "SYSTEM_ADMIN"),
    PAYMENT_REQUIRED("Payment required", "Please complete payment for order #%s.", "ORDER", "END_CUSTOMER"),
    PRIORITY_STRENGTH_UPDATED("Priority Strength policy updated", "The new Priority Strength limit is %s.", "LAMBDA_POLICY", "MERCHANDISER"),
    PRODUCT_EXPIRING_SOON("Product expiring soon", "%s · Batch #%s expires on %s.", "INVENTORY_BATCH", "STORE_ADMIN"),
    SNAPSHOT_COMPLETED("Snapshot ready", "Snapshot #%s is ready.", "SNAPSHOT", "MERCHANDISER"),
    SNAPSHOT_FAILED("Snapshot creation failed", "We could not create the snapshot. Please try again.", "SNAPSHOT", "MERCHANDISER"),
    STORE_ORDER_CREATED("New order", "You received order #%s.", "ORDER", "STORE_ADMIN"),
    STORE_ORDER_PAID("Payment received", "The customer paid for order #%s.", "ORDER", "STORE_ADMIN"),
    STORE_WEIGHTS_UPDATED("Store weights updated", "Store weights were updated to version %s.", "UTILITY_CONFIG", "STORE_ADMIN");

    final String title, entity, role;
    private final String template;

    Notice(String title, String template, String entity, String role) {
        this.title = title;
        this.template = template;
        this.entity = entity;
        this.role = role;
    }

    public String message(Object... values) {
        return template.formatted(values);
    }

    String reconciliation(Long event, Integer store) {
        if (event == null) return "A store needs to reconcile a payment.";
        if (store == null) return "A payment has not been matched to a store.";
        return message(event);
    }

    // V43 stored rendered Vietnamese text. Preserve the historical values, never fetch current settings.
    String legacyMessage(Long id, Integer store, String original) {
        return switch (this) {
            case PAYMENT_RECONCILIATION_REQUIRED -> reconciliation(id, store);
            case PRIORITY_STRENGTH_UPDATED, STORE_WEIGHTS_UPDATED ->
                    message(original.substring(original.lastIndexOf(' ') + 1));
            case PRODUCT_EXPIRING_SOON -> {
                int marker = original.lastIndexOf(" · Lô #");
                int date = original.lastIndexOf(' ');
                yield marker < 0 || date <= marker ? "Batch #" + id + " is expiring soon."
                        : message(original.substring(0,marker), id, original.substring(date+1).replace(".", ""));
            }
            case SNAPSHOT_FAILED -> message();
            default -> message(id);
        };
    }
}
