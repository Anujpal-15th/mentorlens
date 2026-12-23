package com.mentorlens.auth;

import com.mentorlens.NoNul;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth")
class AuthController {

    record Credentials(@NotBlank @NoNul @Email @Size(max = 254) String email,
                       @NotBlank @NoNul @Size(min = 8, max = 72) String password,
                       Boolean consent) {
        Credentials { // before validation, so @Email accepts the stray spaces that login accepts
            if (email != null) email = email.strip();
        }
    }

    // login must not apply registration password rules
    record Login(@NotBlank @NoNul @Size(max = 254) String email, @NotBlank @NoNul String password) {}

    /**
     * Failed logins per email, for guessing spread over many addresses.
     * ponytail: in-memory, single instance; use a shared store when running several.
     */
    static class LoginThrottle {
        static final int MAX_FAILURES = 10;
        static final long WINDOW_MILLIS = 15 * 60_000;

        private record Failures(int count, long since) {}

        private final LongSupplier millis;
        private final Map<String, Failures> failures = new HashMap<>();

        LoginThrottle(LongSupplier millis) {
            this.millis = millis;
        }

        /** Counts the attempt before the password is checked, so parallel guesses cannot slip past. */
        synchronized boolean tryAttempt(String email) {
            long now = millis.getAsLong();
            failures.values().removeIf(f -> now - f.since() >= WINDOW_MILLIS);
            Failures f = failures.getOrDefault(email, new Failures(0, now));
            if (f.count() >= MAX_FAILURES) return false;
            failures.put(email, new Failures(f.count() + 1, f.since()));
            return true;
        }

        synchronized void succeeded(String email) {
            failures.remove(email);
        }
    }

    private final LoginThrottle throttle = new LoginThrottle(System::currentTimeMillis);
    private final UserRepository users;
    private final JwtEncoder encoder;
    private final String allowedDomain; // blank: registration is open
    private final PasswordEncoder hasher = new BCryptPasswordEncoder();
    // checked when the email is unknown, so both login failures cost the same time
    private final String dummyHash = hasher.encode("not-a-real-password");

    AuthController(UserRepository users, JwtEncoder encoder,
                   @Value("${ALLOWED_EMAIL_DOMAIN:}") String allowedDomain) {
        this.allowedDomain = allowedDomain.trim().toLowerCase(Locale.ROOT);
        this.users = users;
        this.encoder = encoder;
    }

    @PostMapping("/register")
    Map<String, String> register(@Valid @RequestBody Credentials c) {
        if (!Boolean.TRUE.equals(c.consent())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "consent is required");
        }
        if (c.password().getBytes(StandardCharsets.UTF_8).length > 72) { // BCrypt limit is bytes
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "password is too long");
        }
        String email = normalize(c.email());
        if (!allowedDomain.isEmpty() && !email.substring(email.lastIndexOf('@') + 1).equals(allowedDomain)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Email domain is not allowed");
        }
        if (users.findByEmail(email).isPresent()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Email already registered");
        }
        User u = new User(email, hasher.encode(c.password()));
        u.setConsentedAt(Instant.now());
        try {
            u = users.saveAndFlush(u);
        } catch (DataIntegrityViolationException e) { // concurrent duplicate hits the unique constraint
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Email already registered");
        }
        return Map.of("token", token(u));
    }

    @PostMapping("/login")
    Map<String, String> login(@Valid @RequestBody Login c) {
        String email = normalize(c.email());
        if (!throttle.tryAttempt(email)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                "Too many failed attempts for this account. Wait 15 minutes and try again.");
        }
        User u = users.findByEmail(email).orElse(null);
        boolean ok = c.password().getBytes(StandardCharsets.UTF_8).length <= 72
            && hasher.matches(c.password(), u == null ? dummyHash : u.passwordHash);
        if (u == null || !ok) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
        }
        throttle.succeeded(email);
        return Map.of("token", token(u));
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT); // a Turkish locale turns I into a dotless i
    }

    private String token(User u) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().subject(u.getId().toString())
            .issuedAt(now).expiresAt(now.plus(12, ChronoUnit.HOURS)).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
            .getTokenValue();
    }
}
