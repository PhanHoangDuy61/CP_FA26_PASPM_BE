package vn.edu.fpt.paspm.notification;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import vn.edu.fpt.paspm.auth.AuthService;
import vn.edu.fpt.paspm.common.ApiException;

@RestController
@RequestMapping("/api/notifications")
@Transactional
public class NotificationController {
    private final AuthService auth;
    private final JdbcTemplate jdbc;
    private static final String OWNER = " WHERE recipient_id=? AND recipient_role=? AND scope_id=?";
    private static final String SELECT = """
            SELECT n.*, (SELECT slug FROM store s WHERE s.store_id=n.store_id) AS store_slug
            FROM notification_inbox n
            """;
    public NotificationController(AuthService auth, JdbcTemplate jdbc) {
        this.auth = auth;
        this.jdbc = jdbc;
    }

    public record Item(long notificationId, String type, String title, String message, String entityType,
                       Long entityId, Integer storeId, String storeSlug, boolean isRead, Instant createdAt) {
        public Item {
            // Only localize older rows. Unknown event types must still be readable.
            for (Notice notice : Notice.values()) {
                if (notice.name().equals(type) && !notice.title.equals(title)) {
                    title = notice.title;
                    message = notice.legacyMessage(entityId, storeId, message);
                    break;
                }
            }
        }
    }
    public record Page(List<Item> items, int page, int pageSize, long totalElements) {}
    private record Owner(int id, String role, int scope) {}

    private Owner owner(Jwt token) {
        var user = auth.current(token);
        if (!user.active()) throw new ApiException(401,"Account unavailable");
        int scope = switch (user.role()) {
            case "STORE_ADMIN", "MERCHANDISER" -> {
                if (user.storeId()==null || user.storeInactive()) throw new ApiException(403,"Store unavailable");
                yield user.storeId();
            }
            case "SYSTEM_ADMIN", "END_CUSTOMER" -> 0;
            default -> throw new ApiException(403,"Unsupported role");
        };
        return new Owner(user.id(),user.role(),scope);
    }

    private List<Item> items(String sql, Object... args) {
        return jdbc.query(SELECT + OWNER + sql, (rs,i) -> new Item(rs.getLong("notification_id"),
                rs.getString("event_type"),rs.getString("title"),rs.getString("message"),
                rs.getString("entity_type"),rs.getObject("entity_id",Long.class),
                rs.getObject("store_id",Integer.class),rs.getString("store_slug"),
                rs.getBoolean("is_read"),rs.getTimestamp("created_at").toInstant()), args);
    }

    private long count(Owner o, String filter) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notification_inbox" + OWNER + filter,
                Long.class,o.id,o.role,o.scope);
    }

    @GetMapping
    public Page list(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue="0") int page,
                     @RequestParam(defaultValue="20") int pageSize, @RequestParam(defaultValue="false") boolean unreadOnly) {
        var o = owner(jwt);
        if (page<0 || pageSize<1 || pageSize>100) throw new ApiException(400,"Invalid pagination","INVALID_PAGE");
        String filter = unreadOnly ? " AND is_read=FALSE" : "";
        return new Page(items(filter + " ORDER BY created_at DESC,notification_id DESC LIMIT ? OFFSET ?",
                o.id,o.role,o.scope,pageSize,(long)page*pageSize),page,pageSize,count(o,filter));
    }

    @GetMapping("/unread-count")
    public Map<String,Long> unread(@AuthenticationPrincipal Jwt jwt) {
        return Map.of("unreadCount",count(owner(jwt)," AND is_read=FALSE"));
    }

    @PatchMapping("/{id}/read")
    public Item read(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        var o = owner(jwt);
        if (id<1) throw new ApiException(400,"Invalid notification ID","INVALID_ID");
        jdbc.update("UPDATE notification_inbox SET is_read=TRUE" + OWNER + " AND notification_id=?",o.id,o.role,o.scope,id);
        return items(" AND notification_id=?",o.id,o.role,o.scope,id).stream().findFirst()
                .orElseThrow(() -> new ApiException(404,"Notification not found","NOTIFICATION_NOT_FOUND"));
    }

    @PatchMapping("/read-all")
    public Map<String,Integer> readAll(@AuthenticationPrincipal Jwt jwt) {
        var o = owner(jwt);
        return Map.of("updatedCount",jdbc.update("UPDATE notification_inbox SET is_read=TRUE" + OWNER
                + " AND is_read=FALSE",o.id,o.role,o.scope));
    }
}
