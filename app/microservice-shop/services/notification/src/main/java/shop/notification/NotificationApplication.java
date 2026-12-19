package shop.notification;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.FixedBackOff;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

@SpringBootApplication
public class NotificationApplication {
    public static void main(String[] args) {
        SpringApplication.run(NotificationApplication.class, args);
    }

    @Bean
    DefaultErrorHandler notificationErrorHandler() {
        return new DefaultErrorHandler(new FixedBackOff(2000, FixedBackOff.UNLIMITED_ATTEMPTS));
    }
}

@RestController
class NotificationController {
    private final CustomerTokens tokens;
    private final JdbcClient jdbc;

    NotificationController(CustomerTokens tokens, JdbcClient jdbc) {
        this.tokens = tokens;
        this.jdbc = jdbc;
    }

    record Notification(long notificationId, long orderId, String message, String createdAt) {}

    @GetMapping("/api/v1/notifications")
    Map<String, List<Notification>> list(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        var notifications = jdbc.sql("""
                SELECT notification_id, order_id, message, created_at
                FROM notifications WHERE customer_id = :customer
                ORDER BY created_at DESC, notification_id DESC
                """).param("customer", tokens.require(authorization))
                .query((rs, row) -> new Notification(rs.getLong(1), rs.getLong(2), rs.getString(3),
                        rs.getObject(4, OffsetDateTime.class).withOffsetSameInstant(ZoneOffset.UTC).toInstant().toString()))
                .list();
        return Map.of("items", notifications);
    }
}

@Component
class Confirmations {
    private final JdbcClient jdbc;
    private final ObjectMapper json;

    Confirmations(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    record Confirmed(UUID eventId, String eventType, long orderId, long customerId, String confirmedAt) {}

    @KafkaListener(topics = "orders.confirmed")
    void receive(String payload, Acknowledgment acknowledgment) {
        var event = json.readValue(payload, Confirmed.class);
        if (event.eventId() == null || !"OrderConfirmed".equals(event.eventType()) ||
                event.orderId() < 1 || event.customerId() < 1 || event.confirmedAt() == null) {
            throw new IllegalArgumentException("Invalid OrderConfirmed event");
        }
        jdbc.sql("""
                INSERT INTO notifications(event_id, order_id, customer_id, message)
                VALUES (:id, :orderId, :customer, :message) ON CONFLICT (event_id) DO NOTHING
                """).param("id", event.eventId()).param("orderId", event.orderId())
                .param("customer", event.customerId())
                .param("message", event.orderId() + "번 주문이 확정됐습니다.").update();
        acknowledgment.acknowledge();
    }
}
