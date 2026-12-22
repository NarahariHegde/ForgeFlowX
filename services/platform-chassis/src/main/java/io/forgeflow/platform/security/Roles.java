package io.forgeflow.platform.security;

/** Realm roles issued by the identity provider. Use with {@code @PreAuthorize("hasRole(...)")}. */
public final class Roles {

    public static final String MAINTENANCE_PLANNER = "maintenance-planner";
    public static final String TECHNICIAN = "technician";
    public static final String ASSET_ADMIN = "asset-admin";
    public static final String STOREKEEPER = "storekeeper";

    private Roles() {
    }
}
