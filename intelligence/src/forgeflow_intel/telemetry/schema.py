"""Telemetry contract shared by the simulator, the streaming scorer and training.

One definition of the sensor set and its physical limits keeps every consumer
of telemetry in agreement (see contracts/schemas/telemetry-reading.v1.json).
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Any, Mapping

import numpy as np

SCHEMA_VERSION = 1

# Order matters: it is the column order of every telemetry matrix.
SENSORS: tuple[str, ...] = (
    "vibration_rms_mm_s",
    "bearing_temp_c",
    "motor_current_a",
    "hydraulic_pressure_bar",
    "spindle_rpm",
)

# Physically plausible range per sensor. Values outside are sensor/transport
# errors, not machine behaviour, and are treated as missing.
SENSOR_LIMITS: dict[str, tuple[float, float]] = {
    "vibration_rms_mm_s": (0.0, 25.0),
    "bearing_temp_c": (-20.0, 150.0),
    "motor_current_a": (0.0, 80.0),
    "hydraulic_pressure_bar": (0.0, 300.0),
    "spindle_rpm": (0.0, 6000.0),
}

_LOW = np.array([SENSOR_LIMITS[s][0] for s in SENSORS])
_HIGH = np.array([SENSOR_LIMITS[s][1] for s in SENSORS])


def apply_range_limits(values: np.ndarray) -> np.ndarray:
    """Return a copy of ``values`` (..., n_sensors) with out-of-range entries set to NaN."""
    out = np.array(values, dtype=float, copy=True)
    with np.errstate(invalid="ignore"):
        out[(out < _LOW) | (out > _HIGH)] = np.nan
    return out


class InvalidReading(ValueError):
    """Raised when a telemetry message cannot be interpreted at all."""


@dataclass(frozen=True, slots=True)
class TelemetryReading:
    machine_id: str
    facility_id: str
    seq: int          # per-machine monotonically increasing sequence number
    ts: int           # event time, epoch seconds
    values: tuple[float, ...]  # aligned with SENSORS; NaN = missing

    def to_event(self) -> dict[str, Any]:
        return {
            "schema_version": SCHEMA_VERSION,
            "machine_id": self.machine_id,
            "facility_id": self.facility_id,
            "seq": self.seq,
            "ts": self.ts,
            "sensors": {
                name: (None if np.isnan(v) else round(float(v), 4))
                for name, v in zip(SENSORS, self.values)
            },
        }

    @staticmethod
    def from_event(event: Mapping[str, Any]) -> "TelemetryReading":
        try:
            sensors = event["sensors"]
            values = tuple(
                float("nan") if sensors.get(name) is None else float(sensors[name])
                for name in SENSORS
            )
            return TelemetryReading(
                machine_id=str(event["machine_id"]),
                facility_id=str(event.get("facility_id", "unknown")),
                seq=int(event["seq"]),
                ts=int(event["ts"]),
                values=values,
            )
        except (KeyError, TypeError, ValueError, AttributeError) as exc:
            raise InvalidReading(f"malformed telemetry reading: {exc}") from exc
