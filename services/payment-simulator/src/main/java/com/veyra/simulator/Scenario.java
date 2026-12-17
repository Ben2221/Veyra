package com.veyra.simulator;

/** What happens when the customer pays. Takes the place of a real provider's test cards. */
public enum Scenario {

    APPROVE,
    /** The payment stays open, so the customer can try again. */
    DECLINE,
    /** The webhook is lost, so Veyra must ask. */
    APPROVE_WITHOUT_WEBHOOK,
    /** The same webhook arrives ten times. */
    APPROVE_WITH_REPEATED_WEBHOOK,
    /** The payment succeeds, but the first attempt to refund it does not. */
    APPROVE_BUT_REJECT_FIRST_REFUND
}
