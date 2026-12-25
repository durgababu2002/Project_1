package com.example.control_plane;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AlertDeliveryRepository extends JpaRepository<AlertDelivery, Long> {
    List<AlertDelivery> findTop50ByOrderByCreatedAtDesc();
}
