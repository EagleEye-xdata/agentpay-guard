package com.agentpay;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Issues a readable, SameSite cookie for the double-submit CSRF pattern. */
@RestController
public class CsrfController {
    private final SecureRandom random = new SecureRandom();

    @GetMapping("/csrf")
    Map<String, String> token(HttpServletRequest request, HttpServletResponse response) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Cookie cookie = new Cookie("csrf_token", token);
        cookie.setPath("/");
        cookie.setHttpOnly(false);
        cookie.setSecure(request.isSecure());
        cookie.setMaxAge(3600);
        response.addCookie(cookie);
        response.setHeader("Cache-Control", "no-store");
        return Map.of("token", token);
    }
}
