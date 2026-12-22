package io.forgeflow.notification.adapter.web;

import io.forgeflow.notification.application.NotificationService;
import io.forgeflow.notification.application.port.DeliveryView;
import io.forgeflow.notification.application.port.InboxItem;
import io.forgeflow.notification.application.port.Reader;
import io.forgeflow.platform.security.Roles;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in user's inbox: notifications for their roles and for them by name. */
@RestController
@RequestMapping("/api/v1/notifications")
@Tag(name = "Notifications")
class NotificationController {

    private static final String ROLE_PREFIX = "ROLE_";
    private static final String PLANNER_OR_ADMIN =
            "hasAnyRole('" + Roles.MAINTENANCE_PLANNER + "', '" + Roles.ASSET_ADMIN + "')";

    record UnreadCount(long count) {
    }

    private final NotificationService service;

    NotificationController(NotificationService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "My notifications, newest first")
    List<InboxItem> list(@RequestParam(name = "unread_only", defaultValue = "false") boolean unreadOnly,
                         @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit,
                         Authentication authentication) {
        return service.inbox(reader(authentication), unreadOnly, limit);
    }

    @GetMapping("/unread-count")
    @Operation(summary = "How many of my notifications I have not read (for the bell badge)")
    UnreadCount unreadCount(Authentication authentication) {
        return new UnreadCount(service.unreadCount(reader(authentication)));
    }

    @PostMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void markRead(@PathVariable UUID id, Authentication authentication) {
        service.markRead(id, reader(authentication));
    }

    @PostMapping("/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void markAllRead(Authentication authentication) {
        service.markAllRead(reader(authentication));
    }

    @GetMapping("/deliveries")
    @PreAuthorize(PLANNER_OR_ADMIN)
    @Operation(summary = "Recent e-mail and webhook deliveries with their status, to diagnose a channel")
    List<DeliveryView> deliveries(@RequestParam(defaultValue = "100") @Min(1) @Max(500) int limit) {
        return service.deliveries(limit);
    }

    private static Reader reader(Authentication authentication) {
        Set<String> roles = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(a -> a != null && a.startsWith(ROLE_PREFIX))
                .map(a -> a.substring(ROLE_PREFIX.length()))
                .collect(Collectors.toUnmodifiableSet());
        return new Reader(authentication.getName(), roles);
    }
}
