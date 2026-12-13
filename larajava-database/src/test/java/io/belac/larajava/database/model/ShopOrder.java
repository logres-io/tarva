package io.belac.larajava.database.model;

import java.math.BigDecimal;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

@Model(table = "shop_orders")
@SoftDeletes
public record ShopOrder(
    long id,
    long customerId,
    String status,
    BigDecimal amount,
    @Nullable Instant deletedAt,
    @BelongsTo(foreignKey = "customer_id") @Nullable ShopCustomer customer) {}
