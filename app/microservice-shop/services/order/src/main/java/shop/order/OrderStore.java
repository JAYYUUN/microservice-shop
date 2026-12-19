package shop.order;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class OrderStore {
    private record Header(long orderId, long customerId, String status, String createdAt) {}
    private static final RowMapper<Header> HEADER = (rs, row) -> new Header(
            rs.getLong("order_id"), rs.getLong("customer_id"), rs.getString("status"),
            rs.getObject("created_at", java.time.OffsetDateTime.class).toInstant().toString());
    private final JdbcClient jdbc;

    OrderStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public StoredOrder create(long customerId, UUID checkoutKey, List<OrderItem> items) {
        // Keep the legacy single-item columns populated while order_items represents the full order.
        OrderItem first = items.get(0);
        var inserted = jdbc.sql("""
                INSERT INTO orders(customer_id, product_id, quantity, unit_price, status, checkout_key)
                VALUES (:customer, :product, :quantity, :price, 'PENDING', :checkoutKey)
                ON CONFLICT (customer_id, checkout_key) DO NOTHING
                RETURNING *
                """).param("customer", customerId).param("product", first.productId())
                .param("quantity", first.quantity()).param("price", first.unitPrice())
                .param("checkoutKey", checkoutKey).query(HEADER).optional();
        if (inserted.isEmpty()) {
            return findCheckout(customerId, checkoutKey);
        }
        Header header = inserted.get();
        for (OrderItem item : items) {
            jdbc.sql("""
                    INSERT INTO order_items(order_id, product_id, quantity, unit_price)
                    VALUES (:order, :product, :quantity, :price)
                    """).param("order", header.orderId()).param("product", item.productId())
                    .param("quantity", item.quantity()).param("price", item.unitPrice()).update();
        }
        return new StoredOrder(header.orderId(), header.customerId(), header.status(), header.createdAt(), items);
    }

    StoredOrder findCheckout(long customerId, UUID checkoutKey) {
        if (checkoutKey == null) {
            return null;
        }
        return jdbc.sql("SELECT * FROM orders WHERE customer_id = :customer AND checkout_key = :key")
                .param("customer", customerId).param("key", checkoutKey)
                .query(HEADER).optional().map(this::withItems).orElse(null);
    }

    StoredOrder find(long id, long customerId) {
        return jdbc.sql("SELECT * FROM orders WHERE order_id = :id AND customer_id = :customer")
                .param("id", id).param("customer", customerId).query(HEADER).optional().map(this::withItems)
                .orElseThrow(() -> new ApiError(404, "ORDER_NOT_FOUND", "조회할 수 있는 주문이 없습니다."));
    }

    List<OrderSummary> list(long customerId, Long before) {
        return jdbc.sql("""
                SELECT recent.order_id, recent.status, recent.created_at,
                       SUM(CAST(items.unit_price AS numeric) * items.quantity) AS total_amount,
                       COUNT(*) AS item_count
                FROM (
                    SELECT order_id, status, created_at FROM orders
                    WHERE customer_id = :customer AND (CAST(:before AS bigint) IS NULL OR order_id < :before)
                    ORDER BY order_id DESC LIMIT 21
                ) recent
                JOIN order_items items ON items.order_id = recent.order_id
                GROUP BY recent.order_id, recent.status, recent.created_at ORDER BY recent.order_id DESC
                """).param("customer", customerId).param("before", before)
                .query((rs, row) -> new OrderSummary(rs.getLong("order_id"), rs.getString("status"),
                        rs.getBigDecimal("total_amount").toBigIntegerExact(), rs.getInt("item_count"),
                        rs.getObject("created_at", java.time.OffsetDateTime.class).toInstant().toString())).list();
    }

    List<StoredOrder> pending() {
        return jdbc.sql("""
                SELECT * FROM orders WHERE status = 'PENDING' AND updated_at < CURRENT_TIMESTAMP - INTERVAL '3 seconds'
                ORDER BY updated_at, order_id LIMIT 10
                """).query(HEADER).list().stream().map(this::withItems).toList();
    }

    private StoredOrder withItems(Header header) {
        List<OrderItem> items = jdbc.sql("""
                SELECT product_id, quantity, unit_price FROM order_items WHERE order_id = :id ORDER BY product_id
                """).param("id", header.orderId())
                .query((rs, row) -> new OrderItem(rs.getLong(1), rs.getInt(2), rs.getLong(3))).list();
        return new StoredOrder(header.orderId(), header.customerId(), header.status(), header.createdAt(), items);
    }

    @Transactional
    public String resolve(StoredOrder order, String status) {
        Instant confirmedAt = status.equals("CONFIRMED") ? Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS) : null;
        int changed = jdbc.sql("""
                UPDATE orders SET status = :status, updated_at = CURRENT_TIMESTAMP, confirmed_at = :confirmed
                WHERE order_id = :id AND status = 'PENDING'
                """).param("status", status).param("id", order.orderId())
                .param("confirmed", confirmedAt == null ? null : confirmedAt.atOffset(ZoneOffset.UTC)).update();
        if (changed == 0) {
            return jdbc.sql("SELECT status FROM orders WHERE order_id = :id")
                    .param("id", order.orderId()).query(String.class).single();
        }
        if (confirmedAt != null) {
            jdbc.sql("""
                    INSERT INTO order_outbox(event_id, order_id, event_type, payload)
                    VALUES (CAST(:event AS UUID), :id, 'OrderConfirmed',
                        jsonb_build_object('eventId', CAST(:event AS text), 'eventType', 'OrderConfirmed',
                           'orderId', CAST(:id AS bigint), 'customerId', CAST(:customer AS bigint),
                           'confirmedAt', CAST(:confirmed AS text)))
                    """).param("event", UUID.randomUUID().toString()).param("id", order.orderId())
                    .param("customer", order.customerId()).param("confirmed", confirmedAt.toString()).update();
        }
        return status;
    }
}
