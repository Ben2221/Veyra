package com.veyra.fulfillment;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.sql.ResultSet;
import java.sql.SQLException;

/** @param region state or province; like {@code line2}, null if the address has none */
public record Address(
        @NotBlank @Size(max = 200) String line1,
        @Size(max = 200) String line2,
        @NotBlank @Size(max = 100) String city,
        @Size(max = 100) String region,
        @NotBlank @Size(max = 20) String postalCode,
        @NotNull @Pattern(regexp = "[A-Z]{2}", message = "must be a two-letter country code") String countryCode) {

    public static Address from(ResultSet row) throws SQLException {
        return new Address(row.getString("line1"), row.getString("line2"), row.getString("city"),
                row.getString("region"), row.getString("postal_code"), row.getString("country_code"));
    }
}
