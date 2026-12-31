package vn.edu.fpt.paspm.layout;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.fpt.paspm.auth.AuthService;
import vn.edu.fpt.paspm.user.UserRepository;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:layout-capacity;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa", "spring.datasource.password=", "spring.flyway.enabled=true",
    "paspm.jwt-secret=01234567890123456789012345678901", "paspm.otp-secret=01234567890123456789012345678901",
    "paspm.bootstrap-email=", "paspm.bootstrap-password="
})
@AutoConfigureMockMvc
class LayoutCapacityPolicyTest {
    private static final String PATH = "/api/system/layouts/capacity-policy";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired AuthService auth;
    @Autowired ObjectMapper json;
    @Autowired LayoutCapacityPolicy policy;

    @Test
    void onlySystemAdminUpdatesTheVersionedPolicyAndEveryLayoutUsesItsOwnBudget() throws Exception {
        jdbc.update("INSERT INTO store(name) VALUES (?)", "Capacity policy " + UUID.randomUUID());
        int store = jdbc.queryForObject("SELECT MAX(store_id) FROM store", Integer.class);
        String system = token("SYSTEM_ADMIN", null);
        var original = policy.current();
        assertEquals(1, original.version());
        assertEquals(77, original.totalPlacements());
        assertEquals(new LayoutCapacityPolicy.Limit(1, 8), original.sections().get(LayoutCapacityPolicy.Section.EXPIRY));
        assertEquals(false, json.valueToTree(original.sections()).has("STOCK"));
        var request = json.createObjectNode().put("expectedVersion", original.version()).put("totalPlacements", 2);
        request.set("sections", json.valueToTree(original.sections()));
        String body = json.writeValueAsString(request);
        ((com.fasterxml.jackson.databind.node.ObjectNode)request.get("sections")).set("STOCK", request.at("/sections/EXPIRY"));
        mvc.perform(put(PATH).header("Authorization", system).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(request))).andExpect(status().isBadRequest());
        ((com.fasterxml.jackson.databind.node.ObjectNode)request.get("sections")).remove("STOCK");

        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());
        for (String role : List.of("STORE_ADMIN", "MERCHANDISER", "END_CUSTOMER")) {
            String denied = token(role, role.equals("END_CUSTOMER") ? null : store);
            mvc.perform(put(PATH).header("Authorization", denied).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get(PATH).header("Authorization", system))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalPlacements").value(77));
        mvc.perform(put(PATH).header("Authorization", system).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.totalPlacements").value(2)).andExpect(jsonPath("$.updatedBy").isNumber());
        mvc.perform(put(PATH).header("Authorization", system).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());

        var updated = policy.current();
        var a = List.of(placement("EXPIRY", 1), placement("SEASONAL", 1));
        var b = List.of(placement("BUNDLE", 1), placement("BUNDLE", 1));
        assertEquals(List.of(), updated.violations(a));
        assertEquals(List.of(), updated.violations(b));
        assertEquals(List.of("Layout exceeds configured total placement capacity 2"),
                updated.violations(List.of(placement("BUNDLE", 1), placement("BUNDLE", 1), placement("EXPIRY", 1))));
        assertEquals(List.of("EXPIRY exceeds configured blocks capacity 1"),
                updated.violations(List.of(placement("EXPIRY", 1), placement("EXPIRY", 2))));
        assertEquals(List.of("Layout exceeds configured total placement capacity 2",
                "EXPIRY exceeds configured placements capacity 8"),
                updated.violations(IntStream.range(0, 9).mapToObj(occurrence -> placement("EXPIRY", 1)).toList()));
        assertEquals(List.of("Unknown capacity section STOCK"),
                updated.violations(List.of(placement("STOCK", 1), placement("STOCK", 2))));
        assertEquals(List.of("Unknown capacity section BASELINE"), updated.violations(List.of(placement("BASELINE", 1))));
        assertEquals(77, original.totalPlacements());

        request.put("expectedVersion", updated.version()).put("totalPlacements", 0);
        mvc.perform(put(PATH).header("Authorization", system).contentType(MediaType.APPLICATION_JSON).content(request.toString()))
                .andExpect(status().isBadRequest());
        request.put("totalPlacements", 2);
        ((com.fasterxml.jackson.databind.node.ObjectNode) request.get("sections")).remove("EXPIRY");
        mvc.perform(put(PATH).header("Authorization", system).contentType(MediaType.APPLICATION_JSON).content(request.toString()))
                .andExpect(status().isBadRequest());
        assertEquals(updated, policy.current());
    }

    private LayoutCapacityPolicy.Placement placement(String zone, int blockNo) {
        return new LayoutCapacityPolicy.Placement(zone, blockNo);
    }

    private String token(String role, Integer store) {
        var user = users.createPendingUser("Capacity policy test", UUID.randomUUID() + "@example.test", role, store, null, null);
        jdbc.update("UPDATE app_user SET status='ACTIVE',email_verified_at=CURRENT_TIMESTAMP WHERE user_id=?", user.id());
        return "Bearer " + auth.token(users.findById(user.id())).accessToken();
    }
}
