"""Kafka adapters for the streaming ports (the only module that imports the client)."""
from __future__ import annotations

import os
from collections.abc import Mapping

from confluent_kafka import Consumer, KafkaError, KafkaException, Producer

from .ports import Message


def security_config(env: Mapping[str, str] | None = None) -> dict[str, str]:
    """Client security settings from the same variables the Java services read.

    KAFKA_SECURITY_PROTOCOL   PLAINTEXT (default, local), SSL, SASL_PLAINTEXT or SASL_SSL
    KAFKA_SASL_MECHANISM      SCRAM-SHA-512 (default), SCRAM-SHA-256 or PLAIN
    KAFKA_SASL_USERNAME / KAFKA_SASL_PASSWORD   required for SASL_*
    KAFKA_SSL_CA_FILE         PEM bundle that signed the broker certificates (optional)
    """
    env = os.environ if env is None else env
    protocol = env.get("KAFKA_SECURITY_PROTOCOL", "PLAINTEXT").strip().upper() or "PLAINTEXT"
    if protocol == "PLAINTEXT":
        return {}
    config = {"security.protocol": protocol}
    if protocol.startswith("SASL_"):
        username, password = env.get("KAFKA_SASL_USERNAME", ""), env.get("KAFKA_SASL_PASSWORD", "")
        if not username or not password:
            raise ValueError(f"KAFKA_SECURITY_PROTOCOL={protocol} needs KAFKA_SASL_USERNAME and KAFKA_SASL_PASSWORD")
        config |= {
            "sasl.mechanism": env.get("KAFKA_SASL_MECHANISM", "SCRAM-SHA-512").strip() or "SCRAM-SHA-512",
            "sasl.username": username,
            "sasl.password": password,
        }
    if protocol.endswith("SSL") and env.get("KAFKA_SSL_CA_FILE"):
        config["ssl.ca.location"] = env["KAFKA_SSL_CA_FILE"]
    return config


class KafkaSource:
    def __init__(self, bootstrap: str, group_id: str, topic: str) -> None:
        self._consumer = Consumer({
            "bootstrap.servers": bootstrap,
            "group.id": group_id,
            "enable.auto.commit": False,       # commit only after results are published
            "auto.offset.reset": "earliest",
            **security_config(),
        })
        self._consumer.subscribe([topic])

    def poll_batch(self, max_messages: int, timeout_s: float) -> list[Message]:
        out: list[Message] = []
        for msg in self._consumer.consume(num_messages=max_messages, timeout=timeout_s):
            err = msg.error()
            if err is None:
                key = msg.key()
                out.append(Message(key.decode() if key else None, msg.value() or b""))
            elif err.code() not in (KafkaError._PARTITION_EOF, KafkaError.UNKNOWN_TOPIC_OR_PART):
                raise KafkaException(err)
        return out

    def commit(self) -> None:
        self._consumer.commit(asynchronous=False)

    def close(self) -> None:
        self._consumer.close()


class KafkaSink:
    def __init__(self, bootstrap: str, client_id: str) -> None:
        self._producer = Producer({
            "bootstrap.servers": bootstrap,
            "client.id": client_id,
            "enable.idempotence": True,        # no duplicates from producer retries
            "acks": "all",
            "linger.ms": 20,
            "compression.type": "lz4",
            **security_config(),
        })

    def publish(self, topic: str, key: str | None, value: bytes) -> None:
        while True:
            try:
                self._producer.produce(topic, key=key, value=value)
                break
            except BufferError:                # local queue full: wait for the broker
                self._producer.poll(0.5)
        self._producer.poll(0)

    def flush(self) -> None:
        remaining = self._producer.flush(30)
        if remaining:
            raise KafkaException(KafkaError(KafkaError._TIMED_OUT, f"{remaining} messages not delivered"))
