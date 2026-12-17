package com.veyra.notification.order;

import java.util.Map;

/**
 * What customers are told about their order. The text uses only values that the events carry;
 * names and addresses are not stored here.
 */
enum NotificationType {

    PAYMENT_RECEIVED("We received your payment", """
            we received your payment of {amount}. Thank you.
            """),

    ORDER_CONFIRMED("Your order is confirmed", """
            your order is confirmed. We will write again when it is on its way.
            """),

    ORDER_SHIPPED("Your order is on its way", """
            your order has left our warehouse.

            Carrier: {carrier}
            Tracking number: {trackingNumber}
            """),

    ORDER_DELIVERED("Your order was delivered", """
            your order was delivered. We hope you enjoy it.
            """),

    ORDER_CANCELLED("Your order is cancelled", """
            your order is cancelled and will not be sent.
            """),

    ORDER_CANCELLED_WITH_REFUND("Your order is cancelled", """
            your order is cancelled and will not be sent. We are returning your payment and will write
            again when that is done.
            """),

    ORDER_WITHOUT_STOCK("We could not fulfil your order", """
            at least one item sold out before we could reserve it, so we had to close your order. You
            have not been charged.
            """),

    ORDER_NOT_PAID("Your order was closed", """
            we did not receive your payment, so we closed your order. You have not been charged. The items
            are still in your cart if you want to try again.
            """),

    REFUND_COMPLETED("We returned your payment", """
            we returned {amount} to you, because your order was cancelled, returned or could not be
            fulfilled. Depending on your bank, it can take a few days to appear.
            """);

    private final String subject;
    private final String text;

    NotificationType(String subject, String text) {
        this.subject = subject;
        this.text = text;
    }

    String subject(String orderNumber) {
        return subject + " (" + orderNumber + ")";
    }

    String text(String orderNumber, Map<String, String> details) {
        String filled = text;
        for (Map.Entry<String, String> detail : details.entrySet()) {
            filled = filled.replace("{" + detail.getKey() + "}", detail.getValue());
        }
        return "Hello,\n\n" + filled + "\nOrder: " + orderNumber + "\n\nVeyra\n";
    }
}
