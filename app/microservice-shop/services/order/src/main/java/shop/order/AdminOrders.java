package shop.order;

import jakarta.validation.constraints.Positive;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/orders")
class AdminOrders {
    private static final ZoneId SHOP_ZONE = ZoneId.of("Asia/Seoul");
    private final JdbcClient jdbc;
    private final CustomerTokens tokens;

    AdminOrders(JdbcClient jdbc, CustomerTokens tokens) {
        this.jdbc = jdbc;
        this.tokens = tokens;
    }

    record Summary(String orderId, String customerId, String status, OffsetDateTime createdAt, String totalAmount) {}
    record Orders(List<Summary> items, String nextBefore) {}
    record Line(String productId, int quantity, String unitPrice) {}
    record Detail(Summary order, List<Line> items) {}

    @GetMapping
    Orders list(@RequestHeader(value = "Authorization", required = false) String authorization,
                @RequestParam(defaultValue = "") String status, @RequestParam(required = false) @Positive Long before,
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        tokens.requireAdmin(authorization);
        if (!List.of("", "PENDING", "CONFIRMED", "REJECTED").contains(status)
                || (from != null && to != null && to.isBefore(from))) {
            throw new ApiError(400, "INVALID_REQUEST", "주문 상태와 조회 기간을 확인해 주세요.");
        }
        List<Summary> rows = jdbc.sql("""
                SELECT recent.order_id, recent.customer_id, recent.status, recent.created_at,
                       COALESCE(SUM(lines.unit_price::numeric * lines.quantity), 0) AS total_amount
                FROM (
                    SELECT order_id, customer_id, status, created_at FROM orders
                    WHERE (CAST(:before AS bigint) IS NULL OR order_id < :before)
                    AND (:status = '' OR status = :status)
                    AND (CAST(:fromTime AS timestamptz) IS NULL OR created_at >= :fromTime)
                    AND (CAST(:toTime AS timestamptz) IS NULL OR created_at < :toTime)
                    ORDER BY order_id DESC LIMIT 21
                ) recent
                LEFT JOIN order_items lines ON lines.order_id = recent.order_id
                GROUP BY recent.order_id, recent.customer_id, recent.status, recent.created_at
                ORDER BY recent.order_id DESC
                """).param("before", before).param("status", status)
                .param("fromTime", from == null ? null : from.atStartOfDay(SHOP_ZONE).toOffsetDateTime())
                .param("toTime", to == null ? null : to.plusDays(1).atStartOfDay(SHOP_ZONE).toOffsetDateTime())
                .query((rs, row) -> new Summary(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getObject(4, OffsetDateTime.class), rs.getBigDecimal(5).toPlainString())).list();
        var page = rows.subList(0, Math.min(rows.size(), 20));
        return new Orders(page, rows.size() > 20 ? page.get(19).orderId() : null);
    }

    @GetMapping("/{id}")
    Detail detail(@RequestHeader(value = "Authorization", required = false) String authorization,
                  @PathVariable @Positive long id) {
        tokens.requireAdmin(authorization);
        Summary order = jdbc.sql("""
                SELECT o.order_id, o.customer_id, o.status, o.created_at,
                       COALESCE(SUM(i.unit_price::numeric * i.quantity), 0)
                FROM orders o LEFT JOIN order_items i ON i.order_id = o.order_id
                WHERE o.order_id = :id GROUP BY o.order_id
                """).param("id", id).query((rs, row) -> new Summary(rs.getString(1), rs.getString(2),
                        rs.getString(3), rs.getObject(4, OffsetDateTime.class), rs.getBigDecimal(5).toPlainString()))
                .optional().orElseThrow(() -> new ApiError(404, "ORDER_NOT_FOUND", "조회할 수 있는 주문이 없습니다."));
        List<Line> lines = jdbc.sql("""
                SELECT product_id, quantity, unit_price FROM order_items
                WHERE order_id = :id ORDER BY product_id
                """).param("id", id).query((rs, row) -> new Line(rs.getString(1), rs.getInt(2), rs.getString(3))).list();
        return new Detail(order, lines);
    }
}
