package com.university.backend.service;

import com.university.backend.entity.User;
import com.university.backend.repository.UserRepository;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.*;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class CustomUserDetailsService implements UserDetailsService {

    private final UserRepository userRepository;

    public CustomUserDetailsService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }


    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found: " + username));

        // Build a UserDetails that carries the active/non-deleted flags. Spring
        // Security's DaoAuthenticationProvider checks these on every login,
        // and JwtAuthFilter calls isTokenValid which (by extension) refuses
        // tokens for users that have since been deactivated or soft-deleted.
        boolean enabled    = user.isActive();
        boolean nonDeleted = !user.isDeleted();

        return org.springframework.security.core.userdetails.User
                .withUsername(user.getUsername())
                .password(user.getPasswordHash())
                .authorities(List.of(new SimpleGrantedAuthority(user.getRole().name())))
                .disabled(!enabled)
                .accountLocked(!nonDeleted)   // re-purpose "locked" for is_deleted
                .accountExpired(false)
                .credentialsExpired(false)
                .build();
    }
}