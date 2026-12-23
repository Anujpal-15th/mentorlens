package com.mentorlens.ai;

import java.util.UUID;

/** Which provider, model and key one AI call uses. The owner is null for the server's own key. */
public record AiKey(AiProvider provider, String model, String apiKey, UUID owner) {
    public AiKey(AiProvider provider, String model, String apiKey) {
        this(provider, model, apiKey, null);
    }

    @Override
    public String toString() { // never print the key
        return provider + " " + model;
    }
}
