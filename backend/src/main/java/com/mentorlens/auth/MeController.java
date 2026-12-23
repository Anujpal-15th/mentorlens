package com.mentorlens.auth;

import com.mentorlens.ai.AiKey;
import com.mentorlens.ai.AiProvider;
import com.mentorlens.ai.AiProviders;
import com.mentorlens.ai.KeyCrypto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

/** The signed-in student's settings. The API key goes in and never comes out. */
@RestController
@RequestMapping("/api/me")
class MeController {

    static final int TESTS_PER_MINUTE = 5;
    static final int ALL_TESTS_PER_MINUTE = 30; // across all students

    // the messages are fixed: a rejected value must never be echoed
    record KeyRequest(
            @NotNull(message = "is required")
            @Pattern(regexp = "GEMINI|OPENAI|ANTHROPIC|OPENROUTER",
                    message = "must be GEMINI, OPENAI, ANTHROPIC or OPENROUTER") String provider,
            @NotNull(message = "is required")
            @Pattern(regexp = "[\\x21-\\x7E]{10,300}",
                    message = "must be 10 to 300 characters with no spaces") String apiKey) {
        @Override
        public String toString() {
            return "KeyRequest[" + provider + "]";
        }
    }

    private final UserRepository users;
    private final KeyCrypto crypto;
    private final AiProviders providers;
    private final FixedWindow<UUID> tests = new FixedWindow<>(TESTS_PER_MINUTE, System::currentTimeMillis);
    // saving asks the provider too, so it needs the same limits: otherwise it could be used to check stolen keys
    private final FixedWindow<UUID> saves = new FixedWindow<>(TESTS_PER_MINUTE, System::currentTimeMillis);
    private final FixedWindow<String> allSaves = new FixedWindow<>(ALL_TESTS_PER_MINUTE, System::currentTimeMillis);
    private final FixedWindow<String> allTests = new FixedWindow<>(ALL_TESTS_PER_MINUTE, System::currentTimeMillis);

    MeController(UserRepository users, KeyCrypto crypto, AiProviders providers) {
        this.users = users;
        this.crypto = crypto;
        this.providers = providers;
    }

    @GetMapping
    Map<String, Object> me(@AuthenticationPrincipal Jwt jwt) {
        User u = user(jwt);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", u.email);
        body.put("ai", u.aiKeyCipher == null ? null : ai(u));
        return body;
    }

    @PutMapping("/ai-key")
    Map<String, Object> save(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody KeyRequest r) {
        AiProvider provider = AiProvider.valueOf(r.provider());
        User u = user(jwt);
        if (!saves.allow(u.id) || !allSaves.allow("all")) throw tooManyTests();
        u.setAiKey(provider, pickModel(provider, r.apiKey()), crypto.encrypt(r.apiKey(), u.id),
                r.apiKey().substring(r.apiKey().length() - 4));
        return ai(users.save(u));
    }

    /** Null when the provider cannot be reached: the key is saved, and the model is picked on first use. */
    private String pickModel(AiProvider provider, String apiKey) {
        String model;
        try {
            model = providers.pickModel(provider, apiKey);
        } catch (HttpClientErrorException e) {
            throw switch (e.getStatusCode().value()) { // the status only: the body can quote part of the key
                case 400, 401 -> refused("The provider rejected this key. Check the key and the provider you chose.");
                case 403 -> refused("The provider does not let this key list its models. Allow that, or create a new key.");
                default -> e.getStatusCode().value() == 429
                        ? refused("The provider says this key is over its limit. Try again later.")
                        : refused("The provider refused this key (HTTP " + e.getStatusCode().value() + ").");
            };
        } catch (RuntimeException e) {
            return null;
        }
        if (model == null) throw refused("This key has no suitable text model. Try another provider or key.");
        return model;
    }

    private static ResponseStatusException refused(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    @DeleteMapping("/ai-key")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal Jwt jwt) {
        User u = user(jwt);
        u.setAiKey(null, null, null, null);
        users.save(u);
    }

    @PostMapping("/ai-key/test")
    Map<String, Object> test(@AuthenticationPrincipal Jwt jwt) {
        User u = user(jwt);
        if (!tests.allow(u.id)) throw tooManyTests();
        if (u.aiKeyCipher == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No API key is saved");
        }
        String key;
        try {
            key = crypto.decrypt(u.aiKeyCipher, u.id);
        } catch (RuntimeException e) {
            return failed("The saved key can no longer be read. Save it again.");
        }
        // counted last, so only calls that reach a provider use up the shared limit
        if (!allTests.allow("all")) throw tooManyTests();
        try {
            String reply = providers.complete(new AiKey(u.aiProvider, u.aiModel, key, u.id),
                    "Reply with this JSON only: {\"ok\": true}");
            return reply.isBlank() ? failed("The provider sent an empty reply") : Map.of("ok", true);
        } catch (RestClientResponseException e) {
            // the status only: a provider's error body can quote part of the key
            int status = e.getStatusCode().value();
            return failed("HTTP " + status + ": " + reason(status));
        } catch (RuntimeException e) {
            return failed("Could not reach the provider or read its reply");
        }
    }

    private static String reason(int status) {
        return switch (status) {
            case 400 -> "the request was rejected; check the key";
            case 401 -> "the key was rejected";
            case 402 -> "the account has no credit";
            case 403 -> "the key is not allowed to do this";
            case 404 -> "the model was not found";
            case 429 -> "rate limit or quota reached";
            default -> status >= 500 ? "the provider had an error" : "the provider refused the request";
        };
    }

    private static Map<String, Object> failed(String message) {
        return Map.of("ok", false, "message", message);
    }

    private static ResponseStatusException tooManyTests() {
        return new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many tries. Wait a minute and try again.");
    }

    private Map<String, Object> ai(User u) {
        Map<String, Object> ai = new LinkedHashMap<>();
        ai.put("provider", u.aiProvider);
        ai.put("model", u.aiModel);
        ai.put("hint", u.aiKeyHint);
        ai.put("readable", readable(u));
        return ai;
    }

    private boolean readable(User u) {
        try {
            crypto.decrypt(u.aiKeyCipher, u.id);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private User user(Jwt jwt) {
        return users.findById(UUID.fromString(jwt.getSubject()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Missing or invalid token"));
    }
}
