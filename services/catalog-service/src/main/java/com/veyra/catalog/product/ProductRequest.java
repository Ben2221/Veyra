package com.veyra.catalog.product;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * @param version the version the client last read; required for an update, ignored on creation
 * @param currency fixed at creation
 */
record ProductRequest(
        Long version,
        @NotNull UUID categoryId,
        @NotBlank @Size(max = 200) String name,
        @NotNull @Size(max = 5000) String description,
        @NotNull ProductStatus status,
        @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
        @NotEmpty @Size(max = 100) List<@Valid @NotNull VariantRequest> variants,
        @NotNull @Size(max = 20) List<@Valid @NotNull ImageRequest> images) {

    record VariantRequest(
            @NotNull @Size(max = 64) @Pattern(regexp = "[A-Z0-9]+(-[A-Z0-9]+)*",
                    message = "must contain upper-case letters and digits joined by hyphens") String sku,
            @NotBlank @Size(max = 100) String name,
            @Min(0) @Max(100_000_000) long priceMinor) {
    }

    /** Only HTTPS or a path on this site, so that a link cannot carry a script. */
    record ImageRequest(
            @NotNull @Size(max = 2000) @Pattern(regexp = "https://\\S+|/[^/\\s]\\S*",
                    message = "must be an https address or a path on this site") String url,
            @NotNull @Size(max = 300) String altText) {
    }
}
