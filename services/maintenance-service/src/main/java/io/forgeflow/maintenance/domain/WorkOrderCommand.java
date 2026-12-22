package io.forgeflow.maintenance.domain;

import java.time.LocalDate;

/**
 * Everything a person can do to a work order. Sealed, so {@link WorkOrder#apply} must
 * handle every command: adding one without deciding its rules does not compile.
 */
public sealed interface WorkOrderCommand {

    /** Assign a technician and a day; also used to reschedule. */
    record Schedule(String assignee, LocalDate scheduledFor) implements WorkOrderCommand {
        public Schedule {
            if (assignee.isBlank()) {
                throw new IllegalArgumentException("an assignee is required");
            }
        }
    }

    record Start() implements WorkOrderCommand {
    }

    record Complete(String note) implements WorkOrderCommand {
        public Complete {
            if (note.isBlank()) {
                throw new IllegalArgumentException("a note on what was done is required");
            }
        }
    }

    record Cancel(String reason) implements WorkOrderCommand {
        public Cancel {
            if (reason.isBlank()) {
                throw new IllegalArgumentException("a reason for the cancellation is required");
            }
        }
    }
}
