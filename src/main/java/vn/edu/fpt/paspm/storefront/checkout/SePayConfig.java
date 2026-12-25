package vn.edu.fpt.paspm.storefront.checkout;

import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vn.edu.fpt.paspm.common.ApiException;

@Component
final class SePayConfig {
    @Value("${SEPAY_ENABLED:false}") private boolean enabled;
    @Value("${SEPAY_MODE:OFF}") private String mode;
    @Value("${SEPAY_WEBHOOK_SECRET:}") private String secret;
    @Value("${SEPAY_PAYMENT_PREFIX:PS}") private String prefix;
    @Value("${SEPAY_ACCOUNTS:}") private String accounts;

    record Receiver(int store, String bank, String number, String gateway) {}

    private List<Receiver> receivers() {
        return Arrays.stream(accounts.split(",")).map(String::trim).map(s -> s.split(":"))
                .filter(a -> a.length == 4 && a[0].matches("[1-9][0-9]{0,8}")
                        && a[1].matches("[A-Z0-9]{2,32}") && a[2].matches("[0-9]{1,64}")
                        && !a[3].isBlank())
                .map(a -> new Receiver(Integer.parseInt(a[0]), a[1], a[2], a[3])).toList();
    }

    boolean ready() {
        return enabled && ("TEST".equals(mode) || "LIVE".equals(mode))
                && !secret.isBlank() && prefix.matches("[A-Z]{2,5}") && !receivers().isEmpty();
    }

    void requireReady() {
        if (!ready()) throw new ApiException(503, "SePay unavailable", "SEPAY_DISABLED");
    }

    boolean accepts(int store, CheckoutContracts.PaymentAccountView account) {
        return ready() && account != null && receivers().stream().anyMatch(r -> r.store == store
                && r.bank.equals(account.bankCode()) && r.number.equals(account.accountNumber()));
    }

    Receiver resolve(String gateway, String number) {
        var matches = receivers().stream().filter(r -> r.gateway.equalsIgnoreCase(gateway)
                && r.number.equals(number)).toList();
        return matches.size() == 1 ? matches.get(0) : null;
    }

    String secret() { return secret; }
    String mode() { return mode; }
    String prefix() { return prefix + ("TEST".equals(mode) ? "0" : "1"); }
}
