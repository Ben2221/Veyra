package com.veyra.fulfillment.warehouse;

import com.veyra.fulfillment.Address;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/warehouses")
class WarehouseController {

    record CreateRequest(
            @NotNull @Size(max = 20)
            @Pattern(regexp = "[A-Z0-9]+(-[A-Z0-9]+)*", message = "must be like EAST-1") String code,
            @NotBlank @Size(max = 100) String name, @NotNull @Valid Address address, @NotNull Boolean active,
            @NotNull @Min(0) @Max(1000) Integer priority, @NotNull @Min(0) @Max(1_000_000) Integer dailyCapacity) {

        WarehouseDetails details() {
            return new WarehouseDetails(name, address, active, priority, dailyCapacity);
        }
    }

    record UpdateRequest(@NotNull Long version,
            @NotBlank @Size(max = 100) String name, @NotNull @Valid Address address, @NotNull Boolean active,
            @NotNull @Min(0) @Max(1000) Integer priority, @NotNull @Min(0) @Max(1_000_000) Integer dailyCapacity) {

        WarehouseDetails details() {
            return new WarehouseDetails(name, address, active, priority, dailyCapacity);
        }
    }

    private final WarehouseService service;

    WarehouseController(WarehouseService service) {
        this.service = service;
    }

    /** Not paged: a business has tens of warehouses, not thousands. */
    @GetMapping
    List<Warehouse> list() {
        return service.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Warehouse create(@AuthenticationPrincipal Jwt token, @Valid @RequestBody CreateRequest request) {
        return service.create(UUID.fromString(token.getSubject()), request.code(), request.details());
    }

    @PutMapping("/{id}")
    Warehouse update(@AuthenticationPrincipal Jwt token, @PathVariable UUID id,
            @Valid @RequestBody UpdateRequest request) {
        return service.update(UUID.fromString(token.getSubject()), id, request.version(), request.details());
    }
}
