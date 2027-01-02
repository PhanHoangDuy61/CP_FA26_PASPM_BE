# PASPM — Trung tâm thông báo dùng chung

**Hợp đồng v1 đã chốt cho BE và FE.** Dùng mock cho đến khi branch được triển khai. OpenAPI riêng nằm cùng thư mục trong `notifications.openapi.json`. Tên nhánh F13 chỉ dùng để tổ chức công việc, chưa đổi số hiệu chức năng trong SRS.

## 1. Giao tiếp với FE

Dùng Bearer token hiện tại. Cả bốn role đọc hộp thư cá nhân. Không nhận userId, role, storeId hay email để chọn người nhận. Không có API gửi thông báo từ trình duyệt.

| API | Kết quả 200 |
|---|---|
| GET /api/notifications?page=0&pageSize=20&unreadOnly=false | `{items,page,pageSize,totalElements}`. Trang từ 0, kích thước 1–100. true chỉ lấy chưa đọc. Mới nhất trước theo createdAt rồi notificationId giảm dần. Trang rỗng trả items=[] và giữ tổng sau lọc. |
| GET /api/notifications/unread-count | `{"unreadCount":3}` trên toàn bộ phạm vi hiện tại, độc lập trang. |
| PATCH /api/notifications/{id}/read | Không body. Trả bản ghi đầy đủ với isRead=true, kể cả khi đã đọc. |
| PATCH /api/notifications/read-all | Không body. Trả `{"updatedCount":3}`. Áp dụng toàn hộp thư hiện hành, kể cả ngoài trang. Chỉ cập nhật các dòng đã tồn tại tại thời điểm thực hiện. Gọi lại khi không có tin mới trả 0. |

Mẫu một dòng cho khách hàng (dữ liệu minh họa)

```json
{"notificationId":101,"type":"ORDER_PAYMENT_SUCCEEDED","title":"Payment successful","message":"We received your payment for order #3.","entityType":"ORDER","entityId":3,"storeId":2,"storeSlug":"bach-hoa","isRead":false,"createdAt":"2026-12-25T07:16:00Z"}
```

ID là số nguyên dương. entityId và storeId có thể null khi không có bản ghi đích hoặc phạm vi toàn hệ thống. Bổ sung storeSlug nullable vì F12 của Customer định tuyến bằng slug. Đọc slug hiện hành khi trả dữ liệu. createdAt là thời điểm UTC, FE hiển thị theo múi giờ người dùng. title và message là văn bản thuần bằng tiếng Anh cho cả thông báo mới và lịch sử. FE hiển thị nguyên văn, trừ trang khách hàng bằng tiếng Việt (mục 6). Tên sản phẩm được giữ theo dữ liệu cửa hàng. Không dùng message để suy ra ID, trạng thái hay quyền.

Lỗi theo mẫu `{"error":"Notification not found","code":"NOTIFICATION_NOT_FOUND"}`. 400 tham số sai, 401 chưa đăng nhập hoặc phiên hết hạn, 403 vai trò hoặc Store bị chặn, 404 tin không tồn tại hoặc ngoài phạm vi. Không tiết lộ chủ sở hữu. Đích đã bị xóa hoặc mất quyền thì quay về danh sách phù hợp.

## 2. Danh mục sự kiện và điều hướng

S = SYSTEM_ADMIN, M = MERCHANDISER, A = STORE_ADMIN, C = END_CUSTOMER. M và A chỉ thuộc Store của sự kiện. C chỉ là chủ đơn. M nhận kết quả công việc do mình khởi tạo. Chính sách toàn hệ thống gửi đến M đang hoạt động.

| type | Nhận | entityType và entityId | Điều kiện phát và đích mở |
|---|---|---|---|
| ANALYSIS_SYSTEM_ERROR | S | MINING_REQUEST / requestId | F05 thất bại do hạ tầng hoặc engine. Mở tiến độ theo storeId và requestId. Loại lỗi nhập liệu, quota và từ chối do quyền. |
| PAYMENT_RECONCILIATION_REQUIRED | S, A | RECONCILIATION_EVENT / eventId | F12 ghi nhận sự kiện cần đối soát. Chưa gán Store thì mở đối soát hệ thống. Đã gán Store thì A của Store nhận eventId để mở đối soát. S chỉ nhận cảnh báo tổng quát với entityId, storeId và storeSlug đều null. |
| PRIORITY_STRENGTH_UPDATED | M | LAMBDA_POLICY / null | F03 thay đổi lambdaMax, mở cấu hình trọng số để xem chính sách. |
| SNAPSHOT_COMPLETED | M | SNAPSHOT / snapshotId | Snapshot READY, mở chi tiết. |
| SNAPSHOT_FAILED | M | SNAPSHOT / null | Tạo snapshot lỗi xử lý, mở danh sách. Không phát cho lỗi kiểm tra đầu vào. |
| MINING_COMPLETED | M | MINING_REQUEST / requestId | Request COMPLETED, mở kết quả. |
| MINING_FAILED | M | MINING_REQUEST / requestId | Request FAILED, kể cả run TIMED_OUT. Hiển thị lý do an toàn, không báo hai lần cho run và request. |
| PRODUCT_EXPIRING_SOON | M, A | INVENTORY_BATCH / batchId | Dùng điều kiện lô đến hạn đẩy bán của F03 theo ngày địa phương. Mở danh sách lô cần ưu tiên. |
| STORE_WEIGHTS_UPDATED | A | UTILITY_CONFIG / null | alpha, beta hoặc lambda của Store thay đổi. Mở cấu hình chỉ đọc. |
| CAMPAIGN_ACTIVATED | A | CAMPAIGN / campaignId | Chiến dịch thực sự chuyển ACTIVE, không phát ở bước gửi duyệt. |
| STORE_ORDER_CREATED | A | ORDER / orderId | Đơn mới đã lưu. Mở chi tiết quản lý đơn. |
| STORE_ORDER_PAID | A | ORDER / orderId | Lần đầu xác nhận PAID, gồm cả thu tiền tại quầy. |
| ORDER_CREATED | C | ORDER / orderId | Đặt thành công, chưa hàm ý đã trả tiền. |
| ORDER_PREPARING | C | ORDER / orderId | Đơn chuyển PREPARING. |
| ORDER_READY | C | ORDER / orderId | Đơn chuyển READY, có thể nhận hàng. |
| PAYMENT_REQUIRED | C | ORDER / orderId | Tạo mới yêu cầu SePay đang chờ. Mở thanh toán, gọi GET payment trước khi hiện QR. Không phát khi tái sử dụng yêu cầu hoặc trả tại quầy. |
| ORDER_PAYMENT_SUCCEEDED | C | ORDER / orderId | Đơn chuyển PAID. Không phát khi chỉ nhận webhook hoặc cần đối soát. |
| ORDER_COMPLETED | C | ORDER / orderId | Đã hoàn tất giao nhận. |
| ORDER_EXPIRED | C | ORDER / orderId | Once when a pending order expires, for either payment method. |
| ORDER_CANCELLED | C | ORDER / orderId | Đơn chuyển CANCELLED. Không tự đổi EXPIRED thành CANCELLED. |

Đơn của C mở theo storeSlug và orderId. A mở theo orderId trong Store hiện tại. Với thông báo thanh toán cũ, nếu đã trả, hủy, hết hạn hoặc cần đối soát thì không cho chuyển thêm. Tin cũ giữ nguyên nội dung lịch sử. Kiểu chưa biết vẫn hiển thị và đánh dấu đọc được, không tự tạo URL.

## 3. Tích hợp trung tâm thông báo

- Dùng một biểu tượng chuông chung, badge số chưa đọc, tab Tất cả / Chưa đọc, phân trang, đọc một tin và đọc tất cả. Xử lý đang tải, rỗng, lỗi và thử lại. Phân biệt chưa đọc bằng chữ hoặc biểu tượng ngoài màu sắc.
- Gọi unread-count khi đăng nhập, khi quay lại tab và mỗi 30 giây khi tab hiện. Khi mở bảng, tải lại danh sách và đồng bộ cùng nhịp kể cả khi số lượng không đổi. Tránh gọi chồng, tăng khoảng chờ khi gặp lỗi. Dừng khi đăng xuất hoặc ẩn tab. Xóa cache khi đổi tài khoản, role hoặc Store. Polling có thể làm Railway ít ngủ hơn.
- Sau PATCH thành công, tải lại số chưa đọc và danh sách đang xem. Nếu hết dòng ở trang cuối, lùi một trang. Không tự đánh dấu khi chỉ mở bảng. Khi PATCH lỗi giữ trạng thái cũ, cho thử lại.
- Đọc thông báo không xác nhận nhận hàng, không thu tiền, không kích hoạt campaign. Trạng thái thực tế lấy từ API nghiệp vụ.

## 4. Ràng buộc BE

- Ghi trực tiếp vào hộp thư trong cùng giao dịch nghiệp vụ. Chỉ đọc được sau commit. Lỗi snapshot bị rollback phải được ghi nhận riêng sau rollback với mã riêng cho mỗi lần xử lý. Không gửi tin thành công khi giao dịch rollback. Không bật Scheduled Mining.
- Mỗi người nhận có trạng thái đọc độc lập. Ràng buộc duy nhất theo người nhận, role, phạm vi và khóa sự kiện ổn định. Dùng phiên bản chính sách/cấu hình, mã thao tác snapshot, requestId + kết quả cuối, batchId + expiryDate, lần kích hoạt campaign, orderId + mốc nghiệp vụ hoặc attemptId. Không dùng timestamp lần gửi. Retry webhook dùng cùng mốc PAID. Không lặp cảnh báo lô mỗi lần quét.
- Kiểm tra phạm vi lúc tạo và cả ba thao tác đọc, đếm, cập nhật. Staff phải còn thuộc Store và đúng quyền. S không nhận thông tin tài khoản ngân hàng, payload hay token. Không đưa OTP, QR hoặc bí mật vào tin. Không xóa lịch sử khi đánh dấu đọc.
- F12 giữ nguyên. SePay hợp lệ ghi PAID / CONFIRMED và tiêu thụ lượng giữ FEFO một lần. Khi Store Admin xác nhận giao hàng từ READY, chuyển COMPLETED và tạo đúng một giao dịch F04. Trả tại quầy dùng thao tác thu tiền và hoàn tất hiện có, ghi PAID, trừ tồn FEFO và tạo F04 một lần. Không cần nút xác nhận thứ hai. Tin PAID và COMPLETED là hai mốc riêng. Module thông báo không ghi đơn, kho hay F04.

## 5. Nghiệm thu

- Test bốn role, hai Store, hai Customer. ID khác chủ trả 404. Đọc tất cả không thay đổi người khác. Kiểm tra mất quyền, phân trang và tin đến trong lúc đánh dấu đọc.
- Test retry, hai request đồng thời, webhook lặp, lỗi rollback, timeout mining, lô hết hạn hoặc hết hàng và campaign kích hoạt lại. Kiểm tra số tin theo từng người nhận và đúng một lần trừ tồn, tạo sale ở mỗi phương thức.
- Cảnh báo hạn dùng quét sau khi khởi động một phút, sau đó mỗi 30 phút. Mỗi người nhận có tối đa một tin cho cùng lô và ngày hết hạn.

## 6. Ngôn ngữ và phiên trên trang khách hàng (DEC-20270101-02)

- Trên trang khách, mọi chữ của chuông và bảng theo nút EN | VI, kể cả giờ tương đối và ngày. Trang nhân viên luôn là tiếng Anh. API không đổi.
- Với tiếng Việt, FE viết `title` và `message` từ `type` và số đơn (`entityId`) cho ORDER_CREATED, ORDER_PREPARING, ORDER_READY, ORDER_COMPLETED, ORDER_CANCELLED, ORDER_EXPIRED, PAYMENT_REQUIRED và ORDER_PAYMENT_SUCCEEDED. Với tiếng Anh, type lạ hoặc không có số đơn, hiện nguyên văn chữ của server.
- Lần đọc nền (mỗi 30 giây và khi quay lại tab) không được dùng lượt làm mới phiên. Server chỉ cho 30 lượt trong 15 phút. Gặp 401 thì bỏ qua lần đọc đó. Dừng hẳn khi khách đăng xuất.
- Chuông trên trang khách cao và rộng 44 px. Bảng nằm trọn trong màn hình ở 320 px.
