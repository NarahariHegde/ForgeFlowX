package io.forgeflow.machinehealth.application;

import io.forgeflow.platform.web.NotFoundException;
import java.util.UUID;

public class RecommendationNotFoundException extends NotFoundException {
    public RecommendationNotFoundException(UUID id) {
        super("no recommendation with id " + id);
    }
}
