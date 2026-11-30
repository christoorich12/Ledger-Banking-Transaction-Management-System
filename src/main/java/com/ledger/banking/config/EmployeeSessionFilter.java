package com.ledger.banking.config;

import jakarta.servlet.*;
import jakarta.servlet.http.*;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.*;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** Re-check enabled state and roles so an employee change also affects existing sessions. */
public class EmployeeSessionFilter extends OncePerRequestFilter {
    private final UserDetailsService users;

    public EmployeeSessionFilter(UserDetailsService users) {
        this.users = users;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null
                && auth.isAuthenticated()
                && !(auth instanceof AnonymousAuthenticationToken)) {
            try {
                UserDetails user = users.loadUserByUsername(auth.getName());
                if (!user.isEnabled()) throw new UsernameNotFoundException("Disabled employee");
                var refreshed =
                        UsernamePasswordAuthenticationToken.authenticated(
                                user, null, user.getAuthorities());
                refreshed.setDetails(auth.getDetails());
                SecurityContextHolder.getContext().setAuthentication(refreshed);
            } catch (UsernameNotFoundException e) {
                SecurityContextHolder.clearContext();
                if (request.getSession(false) != null) request.getSession(false).invalidate();
                if (request.getRequestURI().startsWith("/api/")) response.sendError(401);
                else response.sendRedirect("/login");
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
