package com.example.control_plane;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PlaybookRunRepository extends JpaRepository<PlaybookRun, Long> {
    List<PlaybookRun> findAllByOrderByStartedAtDesc();
    List<PlaybookRun> findByStatus(String status);
}
