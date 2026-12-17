package com.veyra.inventory.stock;

import java.util.UUID;

/**
 * Why a quantity changed.
 *
 * @param referenceId the adjustment, transfer or reservation behind it
 * @param actorId     null if the system acted
 */
public record Movement(Type type, UUID referenceId, UUID actorId, String reason) {

    public enum Type { ADJUSTMENT, TRANSFER_OUT, TRANSFER_IN, RESERVED, RELEASED, EXPIRED, FULFILLED }

    public static Movement bySystem(Type type, UUID referenceId) {
        return new Movement(type, referenceId, null, null);
    }
}
