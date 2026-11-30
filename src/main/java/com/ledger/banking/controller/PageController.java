package com.ledger.banking.controller;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class PageController {
    @GetMapping("/login")
    public String login() {
        return "login";
    }

    @GetMapping({
        "/",
        "/customers",
        "/accounts",
        "/transactions",
        "/statements",
        "/reports",
        "/audit-logs",
        "/settings"
    })
    public String page(HttpServletRequest request, Authentication auth, Model model) {
        model.addAttribute(
                "page",
                request.getRequestURI().equals("/")
                        ? "overview"
                        : request.getRequestURI().substring(1));
        model.addAttribute("username", auth.getName());
        model.addAttribute(
                "role",
                auth.getAuthorities().iterator().next().getAuthority().replace("ROLE_", ""));
        return "app";
    }
}
