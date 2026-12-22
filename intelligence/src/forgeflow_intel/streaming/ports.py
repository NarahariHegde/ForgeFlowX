"""Transport ports for the streaming jobs, plus the transport-agnostic run loop."""
from __future__ import annotations

import json
import logging
from dataclasses import dataclass
from typing import Any, Protocol

from ..telemetry.schema import InvalidReading
from .pipeline import ScoringPipeline

log = logging.getLogger(__name__)


@dataclass(frozen=True, slots=True)
class Message:
    key: str | None
    value: bytes


class MessageSource(Protocol):
    def poll_batch(self, max_messages: int, timeout_s: float) -> list[Message]: ...
    def commit(self) -> None: ...


class MessageSink(Protocol):
    def publish(self, topic: str, key: str | None, value: bytes) -> None: ...
    def flush(self) -> None: ...


class ScoringWorker:
    """Consume-process-produce loop with at-least-once delivery.

    Offsets are committed only after the batch's predictions are flushed, so a
    crash replays readings instead of losing them; deterministic prediction ids
    make the replay harmless downstream. Bounded batches are the backpressure:
    the worker never pulls more than it has finished publishing.
    """

    def __init__(self, source: MessageSource, sink: MessageSink, pipeline: ScoringPipeline,
                 predictions_topic: str, dead_letter_topic: str, batch_size: int = 500) -> None:
        self._source, self._sink, self._pipeline = source, sink, pipeline
        self._predictions_topic, self._dlq_topic = predictions_topic, dead_letter_topic
        self._batch_size = batch_size
        self.dead_lettered = 0

    def run_once(self, timeout_s: float = 1.0) -> int:
        batch = self._source.poll_batch(self._batch_size, timeout_s)
        for message in batch:
            try:
                event: Any = json.loads(message.value)
                prediction = self._pipeline.process(event)
            except (InvalidReading, json.JSONDecodeError, UnicodeDecodeError) as exc:
                # Poison messages must not block the partition: park them and move on.
                self.dead_lettered += 1
                log.warning("dead-lettering telemetry message: %s", exc)
                self._sink.publish(self._dlq_topic, message.key, message.value)
                continue
            if prediction is not None:
                self._sink.publish(self._predictions_topic, prediction["machine_id"],
                                   json.dumps(prediction).encode())
        if batch:
            self._sink.flush()
            self._source.commit()
        return len(batch)
