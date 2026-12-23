package com.mentorlens.ai;

/** Which provider, model and key one AI call uses. */
public record AiKey(AiProvider provider, String model, String apiKey) {
    @Override
    public String toString() { // never print the key
        return provider + " " + model;
    }
}
