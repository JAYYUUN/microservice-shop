package shop.order;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigInteger;
import java.net.URI;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.*;

@SpringBootApplication
@EnableScheduling
public class OrderApplication {
    public static void main(String[] args) {
        SpringApplication.run(OrderApplication.class, args);
    }
}

@RestController
@RequestMapping("/api/v1/orders")
class OrderController {
    private final CustomerTokens tokens;
    private final OrderStore store;
    private final OrderServices services;

    OrderController(CustomerTokens tokens, OrderStore store, OrderServices services) {
        this.tokens = tokens;
        this.store = store;
        this.services = services;
    }

    record RequestItem(@NotNull @Positive Long productId, @NotNull @Positive Integer quantity) {}
    record CreateOrder(@Positive Long productId, @Positive Integer quantity,
                       @Size(min = 1, max = 50) List<@NotNull @Valid RequestItem> items, UUID checkoutKey) {
        List<RequestItem> orderItems() {
            if (items == null && productId != null && quantity != null) {
                return List.of(new RequestItem(productId, quantity));
            }
            if (items == null || productId != null || quantity != null) {
                throw new ApiError(400, "INVALID_REQUEST", "주문할 상품과 수량을 확인해 주세요.");
            }
            if (items.stream().map(RequestItem::productId).distinct().count() != items.size()) {
                throw new ApiError(400, "INVALID_REQUEST", "상품별 수량은 한 번만 지정해 주세요.");
            }
            return items.stream().sorted(Comparator.comparing(RequestItem::productId)).toList();
        }
    }

    @PostMapping
    ResponseEntity<?> create(@Valid @RequestBody CreateOrder input,
                             @RequestAttribute(OrderAuthentication.CUSTOMER_ID) long customerId) {
        List<RequestItem> requested = input.orderItems();
        StoredOrder order = store.findCheckout(customerId, input.checkoutKey());
        if (order == null) {
            List<OrderItem> items = requested.stream().map(item ->
                    new OrderItem(item.productId(), item.quantity(), services.currentPrice(item.productId()))).toList();
            order = store.create(customerId, input.checkoutKey(), items);
        }
        List<RequestItem> saved = order.items().stream().map(item -> new RequestItem(item.productId(), item.quantity())).toList();
        if (!requested.equals(saved)) {
            throw new ApiError(409, "CHECKOUT_REQUEST_MISMATCH", "이전에 접수한 주문 내용과 일치하지 않습니다.");
        }

        URI location = URI.create("/api/v1/orders/" + order.orderId());
        String status = order.status();
        if (status.equals("PENDING")) {
            try {
                status = store.resolve(order, services.reserve(order));
            } catch (DataAccessException | CannotCreateTransactionException failure) {
                LoggerFactory.getLogger(OrderController.class).warn("Order {} needs reconciliation", order.orderId(), failure);
            }
        }
        return switch (status) {
            case "CONFIRMED" -> ResponseEntity.created(location).body(Map.of(
                    "orderId", order.orderId(), "status", status, "totalAmount", order.totalAmount()));
            case "PENDING" -> ResponseEntity.accepted().location(location).body(Map.of(
                    "orderId", order.orderId(), "status", status));
            default -> throw new ApiError(409, "INSUFFICIENT_STOCK", "재고가 부족합니다.", Map.of("orderId", order.orderId()));
        };
    }

    @GetMapping
    Map<String, Object> list(@RequestParam(required = false) @Positive Long before,
                             @RequestHeader(value = "Authorization", required = false) String authorization) {
        List<OrderSummary> results = store.list(tokens.require(authorization), before);
        int pageSize = 20;
        List<OrderSummary> items = results.subList(0, Math.min(results.size(), pageSize));
        if (results.size() > pageSize) {
            return Map.of("items", items, "nextBefore", items.get(pageSize - 1).orderId());
        }
        return Map.of("items", items);
    }

    @GetMapping("/{orderId}")
    Map<String, Object> get(@PathVariable @Positive long orderId,
                            @RequestHeader(value = "Authorization", required = false) String authorization) {
        var order = store.find(orderId, tokens.require(authorization));
        Map<String, Object> result = new LinkedHashMap<>(Map.of(
                "orderId", order.orderId(), "items", order.items(), "createdAt", order.createdAt(),
                "totalAmount", order.totalAmount(), "status", order.status()));
        if (order.items().size() == 1) {
            OrderItem item = order.items().get(0);
            result.put("productId", item.productId());
            result.put("quantity", item.quantity());
            result.put("unitPrice", item.unitPrice());
        }
        return result;
    }
}

record OrderItem(long productId, int quantity, long unitPrice) {
    BigInteger lineTotal() {
        return BigInteger.valueOf(unitPrice).multiply(BigInteger.valueOf(quantity));
    }
}

record StoredOrder(long orderId, long customerId, String status, String createdAt, List<OrderItem> items) {
    BigInteger totalAmount() {
        return items.stream().map(OrderItem::lineTotal).reduce(BigInteger.ZERO, BigInteger::add);
    }
}

record OrderSummary(long orderId, String status, BigInteger totalAmount, int itemCount, String createdAt) {}
