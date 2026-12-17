package com.veyra.order.infrastructure;

import com.veyra.order.domain.OrderSaga;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderSagaRepository extends JpaRepository<OrderSaga, UUID> {
}
