package vn.edu.fpt.paspm.storefront.checkout;

import java.util.Map;

public final class OrderFixture {
    private OrderFixture() {}

    public static final Map<String, String> CONTACT = Map.of(
            "fullName", "Fixture Buyer", "phone", "0900000000", "email", "pickup@example.test");

    public static String body(long quoteId) {
        return """
                {"quoteId":%d,"contact":{"fullName":"Fixture Buyer","phone":"0900000000","email":"pickup@example.test"}}
                """.formatted(quoteId);
    }
}
