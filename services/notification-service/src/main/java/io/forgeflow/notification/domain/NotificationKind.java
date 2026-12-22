package io.forgeflow.notification.domain;

/** Why someone is being told something; the web app picks the icon and the link from it. */
public enum NotificationKind {
    DECISION_NEEDED,
    DECISION_WAITING,
    SCHEDULE_NEEDED,
    WORK_SCHEDULED,
    WORK_OVERDUE,
    WORK_COMPLETED,
    WORK_CANCELLED,
    MACHINE_DISCOVERED,
    LOW_STOCK
}
