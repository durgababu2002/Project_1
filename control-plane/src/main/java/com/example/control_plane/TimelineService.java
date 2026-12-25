package com.example.control_plane;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Records significant lifecycle, chaos, resilience, and remediation events
 * into the unified incident timeline used by auto-generated post-mortems.
 */
@Service
public class TimelineService {

    private final TimelineEventRepository repository;

    @Autowired
    public TimelineService(TimelineEventRepository repository) {
        this.repository = repository;
    }

    public TimelineEvent record(Long testId, String category, String severity,
                                String actor, String message, String detailsJson) {
        TimelineEvent event = new TimelineEvent();
        event.setTestId(testId);
        event.setCategory(category);
        event.setSeverity(severity != null ? severity : "INFO");
        event.setActor(actor != null ? actor : "system");
        event.setMessage(truncate(message, 490));
        event.setDetailsJson(truncate(detailsJson, 1490));
        event.setOccurredAt(System.currentTimeMillis());
        return repository.save(event);
    }

    public List<TimelineEvent> forTest(Long testId) {
        return repository.findByTestIdOrderByOccurredAtAsc(testId);
    }

    public List<TimelineEvent> recent() {
        return repository.findTop100ByOrderByOccurredAtDesc();
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
