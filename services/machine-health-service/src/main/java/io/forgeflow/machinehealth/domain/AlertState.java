package io.forgeflow.machinehealth.domain;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** Debounced alert state published by the anomaly scorer (wire values are lower case). */
public enum AlertState {
    NORMAL, SUSPECT, ALARM;

    @JsonCreator
    public static AlertState fromWire(String value) {
        return valueOf(value.toUpperCase(Locale.ROOT));
    }

    @JsonValue
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }
}
