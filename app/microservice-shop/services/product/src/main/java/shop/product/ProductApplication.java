package shop.product;

import jakarta.validation.constraints.Positive;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

@SpringBootApplication
public class ProductApplication {
    public static void main(String[] args) {
        SpringApplication.run(ProductApplication.class, args);
    }
}

@RestController
class ProductController {
    private final JdbcClient jdbc;
    private final OrderCaller caller;

    private final ProductImages images;

    ProductController(JdbcClient jdbc, OrderCaller caller, ProductImages images) {
        this.jdbc = jdbc;
        this.caller = caller;
        this.images = images;
    }

    record ProductSummary(long productId, String name, long price, String imageUrl) {}
    record ProductDetail(long productId, String name, String description, long price, String imageUrl) {}
    record Price(long productId, long unitPrice) {}
    record Sale(long price, String status) {}

    @GetMapping("/api/v1/products")
    Map<String, List<ProductSummary>> list() {
        return Map.of("items", jdbc.sql("""
                SELECT product_id, name, price, image_key FROM products WHERE sale_status = 'ON_SALE' ORDER BY product_id
                """).query((rs, row) -> new ProductSummary(rs.getLong(1), rs.getString(2), rs.getLong(3),
                        imageUrl(rs.getLong(1), rs.getString(4)))).list());
    }

    @GetMapping("/api/v1/products/{productId}")
    ProductDetail detail(@PathVariable @Positive long productId) {
        return jdbc.sql("""
                SELECT product_id, name, description, price, image_key FROM products
                WHERE product_id = :id AND sale_status = 'ON_SALE'
                """).param("id", productId)
                .query((rs, row) -> new ProductDetail(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4),
                        imageUrl(rs.getLong(1), rs.getString(5))))
                .optional().orElseThrow(this::missing);
    }

    @GetMapping("/api/v1/products/{productId}/image")
    ResponseEntity<byte[]> image(@PathVariable @Positive long productId) {
        String key = jdbc.sql("""
                SELECT image_key FROM products
                WHERE product_id = :id AND sale_status = 'ON_SALE' AND image_key IS NOT NULL
                """).param("id", productId).query(String.class).optional().orElseThrow(this::missing);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePublic())
                .header("X-Content-Type-Options", "nosniff").body(images.read(key));
    }

    static String imageUrl(long id, String key) {
        return key == null ? null : "/api/v1/products/" + id + "/image";
    }

    @GetMapping("/internal/v1/products/{productId}/price")
    Price price(@PathVariable @Positive long productId,
                @RequestHeader(value = "X-Internal-Token", required = false) String token) {
        caller.require(token);
        Sale sale = jdbc.sql("SELECT price, sale_status FROM products WHERE product_id = :id")
                .param("id", productId).query((rs, row) -> new Sale(rs.getLong(1), rs.getString(2)))
                .optional().orElseThrow(this::missing);
        if (!sale.status().equals("ON_SALE")) {
            throw new ApiError(409, "PRODUCT_NOT_FOR_SALE", "판매가 중지된 상품입니다.");
        }
        return new Price(productId, sale.price());
    }

    private ApiError missing() {
        return new ApiError(404, "PRODUCT_NOT_FOUND", "구매할 수 없는 상품입니다.");
    }
}
