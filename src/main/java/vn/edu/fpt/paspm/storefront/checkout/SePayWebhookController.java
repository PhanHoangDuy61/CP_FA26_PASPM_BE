package vn.edu.fpt.paspm.storefront.checkout;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.fpt.paspm.common.ApiException;

@RestController
@RequestMapping("/api/webhooks/sepay")
public class SePayWebhookController {
    @PostMapping
    @Operation(operationId = "receiveSepayWebhook", summary = "SePay webhook (disabled until account contract is verified)")
    public void receive() {
        throw new ApiException(503, "SePay webhook adapter is not configured");
    }
}
