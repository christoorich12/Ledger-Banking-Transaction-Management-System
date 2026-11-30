package com.ledger.banking.config;

import org.springframework.context.annotation.*;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class SecurityConfig {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    UserDetailsService userDetailsService(JdbcTemplate jdbc) {
        return username ->
                jdbc
                        .query(
                                "SELECT username,password_hash,role,enabled FROM users WHERE"
                                        + " username=?",
                                (r, n) ->
                                        User.withUsername(r.getString(1))
                                                .password(r.getString(2))
                                                .roles(r.getString(3))
                                                .disabled(!r.getBoolean(4))
                                                .build(),
                                username)
                        .stream()
                        .findFirst()
                        .orElseThrow(() -> new UsernameNotFoundException("Unknown employee"));
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, UserDetailsService users)
            throws Exception {
        http.addFilterAfter(
                new EmployeeSessionFilter(users),
                org.springframework.security.web.authentication.AnonymousAuthenticationFilter
                        .class);
        http.authorizeHttpRequests(
                        auth ->
                                auth.requestMatchers(
                                                "/login",
                                                "/css/**",
                                                "/js/**",
                                                "/favicon.svg",
                                                "/error",
                                                "/api/health")
                                        .permitAll()
                                        .requestMatchers("/api/employees/**", "/settings")
                                        .hasRole("MANAGER")
                                        .requestMatchers(
                                                HttpMethod.POST, "/api/transactions/*/reverse")
                                        .hasRole("MANAGER")
                                        .requestMatchers(
                                                "/api/reports/**",
                                                "/api/audit-logs",
                                                "/reports",
                                                "/audit-logs")
                                        .hasAnyRole("MANAGER", "AUDITOR")
                                        .requestMatchers(HttpMethod.PATCH, "/api/accounts/**")
                                        .hasRole("MANAGER")
                                        .requestMatchers(HttpMethod.POST, "/api/**")
                                        .hasAnyRole("MANAGER", "TELLER")
                                        .requestMatchers(HttpMethod.PUT, "/api/**")
                                        .hasAnyRole("MANAGER", "TELLER")
                                        .requestMatchers(HttpMethod.DELETE, "/api/**")
                                        .denyAll()
                                        .anyRequest()
                                        .authenticated())
                .formLogin(
                        form -> form.loginPage("/login").defaultSuccessUrl("/", true).permitAll())
                .logout(logout -> logout.logoutSuccessUrl("/login?logout"))
                .exceptionHandling(
                        errors ->
                                errors.defaultAuthenticationEntryPointFor(
                                                (req, res, e) -> {
                                                    res.setStatus(401);
                                                    res.setContentType("application/problem+json");
                                                    res.getWriter()
                                                            .write(
                                                                    "{\"status\":401,\"detail\":\"Sign"
                                                                        + " in to continue\"}");
                                                },
                                                req -> req.getRequestURI().startsWith("/api/"))
                                        .accessDeniedHandler(
                                                (req, res, e) -> {
                                                    if (req.getRequestURI().startsWith("/api/")) {
                                                        res.setStatus(403);
                                                        res.setContentType(
                                                                "application/problem+json");
                                                        res.getWriter()
                                                                .write(
                                                                        "{\"status\":403,\"detail\":\"You"
                                                                            + " do not have"
                                                                            + " permission, or the"
                                                                            + " CSRF token is"
                                                                            + " missing or"
                                                                            + " expired\"}");
                                                    } else res.sendError(403);
                                                }));
        return http.build();
    }
}
