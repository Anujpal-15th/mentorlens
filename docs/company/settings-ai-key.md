# Spec: Settings page with your own AI key (any provider)

**User request:** "I can enter the API key in the profile setting. Any AI API key."

## Behaviour
- **Page:** a new `settings.html`, linked from the top bar as "Settings" when signed in. It shows the email, an "AI provider" section and a "Remove key" option.
- **Providers:** Google Gemini, OpenAI, Anthropic Claude, and OpenRouter (one OpenAI-style API that reaches many models).
  - **Gemini:** default model `gemini-flash-latest`.
  - **Anthropic:** default model `claude-opus-5-6`. Anthropic requires 30-day data retention for this model, so say so in the help text.
  - **OpenAI and OpenRouter:** the model is **required**, with placeholder examples, because their model names change often.
- **Saving:** the key is sent once and never shown again. The page then reads "Saved · Anthropic · claude-opus-5-6 · ends in …a1b2".
- **Test:** the "Test key" button makes one tiny call with the saved key and shows "Works" or the provider's error (status and a short reason, never the key).
- **Whose key is used:**
  - A student who saved a key has their AI feedback made with it, and the global daily cap of 300 is skipped for them. The per-student limit of 20 a day still applies.
  - A student with no key uses the server key (`AI_API_KEY`, Gemini), as today.

## Backend
- **`User` gets new fields:** `aiProvider` (enum `GEMINI|OPENAI|ANTHROPIC|OPENROUTER`, nullable), `aiModel` (nullable), `aiKeyCipher` (text, nullable) and `aiKeyHint` (the last 4 characters).
- **Encryption:** AES-256-GCM with a random 12-byte IV, stored as base64(iv‖ciphertext).
  - The key comes from `AI_KEY_SECRET` if set, otherwise from SHA-256 of `"mentorlens-ai-key:" + JWT_SECRET`.
  - Mark the fallback with a ponytail comment: rotating `JWT_SECRET` makes saved keys unreadable.
  - The key is never logged and never returned.
- **Endpoints** (all need a login):
  - `GET /api/me` returns `{ "email", "ai": { "provider", "model", "hint" } | null }`.
  - `PUT /api/me/ai-key` takes `{ "provider", "model"?, "apiKey" }` and returns 200 with the same `ai` object. It validates that:
    - the provider is one of the enum values;
    - `apiKey` is 10 to 300 characters with no whitespace;
    - `model` is at most 100 characters of `[A-Za-z0-9._:/-]`, and is required for OpenAI and OpenRouter.
  - `DELETE /api/me/ai-key` returns 204.
  - `POST /api/me/ai-key/test` returns `{ "ok": true }` or `{ "ok": false, "message" }`. It is limited to 5 a minute per student (429).
- **Provider calls:** keep the prompt, the JSON validation and the retry in one place. Each provider adapter only does `String complete(String prompt, String apiKey, String model)` and returns empty or throws on failure, with a timeout.
  - **Gemini:** the existing request.
  - **OpenAI and OpenRouter:** `POST {base}/chat/completions` with `Authorization: Bearer`, one user message, reading `choices[0].message.content`.
    - OpenAI base: `https://api.openai.com/v1`.
    - OpenRouter base: `https://openrouter.ai/api/v1`.
    - Base URLs are fixed, never taken from the user, to avoid SSRF.
  - **Anthropic:** `POST https://api.anthropic.com/v1/messages` with these headers: `x-api-key`, `anthropic-version: 2026-10-21` and `content-type: application/json`.
    - Body: `{ "model", "max_tokens": 16000, "messages": [{ "role": "user", "content": prompt }] }`.
    - Read the first content block with `type == "text"`.
    - When `stop_reason` is `"refusal"`, treat it as empty.
    - Plain HTTP, matching the existing Gemini client; no SDK dependency.
- **Pipeline:** choose the user's provider and key when saved, otherwise the server's Gemini key.
- **Tests:**
  - Encryption round-trip, and a different IV each time.
  - Each endpoint, including 401, validation errors, never echoing the key, and the 429 on test.
  - The pipeline uses the student's key and skips the global cap.
  - Each adapter parses a canned response (with a mocked HTTP server or RestClient).

## Frontend
- **Files:** `settings.html`, `js/settings.js` and `tests/settings.test.js` (pure helpers), plus a Settings link in the top bar (`ui.js`).
- **`api.js`:** add `me()`, `saveAiKey(provider, model, apiKey)`, `deleteAiKey()` and `testAiKey()`.
- **The form:**
  - A provider `<select>`, a model input whose placeholder and required state follow the provider, and a password-type key input with a show/hide button.
  - Save, Test and Remove (with a confirm) buttons.
  - The field is cleared after saving.
  - A short privacy note: the key is stored encrypted, used only for your own submissions, and sent to the chosen provider.
- **Behaviour:** same look as the other pages, keyboard and screen-reader friendly, no innerHTML, motion off under reduced motion.
