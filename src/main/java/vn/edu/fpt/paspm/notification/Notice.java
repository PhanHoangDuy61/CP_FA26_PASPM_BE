package vn.edu.fpt.paspm.notification;

public enum Notice {
    ANALYSIS_SYSTEM_ERROR("Phân tích gặp lỗi hệ thống", "MINING_REQUEST", "SYSTEM_ADMIN"),
    CAMPAIGN_ACTIVATED("Chiến dịch đã triển khai", "CAMPAIGN", "STORE_ADMIN"),
    MINING_COMPLETED("Phân tích hoàn tất", "MINING_REQUEST", "MERCHANDISER"),
    MINING_FAILED("Phân tích thất bại", "MINING_REQUEST", "MERCHANDISER"),
    ORDER_CANCELLED("Đơn hàng đã hủy", "ORDER", "END_CUSTOMER"),
    ORDER_COMPLETED("Đơn hàng hoàn tất", "ORDER", "END_CUSTOMER"),
    ORDER_CREATED("Đặt hàng thành công", "ORDER", "END_CUSTOMER"),
    ORDER_PAYMENT_SUCCEEDED("Thanh toán thành công", "ORDER", "END_CUSTOMER"),
    ORDER_PREPARING("Đang chuẩn bị đơn hàng", "ORDER", "END_CUSTOMER"),
    ORDER_READY("Đơn hàng sẵn sàng", "ORDER", "END_CUSTOMER"),
    PAYMENT_RECONCILIATION_REQUIRED("Cần đối soát thanh toán", "RECONCILIATION_EVENT", "SYSTEM_ADMIN"),
    PAYMENT_REQUIRED("Vui lòng thanh toán", "ORDER", "END_CUSTOMER"),
    PRIORITY_STRENGTH_UPDATED("Chính sách Priority Strength đã cập nhật", "LAMBDA_POLICY", "MERCHANDISER"),
    PRODUCT_EXPIRING_SOON("Sản phẩm sắp hết hạn", "INVENTORY_BATCH", "STORE_ADMIN"),
    SNAPSHOT_COMPLETED("Snapshot đã sẵn sàng", "SNAPSHOT", "MERCHANDISER"),
    SNAPSHOT_FAILED("Tạo Snapshot thất bại", "SNAPSHOT", "MERCHANDISER"),
    STORE_ORDER_CREATED("Có đơn hàng mới", "ORDER", "STORE_ADMIN"),
    STORE_ORDER_PAID("Khách đã thanh toán", "ORDER", "STORE_ADMIN"),
    STORE_WEIGHTS_UPDATED("Trọng số cửa hàng đã cập nhật", "UTILITY_CONFIG", "STORE_ADMIN");

    final String title, entity, role;
    Notice(String title, String entity, String role) {
        this.title = title;
        this.entity = entity;
        this.role = role;
    }
}
