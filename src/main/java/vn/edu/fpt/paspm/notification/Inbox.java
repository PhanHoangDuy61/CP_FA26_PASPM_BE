package vn.edu.fpt.paspm.notification;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import static vn.edu.fpt.paspm.notification.Notice.*;

/** Writes participate in the caller's transaction. The inbox itself is the durable delivery record. */
@Component
public class Inbox {
    private final JdbcTemplate jdbc;
    public Inbox(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void send(Notice type, Integer store, Integer recipient, Long entity, String key, String message) {
        deliver(type, type.role, store, recipient, entity, key, message);
        if (type == PRODUCT_EXPIRING_SOON)
            deliver(type, "MERCHANDISER", store, recipient, entity, key, message);
    }

    private void deliver(Notice type, String role, Integer store, Integer recipient, Long entity,
                         String key, String message) {
        boolean staff = role.equals("MERCHANDISER") || role.equals("STORE_ADMIN");
        if (role.equals("END_CUSTOMER") && recipient == null) throw new IllegalArgumentException("Missing customer");
        if (staff && store == null && type != PRIORITY_STRENGTH_UPDATED) throw new IllegalArgumentException("Missing store");
        var params = new java.util.ArrayList<Object>();
        params.add(role);
        if (staff && store!=null) params.add(store);
        if (recipient!=null) params.add(recipient);
        params.add(type.name());
        params.add(key);
        var users = jdbc.query("""
                SELECT u.user_id,u.store_id FROM app_user u JOIN role r ON r.role_id=u.role_id
                LEFT JOIN store s ON s.store_id=u.store_id
                WHERE r.code=? AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL
                """ + (staff ? " AND s.status='ACTIVE'" : "")
                + (staff && store!=null ? " AND u.store_id=?" : "")
                + (recipient!=null ? " AND u.user_id=?" : "")
                + " AND NOT EXISTS (SELECT 1 FROM notification_inbox n WHERE n.recipient_id=u.user_id"
                + " AND n.recipient_role=r.code AND n.scope_id=" + (staff ? "u.store_id" : "0")
                + " AND n.event_type=? AND n.event_key=?)",
                (rs,i) -> new int[]{rs.getInt(1),staff ? rs.getInt(2) : 0},params.toArray());
        for (var user : users) {
            try {
                jdbc.update("""
                        INSERT INTO notification_inbox(recipient_id,recipient_role,scope_id,event_type,event_key,
                            title,message,entity_type,entity_id,store_id) VALUES (?,?,?,?,?,?,?,?,?,?)
                        """,user[0],role,user[1],type.name(),key,type.title,message,type.entity,entity,store);
            } catch (DuplicateKeyException alreadyDelivered) {
                // Preserve the original message, created_at and read state on retry.
            }
        }
    }

    public void order(int store, long id, Notice type, long milestone) {
        int customer = jdbc.queryForObject("SELECT customer_user_id FROM customer_order WHERE store_id=? AND order_id=?",
                Integer.class,store,id);
        String message = "Đơn hàng #" + id + " · ";
        String key = id + ":" + milestone;
        send(type,store,customer,id,key,message + type.title);
        if (type == ORDER_CREATED || type == ORDER_PAYMENT_SUCCEEDED) {
            var staff = type == ORDER_CREATED ? STORE_ORDER_CREATED : STORE_ORDER_PAID;
            send(staff,store,null,id,key,message + staff.title);
        }
    }

    public void reconciliation(long event) {
        Integer store = jdbc.queryForObject("SELECT store_id FROM sepay_webhook_event WHERE webhook_event_id=?",Integer.class,event);
        send(PAYMENT_RECONCILIATION_REQUIRED,null,null,store==null ? event : null,String.valueOf(event),
                store==null ? "Có giao dịch chưa xác định cửa hàng." : "Có giao dịch cần cửa hàng đối soát.");
        if (store!=null) deliver(PAYMENT_RECONCILIATION_REQUIRED,"STORE_ADMIN",store,null,event,String.valueOf(event),
                "Kiểm tra giao dịch #" + event + " trong danh sách đối soát.");
    }

    public void mining(int store, long id, String result) {
        Integer actor = jdbc.queryForObject("SELECT requested_by FROM mining_request WHERE store_id=? AND request_id=?",
                Integer.class,store,id);
        boolean failed = "FAILED".equals(result);
        String msg = "Yêu cầu phân tích #" + id + (failed ? " thất bại." : " đã hoàn tất.");
        if (actor!=null) send(failed ? MINING_FAILED : MINING_COMPLETED,store,actor,id,id+result,msg);
        if (failed && jdbc.queryForObject("""
                SELECT COUNT(*) FROM mining_run WHERE store_id=? AND request_id=?
                AND failure_code IN ('EXECUTION_FAILED','SPMF_FAILED','TIMED_OUT','INTERRUPTED','INVALID_METRICS','INVALID_OUTPUT')
                """,Integer.class,store,id)>0)
            send(ANALYSIS_SYSTEM_ERROR,store,null,id,id+result,msg);
    }
}
