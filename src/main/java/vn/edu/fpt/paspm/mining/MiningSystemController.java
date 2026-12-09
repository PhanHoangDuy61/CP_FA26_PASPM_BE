package vn.edu.fpt.paspm.mining;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import vn.edu.fpt.paspm.common.StrictIntegerDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

@RestController
@RequestMapping("/api/system/mining")
@PreAuthorize("hasRole('SYSTEM_ADMIN')")
public class MiningSystemController {
    private final MiningService mining;
    private final SystemStoreReadPolicy readPolicy;
    private static final org.slf4j.Logger audit=org.slf4j.LoggerFactory.getLogger("paspm.audit.system-store-read");
    /**
     * Decision D1 (confirmed 2026-11-02, docs/decisions/PO_DECISION_REGISTER_F05_2026-11-01.md): System Admin may read Store snapshots,
     * requests and runs; raw patterns stay closed. Every cross-Store read leaves an audit log line (actor, route, Store).
     */
    public MiningSystemController(MiningService mining,SystemStoreReadPolicy readPolicy) { this.mining=mining; this.readPolicy=readPolicy; }
    private void read(Jwt jwt,SystemStoreReadPolicy.Route route,int storeId) {
        readPolicy.require(route);
        audit.info("system-admin read route={} storeId={} actor={}",route,storeId,jwt==null?"unknown":jwt.getSubject());
    }
    public record ManualRequest(@NotNull @Positive @JsonDeserialize(using=StrictIntegerDeserializer.class) Integer storeId,
        @NotNull @Positive @JsonDeserialize(using=StrictIntegerDeserializer.class) Integer snapshotId,@NotNull UUID requestKey) {}
    @PostMapping("/requests") @ResponseStatus(HttpStatus.ACCEPTED)
        @ApiResponse(responseCode = "429",
                description = "A user may create at most 3 manual Mining requests per Store-local date. A new request after the limit returns {code: MINING_DAILY_LIMIT_EXCEEDED, error}. Scheduled requests run as SYSTEM_SCHEDULER and are not counted against a person.")
    @Operation(operationId = "createSystemMiningRequest",
            description = "A user may create at most 3 persisted manual Mining requests per Store-local date across Stores. A new request after the limit returns 429 MINING_DAILY_LIMIT_EXCEEDED. Scheduled requests run as SYSTEM_SCHEDULER and are not counted against a person.")
    public MiningContracts.RequestView create(@AuthenticationPrincipal Jwt jwt,@Valid @RequestBody ManualRequest request) {
        return mining.createAdministrative(jwt,request.storeId(),request.snapshotId(),request.requestKey());
    }
    @GetMapping("/stores/{storeId}/snapshots") @Operation(summary="System Admin: list READY Utility Snapshots of an explicitly selected Store (decision D1; HTTP 403 only if the operator removed SNAPSHOTS from paspm.mining.system-store-read.routes)",description="Read-only. Same representation as GET /api/mining/snapshots. Unknown Store returns 404.")
    public MiningContracts.Page<vn.edu.fpt.paspm.utility.UtilityMatrixContracts.SnapshotView> snapshots(@AuthenticationPrincipal Jwt jwt,@PathVariable @Positive int storeId,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int pageSize) {
        read(jwt,SystemStoreReadPolicy.Route.SNAPSHOTS,storeId);
        return mining.snapshotsForStore(storeId,page,pageSize);
    }
    @GetMapping("/stores/{storeId}/requests") @Operation(operationId="listSystemStoreMiningRequests", summary="System Admin: list a Store's mining requests, newest first, including scheduled ones (decision D1)")
    public MiningContracts.Page<MiningContracts.RequestView> requests(@AuthenticationPrincipal Jwt jwt,@PathVariable @Positive int storeId,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int pageSize) {
        read(jwt,SystemStoreReadPolicy.Route.REQUESTS,storeId);
        return mining.requestsForStore(storeId,page,pageSize);
    }
    @GetMapping("/stores/{storeId}/requests/{requestId}") @Operation(summary="System Admin: read one request's status and immutable input provenance (decision D1)",description="404 when the request does not belong to the Store in the path.")
    public MiningContracts.RequestView request(@AuthenticationPrincipal Jwt jwt,@PathVariable @Positive int storeId,@PathVariable @Positive long requestId) {
        read(jwt,SystemStoreReadPolicy.Route.REQUESTS,storeId);
        return mining.requestForStore(storeId,requestId);
    }
    @GetMapping("/stores/{storeId}/requests/{requestId}/runs") @Operation(summary="System Admin: read the algorithm runs of a request in the selected Store (decision D1)")
    public java.util.List<MiningContracts.RunView> runs(@AuthenticationPrincipal Jwt jwt,@PathVariable @Positive int storeId,@PathVariable @Positive long requestId) {
        read(jwt,SystemStoreReadPolicy.Route.RUNS,storeId);
        return mining.runsForStore(storeId,requestId);
    }
    @GetMapping("/stores/{storeId}/runs/{runId}/patterns") @Operation(summary="Always HTTP 403 for System Admin (decision D1): raw high-utility patterns are read through the Store-scoped route GET /api/mining/runs/{runId}/patterns",description="Kept only so the refusal is explicit and independent of Store existence.")
    public MiningContracts.Page<MiningContracts.PatternView> patterns(@PathVariable @Positive int storeId,@PathVariable @Positive long runId,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int pageSize) {
        throw readPolicy.patternsRefusal();
    }
}
