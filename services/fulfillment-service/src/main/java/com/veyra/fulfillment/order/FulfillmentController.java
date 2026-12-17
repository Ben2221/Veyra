package com.veyra.fulfillment.order;

import com.veyra.fulfillment.Address;
import com.veyra.platform.web.ApiException;
import com.veyra.platform.web.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What warehouse staff see and do. The ID in a path is that of the fulfillment order, not of the customer's. */
@RestController
@RequestMapping("/api/v1/fulfillment/orders")
class FulfillmentController {

    record ShipRequest(@NotBlank @Size(max = 100) String carrier, @NotBlank @Size(max = 100) String trackingNumber) {
    }

    /** @param shipment null until the goods have left */
    record Detail(UUID id, UUID orderId, String orderNumber, UUID warehouseId, FulfillmentOrder.Status status,
            String recipient, Address address, List<FulfillmentOrder.Line> lines,
            FulfillmentOrder.Shipment shipment, Instant createdAt, Instant startedAt, Instant packedAt) {

        static Detail from(FulfillmentOrder order) {
            return new Detail(order.id(), order.orderId(), order.orderNumber(), order.warehouseId(), order.status(),
                    order.recipient(), order.address(), order.lines(), order.shipment(), order.createdAt(),
                    order.startedAt(), order.packedAt());
        }
    }

    private final FulfillmentRepository orders;
    private final FulfillmentService service;

    FulfillmentController(FulfillmentRepository orders, FulfillmentService service) {
        this.orders = orders;
        this.service = service;
    }

    @GetMapping
    PageResponse<FulfillmentRepository.Summary> list(@RequestParam(required = false) UUID warehouseId,
            @RequestParam(required = false) FulfillmentOrder.Status status,
            @RequestParam(required = false) UUID orderId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return orders.list(new FulfillmentRepository.Filter(warehouseId, status, orderId), page, size);
    }

    @GetMapping("/{id}")
    Detail get(@PathVariable UUID id) {
        return orders.find(id).map(Detail::from)
                .orElseThrow(() -> ApiException.notFound("The fulfillment order"));
    }

    @PostMapping("/{id}/pick")
    Detail pick(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
        return Detail.from(service.pick(actorId(token), id));
    }

    @PostMapping("/{id}/pack")
    Detail pack(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
        return Detail.from(service.pack(actorId(token), id));
    }

    @PostMapping("/{id}/ship")
    Detail ship(@AuthenticationPrincipal Jwt token, @PathVariable UUID id, @Valid @RequestBody ShipRequest request) {
        return Detail.from(service.ship(actorId(token), id, request.carrier().strip(),
                request.trackingNumber().strip()));
    }

    /** No carrier is connected, so a person confirms the delivery. */
    @PostMapping("/{id}/deliver")
    Detail deliver(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
        return Detail.from(service.deliver(actorId(token), id));
    }

    private static UUID actorId(Jwt token) {
        return UUID.fromString(token.getSubject());
    }
}
