package shop.product;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/products")
class AdminProducts {
    private final JdbcClient jdbc;
    private final CatalogAdminTokens admins;
    private final InventoryStockClient inventory;
    private final ProductImages images;

    AdminProducts(JdbcClient jdbc, CatalogAdminTokens admins, InventoryStockClient inventory, ProductImages images) {
        this.jdbc = jdbc;
        this.admins = admins;
        this.inventory = inventory;
        this.images = images;
    }

    private record Product(long id, String name, String description, String price, String status, boolean hasImage) {}
    record Entry(String productId, String name, String description, String price, String status, boolean hasImage,
                 Integer quantity) {}
    record Products(List<Entry> items, String nextBefore) {}
    record Edit(@NotBlank @Size(max = 200) String name, @NotBlank @Size(max = 3000) String description,
                @NotNull @PositiveOrZero Long price) {}
    enum Status { ON_SALE, OFF_SALE }
    record Sale(@NotNull Status status) {}

    @GetMapping
    Products list(@RequestHeader(value = "Authorization", required = false) String authorization,
                  @RequestParam(required = false) @Positive Long before) {
        admins.require(authorization);
        List<Product> products = jdbc.sql("""
                SELECT product_id, name, description, price, sale_status, image_key IS NOT NULL
                FROM products WHERE registration_complete = TRUE
                AND (CAST(:before AS bigint) IS NULL OR product_id < :before)
                ORDER BY product_id DESC LIMIT 21
                """).param("before", before).query((rs, row) -> new Product(rs.getLong(1), rs.getString(2),
                        rs.getString(3), rs.getString(4), rs.getString(5), rs.getBoolean(6))).list();
        var page = products.subList(0, Math.min(products.size(), 20));
        var stock = inventory.quantities(page.stream().map(Product::id).toList());
        return new Products(page.stream().map(product -> new Entry(Long.toString(product.id()), product.name(),
                product.description(), product.price(), product.status(), product.hasImage(),
                stock.get(product.id()))).toList(), products.size() > 20 ? Long.toString(page.get(19).id()) : null);
    }

    @GetMapping("/{id}")
    Entry detail(@RequestHeader(value = "Authorization", required = false) String authorization,
                 @PathVariable @Positive long id) {
        admins.require(authorization);
        return jdbc.sql("""
                SELECT product_id, name, description, price, sale_status, image_key IS NOT NULL
                FROM products WHERE product_id = :id AND registration_complete = TRUE
                """).param("id", id).query((rs, row) -> new Entry(rs.getString(1), rs.getString(2),
                        rs.getString(3), rs.getString(4), rs.getString(5), rs.getBoolean(6), null))
                .optional().orElseThrow(this::missing);
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void edit(@RequestHeader(value = "Authorization", required = false) String authorization,
              @PathVariable @Positive long id, @Valid @RequestBody Edit input) {
        admins.require(authorization);
        requireProduct(jdbc.sql("""
                UPDATE products SET name = :name, description = :description, price = :price,
                    updated_at = CURRENT_TIMESTAMP WHERE product_id = :id AND registration_complete = TRUE
                """).param("name", input.name().strip()).param("description", input.description().strip())
                .param("price", input.price()).param("id", id).update());
    }

    @PutMapping("/{id}/status")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void status(@RequestHeader(value = "Authorization", required = false) String authorization,
                @PathVariable @Positive long id, @Valid @RequestBody Sale sale) {
        admins.require(authorization);
        requireProduct(jdbc.sql("""
                UPDATE products SET sale_status = :status, updated_at = CURRENT_TIMESTAMP
                WHERE product_id = :id AND registration_complete = TRUE
                """).param("status", sale.status().name()).param("id", id).update());
    }

    @GetMapping("/{id}/image")
    ResponseEntity<byte[]> image(@RequestHeader(value = "Authorization", required = false) String authorization,
                                 @PathVariable @Positive long id) {
        admins.require(authorization);
        String key = jdbc.sql("""
                SELECT image_key FROM products WHERE product_id = :id
                AND registration_complete = TRUE AND image_key IS NOT NULL
                """).param("id", id).query(String.class).optional().orElseThrow(this::missing);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff").body(images.read(key));
    }

    private void requireProduct(int affected) {
        if (affected == 0) {
            throw missing();
        }
    }

    private ApiError missing() {
        return new ApiError(404, "PRODUCT_NOT_FOUND", "조회할 수 있는 상품이 없습니다.");
    }
}
