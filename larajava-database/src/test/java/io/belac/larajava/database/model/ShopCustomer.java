package io.belac.larajava.database.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

@Model(table = "shop_customers")
public record ShopCustomer(
    long id,
    String name,
    @JsonColumn @Nullable OrderMetadata profile,
    @JsonColumn @Nullable List<String> badges,
    @JsonColumn @Nullable Map<String, String> attrs,
    Instant createdAt,
    Instant updatedAt,
    @HasMany(foreignKey = "customer_id") @Nullable List<ShopOrder> orders,
    @Sum(relation = "orders", column = "amount") @Nullable BigDecimal ordersSumAmount,
    @Avg(relation = "orders", column = "amount") @Nullable Double ordersAvgAmount,
    @Min(relation = "orders", column = "amount") @Nullable BigDecimal ordersMinAmount,
    @Max(relation = "orders", column = "amount") @Nullable BigDecimal ordersMaxAmount,
    @Exists("orders") @Nullable Boolean ordersExists) {}
