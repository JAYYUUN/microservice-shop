package shop.product;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
class InventoryStockClient {
    private final RestClient inventory;

    InventoryStockClient(@Value("${INVENTORY_URL:http://inventory:8080}") String inventoryUrl,
                         @Value("${ORDER_INTERNAL_TOKEN}") String internalToken) {
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(5));
        this.inventory = RestClient.builder().baseUrl(inventoryUrl)
                .defaultHeader("X-Internal-Token", internalToken).requestFactory(factory).build();
    }

    record InitialStock(int quantity) {}
    record StockLevel(long productId, int quantity) {}

    void initialize(long id, int quantity) {
        try {
            inventory.put().uri("/internal/v1/inventory/{productId}", id)
                    .contentType(MediaType.APPLICATION_JSON).body(new InitialStock(quantity))
                    .retrieve().toBodilessEntity();
        } catch (RestClientException error) {
            throw new ApiError(503, "INVENTORY_UNAVAILABLE", "재고를 등록하지 못했습니다. 같은 내용으로 다시 시도해 주세요.");
        }
    }

    Map<Long, Integer> quantities(List<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        try {
            List<StockLevel> levels = inventory.get().uri(uri -> uri.path("/internal/v1/inventory")
                            .queryParam("ids", ids).build())
                    .retrieve().body(new ParameterizedTypeReference<>() {});
            Map<Long, Integer> result = new HashMap<>();
            if (levels != null) {
                levels.forEach(level -> result.put(level.productId(), level.quantity()));
            }
            return result;
        } catch (RestClientException error) {
            throw new ApiError(503, "INVENTORY_UNAVAILABLE", "재고를 조회하지 못했습니다. 잠시 후 다시 시도해 주세요.");
        }
    }
}
