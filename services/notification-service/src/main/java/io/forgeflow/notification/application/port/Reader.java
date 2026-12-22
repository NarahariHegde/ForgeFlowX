package io.forgeflow.notification.application.port;

import java.util.Set;

/** The signed-in user reading their inbox: they see their roles' notifications and their own. */
public record Reader(String username, Set<String> roles) {

    public Reader {
        roles = Set.copyOf(roles);
    }
}
