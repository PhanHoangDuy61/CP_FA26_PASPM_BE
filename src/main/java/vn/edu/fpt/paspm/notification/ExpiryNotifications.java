package vn.edu.fpt.paspm.notification;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.fpt.paspm.utility.UtilityTimeZone;

@Component
@EnableScheduling
public class ExpiryNotifications {
    private final JdbcTemplate jdbc;
    private final UtilityTimeZone clock;
    private final Inbox inbox;

    public ExpiryNotifications(JdbcTemplate jdbc, UtilityTimeZone clock, Inbox inbox) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.inbox = inbox;
    }

    private record Due(int store, long batch, String name, String date) {}

    // Same inclusive sellable window as F03 PushDayRule. Recheck for newly received batches.
    @Scheduled(initialDelayString="PT1M", fixedDelayString="PT30M")
    @Transactional
    public void scan() {
        var today = clock.today();
        var due = jdbc.query("""
                SELECT p.store_id,b.batch_id,p.name,b.expiry_date
                FROM inventory_batch b JOIN product p ON p.product_id=b.product_id
                JOIN store s ON s.store_id=p.store_id
                WHERE s.status='ACTIVE' AND p.status='ACTIVE' AND p.requires_expiry=TRUE
                AND b.status='ACTIVE' AND b.remaining_quantity>0
                AND b.push_day<=? AND b.expiry_date>=?
                ORDER BY p.store_id,b.batch_id
                """,(rs,i)->new Due(rs.getInt(1),rs.getLong(2),rs.getString(3),rs.getString(4)),today,today);
        for (Due b : due) {
            inbox.send(Notice.PRODUCT_EXPIRING_SOON,b.store,null,b.batch,b.batch+":"+b.date,
                    Notice.PRODUCT_EXPIRING_SOON.message(b.name,b.batch,b.date));
        }
    }
}
