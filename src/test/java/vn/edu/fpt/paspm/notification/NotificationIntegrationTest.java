package vn.edu.fpt.paspm.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static vn.edu.fpt.paspm.notification.Notice.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.fpt.paspm.auth.AuthService;
import vn.edu.fpt.paspm.user.UserRepository;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:notification;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.flyway.enabled=true",
        "paspm.jwt-secret=order-status-test-signing-key-at-least-thirty-two-bytes",
        "paspm.otp-secret=order-status-test-otp-key-with-at-least-thirty-two-bytes",
        "paspm.bootstrap-email=", "paspm.bootstrap-password="
})
@AutoConfigureMockMvc
class NotificationIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired AuthService auth;
    @Autowired UserRepository users;
    @Autowired Inbox inbox;
    @Autowired TransactionTemplate tx;
    @Autowired ExpiryNotifications expiry;
    private static final String URL="/api/notifications";
    private int lastUser;

    private int store() {
        String slug="qa-"+UUID.randomUUID();
        jdbc.update("INSERT INTO store(name,slug,status) VALUES (?,?,'ACTIVE')",slug,slug);
        return jdbc.queryForObject("SELECT store_id FROM store WHERE slug=?",Integer.class,slug);
    }

    private String token(String role, Integer store) {
        var user = users.createPendingUser("Order status test", UUID.randomUUID() + "@example.test", role, store,
                null, null);
        jdbc.update("UPDATE app_user SET status='ACTIVE',email_verified_at=CURRENT_TIMESTAMP WHERE user_id=?",
                user.id());
        lastUser=user.id();
        return "Bearer "+auth.token(users.findById(user.id())).accessToken();
    }

    private void unread(String token,int expected) throws Exception {
        mvc.perform(get(URL+"/unread-count").header("Authorization",token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.unreadCount").value(expected));
    }

    @Test void legacyReadPreservesOriginalRowAndBusinessValues() throws Exception {
        int store=store();
        String customer=token("END_CUSTOMER",null);
        jdbc.update("""
                INSERT INTO notification_inbox(recipient_id,recipient_role,scope_id,event_type,event_key,title,
                    message,entity_type,entity_id,store_id)
                VALUES (?,'END_CUSTOMER',0,'ORDER_READY','legacy','Đơn hàng sẵn sàng',
                    'Đơn hàng #42 · Đơn hàng sẵn sàng','ORDER',42,?)
                """,lastUser,store);
        long row=jdbc.queryForObject("SELECT notification_id FROM notification_inbox WHERE recipient_id=?",Long.class,lastUser);
        mvc.perform(get(URL).header("Authorization",customer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].title").value("Ready for pickup"))
                .andExpect(jsonPath("$.items[0].message").value("Order #42 is ready for pickup."));
        mvc.perform(patch(URL+"/"+row+"/read").header("Authorization",customer))
                .andExpect(jsonPath("$.message").value("Order #42 is ready for pickup."))
                .andExpect(jsonPath("$.isRead").value(true));
        assertEquals("Đơn hàng sẵn sàng",jdbc.queryForObject(
                "SELECT title FROM notification_inbox WHERE notification_id=?",String.class,row));
        assertEquals("Sữa tươi · Batch #5 expires on 2027-03-04.",PRODUCT_EXPIRING_SOON.legacyMessage(
                5L,store,"Sữa tươi · Lô #5 hết hạn ngày 2027-03-04."));
        assertEquals("The new Priority Strength limit is 0.45.",PRIORITY_STRENGTH_UPDATED.legacyMessage(
                null,null,"Giới hạn Priority Strength mới là 0.45"));
        assertEquals("Store weights were updated to version 12.",STORE_WEIGHTS_UPDATED.legacyMessage(
                null,store,"Trọng số cửa hàng đã được cập nhật. Phiên bản 12"));
        assertEquals("A store needs to reconcile a payment.",PAYMENT_RECONCILIATION_REQUIRED.legacyMessage(
                null,null,"Có giao dịch cần cửa hàng đối soát."));
    }

    @Test void personalInboxAndReadIsolation() throws Exception {
        int store=store();
        String owner=token("END_CUSTOMER",null);
        int id=lastUser;
        String other=token("END_CUSTOMER",null);
        for(int i=0;i<2;i++) inbox.send(ORDER_CREATED,store,id,9L,"9",ORDER_CREATED.message(9));
        inbox.send(ORDER_READY,store,id,9L,"9",ORDER_READY.message(9));
        unread(owner,2);
        unread(other,0);
        mvc.perform(get(URL+"?pageSize=1&unreadOnly=true").header("Authorization",owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].isRead").value(false))
                .andExpect(jsonPath("$.items[0].storeSlug").isString());
        long row=jdbc.queryForObject("SELECT MAX(notification_id) FROM notification_inbox WHERE recipient_id=?",Long.class,id);
        mvc.perform(patch(URL+"/"+row+"/read").header("Authorization",other)).andExpect(status().isNotFound());
        for(int i=0;i<2;i++) mvc.perform(patch(URL+"/"+row+"/read").header("Authorization",owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.isRead").value(true));
        unread(owner,1);
        for(int expected : new int[]{1,0}) mvc.perform(patch(URL+"/read-all").header("Authorization",owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.updatedCount").value(expected));
        unread(owner,0);
        mvc.perform(get(URL+"?pageSize=101").header("Authorization",owner)).andExpect(status().isBadRequest());
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
    }

    @Test void storeScopeInitiatorAndRollback() throws Exception {
        int store=store();
        String admin=token("STORE_ADMIN",store);
        String foreign=token("STORE_ADMIN",store());
        String m=token("MERCHANDISER",store);
        int actor=lastUser;
        String peer=token("MERCHANDISER",store);
        String sys=token("SYSTEM_ADMIN",null);
        tx.executeWithoutResult(t -> {
            inbox.send(CAMPAIGN_ACTIVATED,store,null,1L,"1:1","Campaign");
            t.setRollbackOnly();
        });
        unread(admin,0);
        inbox.send(MINING_FAILED,store,actor,2L,"2","Mining");
        inbox.send(ANALYSIS_SYSTEM_ERROR,store,null,2L,"2","Mining");
        unread(m,1);
        unread(peer,0);
        unread(sys,1);
        jdbc.update("INSERT INTO product(store_id,sku,name,unit,requires_expiry,selling_price,cost_price,status) VALUES (?,'QA1','Milk','Box',TRUE,20,10,'ACTIVE')",store);
        int product=jdbc.queryForObject("SELECT product_id FROM product WHERE store_id=?",Integer.class,store);
        jdbc.update("""
                INSERT INTO inventory_batch(product_id,batch_code,received_at,expiry_date,initial_quantity,
                remaining_quantity,status,push_day) VALUES (?,'QA',CURRENT_TIMESTAMP,?,5,5,'ACTIVE',?)
                """,product,java.time.LocalDate.now().plusDays(3),java.time.LocalDate.now().minusDays(1));
        expiry.scan();
        expiry.scan();
        mvc.perform(get(URL).header("Authorization",admin))
                .andExpect(jsonPath("$.items[0].title").value("Product expiring soon"))
                .andExpect(jsonPath("$.items[0].message").value(org.hamcrest.Matchers.startsWith("Milk · Batch #")));
        unread(admin,1);
        unread(m,2);
        unread(peer,1);
        unread(foreign,0);
    }
}
