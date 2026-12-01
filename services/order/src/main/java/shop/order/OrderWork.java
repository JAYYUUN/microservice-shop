package shop.order;

import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class OrderWork {
    private final OrderStore store;
    private final OrderServices services;
    private final OutboxPublisher publisher;

    OrderWork(OrderStore store, OrderServices services, OutboxPublisher publisher) {
        this.store = store;
        this.services = services;
        this.publisher = publisher;
    }

    @Scheduled(fixedDelay = 1000)
    void reconcile() {
        for (StoredOrder order : store.pending()) {
            store.resolve(order, services.reserve(order));
        }
    }

    @Scheduled(fixedDelay = 1000)
    void publish() {
        for (int index = 0; index < 20 && publisher.publishNext(); index++) {
            // Each event is committed independently.
        }
    }
}

@Component
class OutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private final JdbcClient jdbc;
    private final KafkaTemplate<String, String> kafka;

    OutboxPublisher(JdbcClient jdbc, KafkaTemplate<String, String> kafka) {
        this.jdbc = jdbc;
        this.kafka = kafka;
    }

    record Event(String eventId, long orderId, String payload) {}

    @Transactional
    public boolean publishNext() {
        var found = jdbc.sql("""
                SELECT event_id, order_id, CAST(payload AS text)
                FROM order_outbox WHERE published_at IS NULL ORDER BY created_at, event_id
                LIMIT 1 FOR UPDATE SKIP LOCKED
                """).query((rs, row) -> new Event(rs.getString(1), rs.getLong(2), rs.getString(3))).optional();
        if (found.isEmpty()) {
            return false;
        }
        Event event = found.get();
        try {
            kafka.send("orders.confirmed", Long.toString(event.orderId()), event.payload()).get(7, TimeUnit.SECONDS);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return false;
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException | RuntimeException error) {
            log.warn("Event {} still awaits Kafka acknowledgement ({})", event.eventId(), error.getClass().getSimpleName());
            return false;
        }
        jdbc.sql("UPDATE order_outbox SET published_at = CURRENT_TIMESTAMP WHERE event_id = CAST(:id AS UUID)")
                .param("id", event.eventId()).update();
        return true;
    }
}
