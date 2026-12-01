package shop.inventory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class OrderCaller {
    private final byte[] expected;

    OrderCaller(@Value("${ORDER_INTERNAL_TOKEN}") String token) {
        if (token.isBlank()) {
            throw new IllegalArgumentException("ORDER_INTERNAL_TOKEN must be set");
        }
        expected = token.getBytes(StandardCharsets.UTF_8);
    }

    void require(String token) {
        if (token == null || !MessageDigest.isEqual(expected, token.getBytes(StandardCharsets.UTF_8))) {
            throw new ApiError(403, "FORBIDDEN", "주문 서비스만 호출할 수 있습니다.");
        }
    }
}
