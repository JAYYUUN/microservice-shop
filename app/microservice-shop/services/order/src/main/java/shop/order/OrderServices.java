package shop.order;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
class OrderServices {
    private static final Logger log = LoggerFactory.getLogger(OrderServices.class);
    private final RestClient client;
    private final String products;
    private final String inventory;

    OrderServices(@Value("${PRODUCT_URL}") String products, @Value("${INVENTORY_URL}") String inventory,
                  @Value("${ORDER_INTERNAL_TOKEN}") String internalToken) {
        this.products = products;
        this.inventory = inventory;
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(2));
        client = RestClient.builder().requestFactory(factory).defaultHeader("X-Internal-Token", internalToken).build();
    }

    record Price(Long unitPrice) {}
    record ReserveRequest(long productId, int quantity) {}
    record ReserveBatch(List<ReserveRequest> items) {}
    record ReserveResponse(String result) {}

    long currentPrice(long productId) {
        try {
            Price price = client.get().uri(URI.create(products + "/internal/v1/products/" + productId + "/price"))
                    .retrieve().body(Price.class);
            if (price != null && price.unitPrice() != null && price.unitPrice() >= 0) {
                return price.unitPrice();
            }
        } catch (RestClientResponseException error) {
            if (error.getStatusCode().value() == 404 || error.getStatusCode().value() == 409) {
                throw new ApiError(409, "PRODUCT_NOT_ORDERABLE", "구매할 수 없는 상품입니다.");
            }
        } catch (RestClientException error) {
            log.warn("Price lookup failed for product {}", productId);
        }
        throw new ApiError(503, "PRODUCT_UNAVAILABLE", "잠시 후 다시 시도해 주세요.");
    }

    String reserve(StoredOrder order) {
        List<ReserveRequest> items = order.items().stream()
                .map(item -> new ReserveRequest(item.productId(), item.quantity())).toList();
        String uri = inventory + "/internal/v1/stock-reservations/" + order.orderId();
        boolean singleItem = items.size() == 1;
        try {
            ReserveResponse response = client.put()
                    .uri(URI.create(singleItem ? uri : uri + "/items"))
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .body(singleItem ? items.get(0) : new ReserveBatch(items)).retrieve().body(ReserveResponse.class);
            if (response != null && "RESERVED".equals(response.result())) {
                return "CONFIRMED";
            }
            if (response != null && "INSUFFICIENT_STOCK".equals(response.result())) {
                return "REJECTED";
            }
            log.error("Unexpected reservation response for order {}", order.orderId());
        } catch (RestClientResponseException error) {
            if (error.getStatusCode().value() == 409) {
                log.error("Reserve request mismatch for order {}", order.orderId());
            } else {
                log.warn("Inventory returned {} for order {}", error.getStatusCode(), order.orderId());
            }
        } catch (RestClientException error) {
            log.warn("Inventory request failed for order {}", order.orderId());
        }
        return "PENDING";
    }
}
