package com.mentorlens.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.function.LongSupplier;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Per-IP limit on /api/auth/**. The limit is high enough for a lab of 60 behind one address.
 * ponytail: behind a proxy it sees the proxy's address unless server.forward-headers-strategy is set.
 */
class AuthRateLimitFilter extends OncePerRequestFilter {
    static final int MAX_PER_WINDOW = 120;

    private final FixedWindow<String> limit;

    AuthRateLimitFilter(LongSupplier millis) {
        limit = new FixedWindow<>(MAX_PER_WINDOW, millis);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        // the decoded path, as routing sees it: the raw URI would let /%61pi/auth/login through.
        // pathInfo is null under Tomcat's "/" mapping; MockMvc puts the whole path there.
        String pathInfo = req.getPathInfo();
        return !(req.getServletPath() + (pathInfo == null ? "" : pathInfo)).startsWith("/api/auth/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        if (limit.allow(req.getRemoteAddr())) {
            chain.doFilter(req, res);
        } else {
            // the whole window: an upper bound on the wait
            res.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(FixedWindow.WINDOW_MILLIS / 1000));
            SecurityConfig.writeError(res, 429, "Too many requests. Please wait a minute and try again.");
        }
    }
}
