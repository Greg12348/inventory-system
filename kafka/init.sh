#!/bin/bash
set -euo pipefail
cd /opt/kafka/bin
connection=(--bootstrap-server kafka:29092 --command-config /run/tls/admin.properties)
topic=inventory.adjustment.approved
./kafka-topics.sh "${connection[@]}" --create --if-not-exists --topic "$topic" \
  --partitions 3 --replication-factor 1 --config retention.ms=604800000 \
  --config cleanup.policy=delete --config min.insync.replicas=1
./kafka-acls.sh "${connection[@]}" --add --allow-principal User:approval-kafka-producer \
  --operation Write --operation Describe --topic "$topic"
./kafka-acls.sh "${connection[@]}" --add --allow-principal User:aggregation-kafka-consumer \
  --operation Read --operation Describe --topic "$topic"
./kafka-acls.sh "${connection[@]}" --add --allow-principal User:aggregation-kafka-consumer \
  --operation Read --group adjustment-aggregation-service
./kafka-topics.sh "${connection[@]}" --create --if-not-exists --topic "$topic.dlt" \
  --partitions 3 --replication-factor 1 --config retention.ms=2592000000 \
  --config cleanup.policy=delete --config min.insync.replicas=1
./kafka-acls.sh "${connection[@]}" --add --allow-principal User:aggregation-kafka-dlt \
  --operation Write --operation Describe --topic "$topic.dlt"
./kafka-topics.sh "${connection[@]}" --create --if-not-exists --topic inventory.adjustment.aggregated \
  --partitions 3 --replication-factor 1 --config retention.ms=604800000 \
  --config cleanup.policy=delete --config min.insync.replicas=1
./kafka-acls.sh "${connection[@]}" --add --allow-principal User:aggregation-kafka-producer \
  --operation Write --operation Describe --topic inventory.adjustment.aggregated
