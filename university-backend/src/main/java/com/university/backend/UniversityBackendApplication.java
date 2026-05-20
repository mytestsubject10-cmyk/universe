package com.university.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Scheduling is enabled here so AttendanceFinalizer (and any future
 * scheduled jobs) get picked up automatically.
 */
@SpringBootApplication
@EnableScheduling
public class UniversityBackendApplication {
    public static void main(String[] args) {
        SpringApplication.run(UniversityBackendApplication.class, args);
    }
}
