package vn.edu.fpt.paspm.layout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.common.StrictIntegerDeserializer;
import vn.edu.fpt.paspm.common.StrictLongDeserializer;

/** The saved capacity policy applies independently to each Phase 3 layout. */
@Service
public class LayoutCapacityPolicy {
    public enum Section { EXPIRY, SEASONAL, BANNER, BUNDLE, CROSS_SELL, FBT, PROMOTION }

    @Schema(name = "LayoutSectionCapacity")
    public record Limit(
            @NotNull @Positive @JsonDeserialize(using = StrictIntegerDeserializer.class) Integer maxBlocks,
            @NotNull @Positive @JsonDeserialize(using = StrictIntegerDeserializer.class) Integer maxPlacements) {}

    @Schema(name = "UpdateLayoutCapacityPolicyRequest")
    public record Update(
            @NotNull @Positive @JsonDeserialize(using = StrictLongDeserializer.class) Long expectedVersion,
            @NotNull @Positive @JsonDeserialize(using = StrictIntegerDeserializer.class) Integer totalPlacements,
            @NotNull Map<Section, @NotNull @Valid Limit> sections) {}

    public record Placement(String zone, int blockNo) {}

    @Schema(name = "LayoutCapacityPolicyView")
    public record View(long version, int totalPlacements, Map<Section, Limit> sections,
            Integer updatedBy, Instant updatedAt) {
        public View {
            sections = Map.copyOf(sections);
        }

        /** Validate the placement occurrences in one layout. Calling twice does not share usage. */
        public List<String> violations(List<Placement> placements) {
            var errors = new ArrayList<String>();
            if (placements.size() > totalPlacements) {
                errors.add("Layout exceeds configured total placement capacity " + totalPlacements);
            }

            var blocksByZone = new HashMap<String, HashSet<Integer>>();
            var occurrences = new HashMap<String, Integer>();
            for (var placement : placements) {
                occurrences.merge(placement.zone(), 1, Integer::sum);
                blocksByZone.computeIfAbsent(placement.zone(), zone -> new HashSet<>()).add(placement.blockNo());
            }
            for (var section : Section.values()) {
                var limit = sections.get(section);
                var zone = section.name();
                var blocks = blocksByZone.remove(zone);
                if (blocks == null) continue;
                if (blocks.size() > limit.maxBlocks()) {
                    errors.add(zone + " exceeds configured blocks capacity " + limit.maxBlocks());
                }
                if (occurrences.get(zone) > limit.maxPlacements()) {
                    errors.add(zone + " exceeds configured placements capacity " + limit.maxPlacements());
                }
            }
            blocksByZone.keySet().stream().sorted().forEach(zone -> errors.add("Unknown capacity section " + zone));
            return List.copyOf(errors);
        }
    }

    private record Config(int totalPlacements, Map<Section, Limit> sections) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public LayoutCapacityPolicy(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public View current() {
        return jdbc.queryForObject("""
                SELECT config_version, config_value, updated_by, updated_at
                FROM system_configuration WHERE config_key = 'LAYOUT_CAPACITY_POLICY'
                """, (result, row) -> {
                    Config config = decode(result.getString("config_value"));
                    return new View(result.getLong("config_version"), config.totalPlacements(), config.sections(),
                            result.getObject("updated_by", Integer.class), result.getTimestamp("updated_at").toInstant());
                });
    }

    @Transactional
    public View update(Update request, int actorId) {
        if (!request.sections().keySet().equals(EnumSet.allOf(Section.class))) {
            throw new ApiException(400, "Capacity policy must define every layout section");
        }
        int updated = jdbc.update("""
                UPDATE system_configuration
                SET config_value = ?, config_version = config_version + 1, updated_by = ?, updated_at = CURRENT_TIMESTAMP
                WHERE config_key = 'LAYOUT_CAPACITY_POLICY' AND config_version = ?
                """, encode(new Config(request.totalPlacements(), request.sections())), actorId, request.expectedVersion());
        if (updated == 0) {
            throw new ApiException(409, "Layout capacity policy version conflict");
        }
        return current();
    }

    private Config decode(String raw) {
        try {
            var node = json.readTree(raw);
            if (node.isTextual()) {
                // H2 encodes a JSON string bound via JDBC as a JSON scalar.
                node = json.readTree(node.asText());
            }
            // V46 policies retain their historical entry until the next ordinary policy edit.
            if (node.path("sections") instanceof com.fasterxml.jackson.databind.node.ObjectNode sections) {
                sections.remove("STOCK");
            }
            return json.treeToValue(node, Config.class);
        } catch (IOException e) {
            throw new IllegalStateException("Invalid stored layout capacity policy", e);
        }
    }

    private String encode(Config config) {
        try {
            return json.writeValueAsString(config);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot encode layout capacity policy", e);
        }
    }
}
