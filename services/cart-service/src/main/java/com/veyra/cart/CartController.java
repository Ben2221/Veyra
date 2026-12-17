package com.veyra.cart;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The cart always belongs to the customer in the token, so no request names a cart. */
@RestController
@RequestMapping("/api/v1/cart")
class CartController {

    record AddItemRequest(
            @NotNull @Size(max = 64) @Pattern(regexp = "[A-Z0-9]+(-[A-Z0-9]+)*") String sku,
            @NotNull @Min(1) @Max(CartStore.MAX_QUANTITY) Integer quantity) {
    }

    record SetQuantityRequest(@NotNull @Min(1) @Max(CartStore.MAX_QUANTITY) Integer quantity) {
    }

    private final CartService carts;

    CartController(CartService carts) {
        this.carts = carts;
    }

    @GetMapping
    CartResponse get(@AuthenticationPrincipal Jwt token) {
        return carts.get(customerId(token));
    }

    @PostMapping("/items")
    CartResponse add(@AuthenticationPrincipal Jwt token, @Valid @RequestBody AddItemRequest request) {
        return carts.add(customerId(token), request.sku(), request.quantity());
    }

    @PutMapping("/items/{id}")
    CartResponse setQuantity(@AuthenticationPrincipal Jwt token, @PathVariable String id,
            @Valid @RequestBody SetQuantityRequest request) {
        return carts.setQuantity(customerId(token), id, request.quantity());
    }

    @DeleteMapping("/items/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@AuthenticationPrincipal Jwt token, @PathVariable String id) {
        carts.remove(customerId(token), id);
    }

    private static UUID customerId(Jwt token) {
        return UUID.fromString(token.getSubject());
    }
}
