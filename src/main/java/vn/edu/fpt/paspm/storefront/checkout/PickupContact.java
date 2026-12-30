package vn.edu.fpt.paspm.storefront.checkout;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import vn.edu.fpt.paspm.common.ApiException;

@Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE, requiredProperties = {"fullName", "phone", "email"})
public record PickupContact(
        @Schema(minLength = 2, maxLength = 150) String fullName,
        @Schema(description = "Vietnamese number starting with 0 or +84. Spaces, dots and dashes are optional. Returned as ten domestic digits.") String phone,
        @Schema(format = "email", maxLength = 254) String email,
        @Schema(maxLength = 500, types = {"string", "null"}) String note) {
    private static final Set<String> KEYS = Set.of("fullName", "phone", "email", "note");
    private static final Pattern EMAIL = Pattern.compile(
            "[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+(?:\\.[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+)*"
            + "@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+");

    static PickupContact parse(JsonNode input) {
        if (input != null && input.isObject()) {
            input.fieldNames().forEachRemaining(key -> {
                if (!KEYS.contains(key)) throw new ApiException(400, "Invalid request fields");
            });
        }
        var errors = new LinkedHashMap<String, String>();
        String name = text(input, "fullName").strip();
        String number = text(input, "phone").replaceAll("[ .-]", "");
        String email = text(input, "email").strip();
        String note = text(input, "note");
        if (name.codePointCount(0, name.length()) < 2 || name.codePointCount(0, name.length()) > 150) {
            errors.put("fullName", "Enter a full name of 2 to 150 characters.");
        }
        if (!number.matches("(?:0|\\+84)[1-9][0-9]{8}")) {
            errors.put("phone", "Enter a Vietnamese phone number starting with 0 or +84.");
        }
        if (email.length() > 254 || email.indexOf('@') > 64 || !EMAIL.matcher(email).matches()) {
            errors.put("email", "Enter a valid email address of up to 254 characters.");
        }
        if ((input != null && input.hasNonNull("note") && !input.get("note").isTextual())
                || note.codePointCount(0, note.length()) > 500) {
            errors.put("note", "Enter up to 500 characters of plain text.");
        }
        if (!errors.isEmpty()) throw new InvalidContact(errors);
        return new PickupContact(name, number.replaceFirst("^\\+84", "0"), email, note.isEmpty() ? null : note);
    }

    private static String text(JsonNode input, String key) {
        return input != null && input.path(key).isTextual() ? input.get(key).textValue() : "";
    }

    @Override public String toString() { return "PickupContact[redacted]"; }

    static final class InvalidContact extends RuntimeException {
        final Map<String, String> errors;
        InvalidContact(Map<String, String> errors) {
            super("Invalid pickup contact");
            this.errors = Map.copyOf(errors);
        }
    }
}
