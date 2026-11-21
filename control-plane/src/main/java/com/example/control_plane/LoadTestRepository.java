package com.example.control_plane;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LoadTestRepository extends JpaRepository<LoadTest, Long> {

    List<LoadTest> findByStatus(String status);

    List<LoadTest> findAllByOrderByStartedAtDesc();

    Page<LoadTest> findAllByOrderByStartedAtDesc(Pageable pageable);
}
