package com.university.backend.controller;

import com.university.backend.entity.User;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.SearchService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

/**
 * GET /api/search?q={query}
 * Returns matches across courses, announcements, discussions, users, and clubs,
 * filtered by the caller's role. Available to any authenticated user.
 */
@RestController
@RequestMapping("/api/search")
public class SearchController {

    private final SearchService  searchService;
    private final UserRepository userRepository;

    public SearchController(SearchService searchService, UserRepository userRepository) {
        this.searchService = searchService;
        this.userRepository = userRepository;
    }


    @GetMapping
    public ResponseEntity<?> search(@RequestParam(value = "q", required = false) String q,
                                    @AuthenticationPrincipal UserDetails principal) {
        Integer userId = userRepository.findByUsername(principal.getUsername())
                .map(User::getUserId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        return ResponseEntity.ok(searchService.globalSearch(q, userId));
    }
}
