package com.smartmail.notification.controller;

import com.smartmail.common.response.ApiResponse;
import com.smartmail.notification.service.NotificationEvents;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/notifications/events")
public class NotificationEventsController {
    private final NotificationEvents events;

    public NotificationEventsController(NotificationEvents events) {
        this.events = events;
    }

    @GetMapping
    public ApiResponse<NotificationEvents.EventPage> list(
            @RequestParam(defaultValue = "all") String category,
            @RequestParam(defaultValue = "0") long offset,
            @RequestParam(defaultValue = "20") int limit
    ) {
        return ApiResponse.ok(events.list(category, offset, limit));
    }

    @PatchMapping("/{id}")
    public ApiResponse<NotificationEvents.Event> mark(@PathVariable String id, @RequestBody StateUpdate update) {
        return ApiResponse.ok(events.mark(id, update.state()));
    }

    public record StateUpdate(NotificationEvents.State state) {}
}
