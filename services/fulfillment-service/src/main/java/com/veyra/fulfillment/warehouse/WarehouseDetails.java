package com.veyra.fulfillment.warehouse;

import com.veyra.fulfillment.Address;

/** What an administrator decides about a warehouse. Its code is fixed, because labels and lists refer to it. */
record WarehouseDetails(String name, Address address, boolean active, int priority, int dailyCapacity) {
}
