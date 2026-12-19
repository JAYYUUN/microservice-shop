#!/bin/bash
set -euo pipefail

umask 077
admin_config=$(mktemp)
trap 'rm -f "$admin_config"' EXIT
cat > "$admin_config" <<EOF
request.timeout.ms=5000
default.api.timeout.ms=10000
security.protocol=SASL_PLAINTEXT
sasl.mechanism=PLAIN
sasl.jaas.config=org.apache.kafka.common.security.plain.PlainLoginModule required username="admin" password="$KAFKA_ADMIN_PASSWORD";
EOF

kafka_cli() {
  local script="$1"
  shift
  "/opt/kafka/bin/kafka-$script.sh" --bootstrap-server kafka:9092 --command-config "$admin_config" "$@"
}

for attempt in $(seq 1 40); do
  if kafka_cli topics --create --if-not-exists --topic orders.confirmed --partitions 1 --replication-factor 1; then
    kafka_cli acls --add --allow-principal User:order --operation Write --operation Describe --topic orders.confirmed
    kafka_cli acls --add --allow-principal User:order --operation IdempotentWrite --cluster
    kafka_cli acls --add --allow-principal User:notification --operation Read --operation Describe --topic orders.confirmed
    kafka_cli acls --add --allow-principal User:notification --operation Read --operation Describe --group shop-notifications
    exit 0
  fi
  sleep 2
done
exit 1
