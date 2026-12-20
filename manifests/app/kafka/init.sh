#!/bin/bash
set -euo pipefail

client_config=$(mktemp)
trap 'rm -f "$client_config"' EXIT
printf '%s\n' 'request.timeout.ms=5000' 'default.api.timeout.ms=10000' > "$client_config"

# Kafka가 연결을 받기 시작하면 주문 이벤트 토픽을 한 번 만든다.
for attempt in {1..20}; do
  if /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 \
      --command-config "$client_config" --create --if-not-exists \
      --topic orders.confirmed --partitions 1 --replication-factor 1; then
    exit 0
  fi
  sleep 2
done

echo "Could not create the orders.confirmed topic" >&2
exit 1
