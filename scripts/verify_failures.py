import json

from verify import (api, compose, fetch_order, healthy, notification_items, notified,
                    order, sql, stock, wait_for)


def verify_failures(product, token, internal):
    verify_unavailable_price(product, token)
    verify_pending_with_existing_reservation(product, token, internal)
    verify_broker_outage(product, token)
    verify_durable_notifications(product, token)


def verify_unavailable_price(product, token):
    before = sql('order', 'SELECT COUNT(*) FROM orders')
    compose('stop', 'product')
    try:
        assert order(product, 1, token, 503)[1]['code'] == 'PRODUCT_UNAVAILABLE'
        assert sql('order', 'SELECT COUNT(*) FROM orders') == before
    finally:
        compose('start', 'product')
        healthy('product')
    print('PASS price outage returns 503 without opening an order', flush=True)


def verify_pending_with_existing_reservation(product, token, internal):
    before = stock(product)
    compose('stop', 'inventory')
    try:
        _, pending, headers = order(product, 1, token, 202)
        order_id = pending['orderId']
        assert headers['Location'] == f'/api/v1/orders/{order_id}'
        assert fetch_order(order_id, token)['status'] == 'PENDING'
        compose('stop', 'order')
        compose('start', 'inventory')
        healthy('inventory')
        # Commit the reservation while order is offline, reproducing a stored result
        # that the order worker has not received.
        result = api('inventory', f'/internal/v1/stock-reservations/{order_id}', data={
            'productId': product, 'quantity': 1
        }, method='PUT', internal=internal)[1]['result']
        assert result == 'RESERVED'
    finally:
        compose('start', 'inventory', 'order')
        healthy('inventory')
        healthy('order')
    wait_for('pending order recovery', lambda: fetch_order(order_id, token)['status'] == 'CONFIRMED')
    assert stock(product) == before - 1
    notified(order_id, token)
    print('PASS pending order recovers a previously committed reservation without another deduction', flush=True)


def verify_broker_outage(product, token):
    compose('stop', 'kafka')
    try:
        order_id = order(product, 1, token, 201)[1]['orderId']
        assert fetch_order(order_id, token)['status'] == 'CONFIRMED'
        pending = sql('order', f'SELECT event_id FROM order_outbox WHERE order_id = {order_id} AND published_at IS NULL')
        assert pending
    finally:
        compose('start', 'kafka')
    notified(order_id, token)
    published = sql('order', f'SELECT event_id FROM order_outbox WHERE order_id = {order_id} AND published_at IS NOT NULL')
    assert published == pending
    print('PASS Kafka outage and outbox recovery preserve the event ID', flush=True)


def verify_durable_notifications(product, token):
    compose('stop', 'notification')
    try:
        order_id = order(product, 1, token, 201)[1]['orderId']
        statement = f'SELECT payload::text FROM order_outbox WHERE order_id = {order_id} AND published_at IS NOT NULL'
        payload = wait_for('published event during consumer downtime', lambda: sql('order', statement))
        publish_replay(order_id, payload)
        marker = order(product, 1, token, 201)[1]['orderId']
    finally:
        compose('start', 'notification')
        healthy('notification')
    notified(marker, token)
    assert len([item for item in notification_items(token) if item['orderId'] == order_id]) == 1
    print('PASS consumer catches up after downtime and saves a redelivered event once', flush=True)


def publish_replay(order_id, payload):
    event = json.loads(payload)
    line = f'{order_id}|{json.dumps(event)}\n'
    command = """
        set -eo pipefail
        umask 077
        settings=$(mktemp)
        trap 'rm -f "$settings"' EXIT
        input=$(cat)
        printf '%s\n' 'security.protocol=SASL_PLAINTEXT' 'sasl.mechanism=PLAIN' > "$settings"
        printf 'sasl.jaas.config=%s\n' "$KAFKA_LISTENER_NAME_BROKER_PLAIN_SASL_JAAS_CONFIG" >> "$settings"
        printf '%s\n' "$input" | /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server kafka:9092 \
          --producer.config "$settings" --topic orders.confirmed --property parse.key=true --property 'key.separator=|'
    """
    compose('exec', '-T', 'kafka', '/bin/bash', '-ec', command, input_text=line)
