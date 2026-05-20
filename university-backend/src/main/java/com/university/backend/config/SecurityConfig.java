package com.university.backend.config;

import org.springframework.context.annotation.*;
import org.springframework.security.authentication.*;
import org.springframework.security.config.annotation.authentication.configuration.*;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    private final JwtAuthFilter jwtAuthFilter;
    private final AuditContextFilter auditContextFilter;

    public SecurityConfig(JwtAuthFilter jwtAuthFilter, AuditContextFilter auditContextFilter) {
        this.jwtAuthFilter = jwtAuthFilter;
        this.auditContextFilter = auditContextFilter;
    }


    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .csrf(csrf -> csrf.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/api/auth/**").permitAll()
                // /uploads/** auth is enforced inside FileController, not
                // here. The reason: a signed URL (?sig=...) carries its own
                // credentials in the query string, and the controller must
                // be reachable without a JWT for that path to work. The
                // controller itself rejects any request that has neither a
                // valid signature nor a logged-in principal.
                .requestMatchers(new AntPathRequestMatcher("/uploads/**")).permitAll()
                .requestMatchers("/api/admin/**").hasAuthority("ADMIN")
                .requestMatchers("/api/teacher/**").hasAnyAuthority("ADMIN", "TEACHER")
                .requestMatchers("/api/developer/**").hasAnyAuthority("DEVELOPER", "ADMIN")
                .requestMatchers("/actuator/health").permitAll()
                .anyRequest().authenticated()
            )
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
            // AuditContextFilter must run AFTER JwtAuthFilter so it can
            // read the authenticated principal from SecurityContext and
            // stash (user_id, ip) into AuditContext for AuditContextAspect.
            .addFilterAfter(auditContextFilter, JwtAuthFilter.class);

        return http.build();
    }

    @Bean
    public BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config)
            throws Exception {
        return config.getAuthenticationManager();
    }

    /**
     * Spring Boot auto-registers any {@code @Component} that extends
     * {@code OncePerRequestFilter} into the main servlet filter chain.
     * We only want {@link AuditContextFilter} inside the Spring Security
     * chain (so it runs after JwtAuthFilter), not also as a top-level
     * filter where it would run BEFORE security has populated the
     * SecurityContext — and the principal would always be null.
     */
    @Bean
    public org.springframework.boot.web.servlet.FilterRegistrationBean<AuditContextFilter>
            auditContextFilterRegistration(AuditContextFilter filter) {
        org.springframework.boot.web.servlet.FilterRegistrationBean<AuditContextFilter> reg =
                new org.springframework.boot.web.servlet.FilterRegistrationBean<>(filter);
        reg.setEnabled(false);
        return reg;
    }
}
