package com.example.control_plane;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TimelineEventRepository extends JpaRepository<TimelineEvent, Long> {
    List<TimelineEvent> findByTestIdOrderByOccurredAtAsc(Long testId);
    List<TimelineEvent> findTop100ByOrderByOccurredAtDesc();
}
