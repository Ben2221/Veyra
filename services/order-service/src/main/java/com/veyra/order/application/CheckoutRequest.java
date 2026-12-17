package com.veyra.order.application;

import com.veyra.order.domain.Address;
import com.veyra.order.domain.Money;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Names no products or prices: they come from the customer's cart and from Catalog.
 *
 * @param expectedTotal what the customer saw. Only compared with the real total, never used as one.
 */
public record CheckoutRequest(
        @NotNull @Valid Money expectedTotal,
        @NotNull @Email @Size(max = 254) String contactEmail,
        @NotNull @Valid Address shippingAddress) {
}
