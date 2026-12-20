package shop.inventory;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.Comparator;
import java.util.List;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@SpringBootApplication
public class InventoryApplication {
    public static void main(String[] args) {
        SpringApplication.run(InventoryApplication.class, args);
    }
}

@RestController
class InventoryController {
    private final JdbcClient jdbc;
    private final OrderCaller caller;

    InventoryController(JdbcClient jdbc, OrderCaller caller) {
        this.jdbc = jdbc;
        this.caller = caller;
    }

    record Item(@NotNull @Positive Long productId, @NotNull @Positive Integer quantity) {}
    record Batch(@NotNull @Size(min = 1, max = 50) List<@NotNull @Valid Item> items) {}
    record Reservation(long orderId, String result) {}

    record InitialStock(@NotNull @PositiveOrZero Integer quantity) {}
    record StockLevel(long productId, int quantity) {}

    @GetMapping("/internal/v1/inventory")
    List<StockLevel> stock(@RequestParam @Size(min = 1, max = 20) List<@Positive Long> ids,
                           @RequestHeader(value = "X-Internal-Token", required = false) String token) {
        caller.require(token);
        return jdbc.sql("SELECT product_id, available_quantity FROM inventory WHERE product_id IN (:ids)")
                .param("ids", ids).query((rs, row) -> new StockLevel(rs.getLong(1), rs.getInt(2))).list();
    }

    @PutMapping("/internal/v1/inventory/{productId}")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    void initialize(@PathVariable @Positive long productId, @Valid @RequestBody InitialStock stock,
                    @RequestHeader(value = "X-Internal-Token", required = false) String token) {
        caller.require(token);
        jdbc.sql("""
                INSERT INTO inventory (product_id, available_quantity) VALUES (:id, :quantity)
                ON CONFLICT (product_id) DO NOTHING
                """).param("id", productId).param("quantity", stock.quantity()).update();
    }

    @PutMapping("/internal/v1/stock-reservations/{orderId}")
    @Transactional
    public Reservation reserve(@PathVariable @Positive long orderId, @Valid @RequestBody Item item,
                               @RequestHeader(value = "X-Internal-Token", required = false) String token) {
        caller.require(token);
        return reserveItems(orderId, List.of(item));
    }

    @PutMapping("/internal/v1/stock-reservations/{orderId}/items")
    @Transactional
    public Reservation reserveBatch(@PathVariable @Positive long orderId, @Valid @RequestBody Batch batch,
                                    @RequestHeader(value = "X-Internal-Token", required = false) String token) {
        caller.require(token);
        List<Item> items = batch.items().stream().sorted(Comparator.comparing(Item::productId)).toList();
        if (items.stream().map(Item::productId).distinct().count() != items.size()) {
            throw new ApiError(400, "INVALID_REQUEST", "상품별 수량은 한 번만 지정해 주세요.");
        }
        return reserveItems(orderId, items);
    }

    private Reservation reserveItems(long orderId, List<Item> items) {
        jdbc.sql("SELECT pg_advisory_xact_lock(:orderId)").param("orderId", orderId)
                .query((rs, row) -> true).single();
        var legacy = jdbc.sql("SELECT product_id, quantity, result FROM stock_reservations WHERE order_id = :id")
                .param("id", orderId).query((rs, row) -> {
                    requireSame(items, List.of(new Item(rs.getLong(1), rs.getInt(2))));
                    return rs.getString(3);
                }).optional();
        if (legacy.isPresent()) {
            return new Reservation(orderId, legacy.get());
        }
        var batch = jdbc.sql("SELECT result FROM stock_reservation_batches WHERE order_id = :id")
                .param("id", orderId).query(String.class).optional();
        if (batch.isPresent()) {
            var previousItems = jdbc.sql("""
                    SELECT product_id, quantity FROM stock_reservation_items WHERE order_id = :id ORDER BY product_id
                    """).param("id", orderId).query((rs, row) -> new Item(rs.getLong(1), rs.getInt(2))).list();
            requireSame(items, previousItems);
            return new Reservation(orderId, batch.get());
        }

        // Lock every product in ascending ID order before deciding whether to deduct anything.
        boolean enough = true;
        for (Item item : items) {
            jdbc.sql("INSERT INTO inventory(product_id, available_quantity) VALUES (:product, 0) ON CONFLICT DO NOTHING")
                    .param("product", item.productId()).update();
            int available = jdbc.sql("SELECT available_quantity FROM inventory WHERE product_id = :product FOR UPDATE")
                    .param("product", item.productId()).query(Integer.class).single();
            enough &= available >= item.quantity();
        }
        if (enough) {
            for (Item item : items) {
                jdbc.sql("""
                        UPDATE inventory SET available_quantity = available_quantity - :quantity, updated_at = CURRENT_TIMESTAMP
                        WHERE product_id = :product
                        """).param("product", item.productId()).param("quantity", item.quantity()).update();
            }
        }
        String result = enough ? "RESERVED" : "INSUFFICIENT_STOCK";
        saveResult(orderId, items, result);
        return new Reservation(orderId, result);
    }

    private void saveResult(long orderId, List<Item> items, String result) {
        if (items.size() == 1) {
            Item item = items.get(0);
            jdbc.sql("""
                    INSERT INTO stock_reservations(order_id, product_id, quantity, result)
                    VALUES (:id, :product, :quantity, :result)
                    """).param("id", orderId).param("product", item.productId())
                    .param("quantity", item.quantity()).param("result", result).update();
            return;
        }
        jdbc.sql("INSERT INTO stock_reservation_batches(order_id, result) VALUES (:id, :result)")
                .param("id", orderId).param("result", result).update();
        for (Item item : items) {
            jdbc.sql("""
                    INSERT INTO stock_reservation_items(order_id, product_id, quantity) VALUES (:id, :product, :quantity)
                    """).param("id", orderId).param("product", item.productId()).param("quantity", item.quantity()).update();
        }
    }

    private void requireSame(List<Item> requested, List<Item> previous) {
        if (!requested.equals(previous)) {
            throw new ApiError(409, "RESERVATION_REQUEST_MISMATCH", "기존 재고 확보 요청과 내용이 다릅니다.");
        }
    }
}
