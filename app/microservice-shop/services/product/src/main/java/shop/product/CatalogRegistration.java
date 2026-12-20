package shop.product;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
class CatalogRegistration {
    private final JdbcClient jdbc;
    private final CatalogAdminTokens admins;
    private final ProductImages images;
    private final InventoryStockClient inventory;

    CatalogRegistration(JdbcClient jdbc, CatalogAdminTokens admins, ProductImages images,
                        InventoryStockClient inventory) {
        this.jdbc = jdbc;
        this.admins = admins;
        this.images = images;
        this.inventory = inventory;
    }

    record Registration(@NotNull UUID requestId, @NotBlank @Size(max = 200) String name,
                        @NotBlank @Size(max = 3000) String description, @NotNull @PositiveOrZero Long price,
                        @NotNull @PositiveOrZero Integer quantity) {}
    record Registered(long productId, String imageUrl) {}
    record Pending(long productId, String key, String fingerprint, long registeredBy, boolean complete) {}

    @PostMapping(value = "/api/v1/admin/products", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    Registered register(@RequestHeader(value = "Authorization", required = false) String authorization,
                        @Valid @RequestPart("product") Registration input,
                        @RequestPart("image") MultipartFile image) {
        long adminId = admins.require(authorization);
        byte[] picture = images.jpg(image);
        String fingerprint = fingerprint(input, image);
        String key = "catalog/" + input.requestId() + ".jpg";
        jdbc.sql("""
                INSERT INTO products (product_id, name, description, price, sale_status, image_key,
                                      registration_id, registration_fingerprint, registered_by, registration_complete)
                VALUES (nextval('catalog_product_id_seq'), :name, :description, :price, 'OFF_SALE', :key,
                        :request, :fingerprint, :admin, FALSE)
                ON CONFLICT (registration_id) DO NOTHING
                """).param("name", input.name().strip()).param("description", input.description().strip())
                .param("price", input.price()).param("key", key).param("request", input.requestId())
                .param("fingerprint", fingerprint).param("admin", adminId).update();
        Pending pending = jdbc.sql("""
                SELECT product_id, image_key, registration_fingerprint, registered_by, registration_complete
                FROM products WHERE registration_id = :request
                """).param("request", input.requestId())
                .query((rs, row) -> new Pending(rs.getLong(1), rs.getString(2), rs.getString(3),
                        rs.getLong(4), rs.getBoolean(5))).single();
        if (pending.registeredBy() != adminId || !fingerprint.equals(pending.fingerprint())) {
            throw new ApiError(409, "REGISTRATION_REQUEST_MISMATCH", "이미 다른 상품에 사용된 요청입니다.");
        }
        if (!pending.complete()) {
            images.save(pending.key(), picture);
            inventory.initialize(pending.productId(), input.quantity());
            jdbc.sql("""
                    UPDATE products SET sale_status = 'ON_SALE', registration_complete = TRUE,
                                        updated_at = CURRENT_TIMESTAMP
                    WHERE product_id = :id AND registration_complete = FALSE
                    """).param("id", pending.productId()).update();
        }
        return new Registered(pending.productId(), ProductController.imageUrl(pending.productId(), pending.key()));
    }

    private String fingerprint(Registration input, MultipartFile image) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (String field : new String[]{input.name().strip(), input.description().strip(),
                    input.price().toString(), input.quantity().toString()}) {
                byte[] bytes = field.getBytes(StandardCharsets.UTF_8);
                digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array());
                digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest(image.getBytes()));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        } catch (java.io.IOException error) {
            throw new ApiError(400, "INVALID_IMAGE", "상품 사진을 읽지 못했습니다.");
        }
    }
}
