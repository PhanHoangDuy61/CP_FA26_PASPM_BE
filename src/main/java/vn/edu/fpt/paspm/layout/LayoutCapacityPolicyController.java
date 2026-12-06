package vn.edu.fpt.paspm.layout;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.fpt.paspm.auth.AuthService;

@RestController
@PreAuthorize("hasRole('SYSTEM_ADMIN')")
@RequestMapping("/api/system/layouts/capacity-policy")
public class LayoutCapacityPolicyController {
    private final LayoutCapacityPolicy policy;
    private final AuthService auth;

    public LayoutCapacityPolicyController(LayoutCapacityPolicy policy, AuthService auth) {
        this.policy = policy;
        this.auth = auth;
    }

    @GetMapping
    @Operation(operationId = "getLayoutCapacityPolicy")
    public LayoutCapacityPolicy.View get() {
        return policy.current();
    }

    @PutMapping
    @Operation(operationId = "updateLayoutCapacityPolicy")
    public LayoutCapacityPolicy.View update(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody LayoutCapacityPolicy.Update request) {
        return policy.update(request, auth.current(jwt).id());
    }
}
