package com.veyra.analytics.report;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Every range is given in whole days, {@code from} and {@code to} included, in UTC. */
@RestController
@RequestMapping("/api/v1/admin/analytics")
class ReportController {

    private final Reports reports;

    ReportController(Reports reports) {
        this.reports = reports;
    }

    @GetMapping("/revenue")
    List<Reports.DailyRevenue> revenue(
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to) {
        return reports.revenue(DateRange.of(from, to));
    }

    @GetMapping("/orders")
    Reports.OrderStatistics orders(
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to) {
        return reports.orders(DateRange.of(from, to));
    }

    @GetMapping("/products")
    List<Reports.ProductPerformance> products(
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return reports.products(DateRange.of(from, to), limit);
    }

    /** The range applies to the shortages. Stock is always the current one. */
    @GetMapping("/inventory")
    Reports.InventoryReport inventory(
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "5") @Min(0) @Max(10_000) int lowStock) {
        return reports.inventory(DateRange.of(from, to), lowStock);
    }

    @GetMapping("/fulfillment")
    List<Reports.WarehousePerformance> fulfillment(
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to) {
        return reports.fulfillment(DateRange.of(from, to));
    }
}
