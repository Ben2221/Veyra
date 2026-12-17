package com.veyra.order.infrastructure;

import com.veyra.order.domain.OrderSaga;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface OrderSagaRepository extends JpaRepository<OrderSaga, UUID> {

    /** Returns the ID only: the saga may be read only after its order has been locked. */
    @Query("select s.orderId from OrderSaga s where s.paymentId = :paymentId")
    Optional<UUID> findOrderByPayment(UUID paymentId);
}
