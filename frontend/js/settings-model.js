// Pure logic for the Settings page: the providers, form checks and the saved-key summary. No DOM.
// The checks mirror PUT /api/me/ai-key; the server validates again.

export const PROVIDERS = [
  {
    id: 'GEMINI', about: 'Google’s Gemini models.', name: 'Google Gemini',
    defaultModel: 'gemini-flash-latest', modelRequired: false, placeholder: 'gemini-flash-latest',
    help: 'Leave empty to use gemini-flash-latest.',
  },
  {
    id: 'OPENAI', about: 'OpenAI’s GPT models.', name: 'OpenAI',
    defaultModel: '', modelRequired: true, placeholder: 'e.g. gpt-…',
    help: 'Required. Copy a model name from your OpenAI account.',
  },
  {
    id: 'ANTHROPIC', about: 'Anthropic’s Claude models.', name: 'Anthropic Claude',
    defaultModel: 'claude-opus-5-6', modelRequired: false, placeholder: 'claude-opus-5-6',
    help: 'Leave empty to use claude-opus-5-6. Needs 30-day data retention enabled on your Anthropic account.',
  },
  {
    id: 'OPENROUTER', about: 'Many companies’ models with one key.', name: 'OpenRouter',
    defaultModel: '', modelRequired: true, placeholder: 'e.g. meta-llama/…',
    help: 'Required. Use the model ID shown on OpenRouter, in the form vendor/model.',
  },
];

export const provider = (id) => PROVIDERS.find((p) => p.id === id);

// Returns {field: message} for every invalid field; {} means the form can be sent.
// The key may stay empty when a readable one is saved for the same provider: only the model changes then.
export function validate({ provider: id, model = '', apiKey = '' }, saved = null) {
  const errors = {};
  const p = provider(id);
  const m = model.trim();
  const key = apiKey.trim();
  if (!p) errors.provider = 'Choose a provider.';
  if (!m && p?.modelRequired) errors.model = `Enter a model name for ${p.name}.`;
  else if (m.length > 100) errors.model = 'Use at most 100 characters.';
  else if (m && !/^[A-Za-z0-9._:/-]+$/.test(m)) errors.model = 'Use only letters, digits and . _ : / - (no spaces).';
  const keepsKey = saved?.provider === id && saved.readable !== false;
  if (!key) { if (!keepsKey) errors.apiKey = 'Enter your API key.'; }
  else if (/\s/.test(key)) errors.apiKey = 'An API key has no spaces or line breaks.';
  else if (key.length < 10 || key.length > 300) errors.apiKey = 'An API key is 10 to 300 characters long.';
  return errors;
}

// What the saved-key row shows, or null when no key is saved.
export function savedKey(ai) {
  if (!ai) return null;
  return {
    provider: provider(ai.provider)?.name || ai.provider,
    model: ai.model || provider(ai.provider)?.defaultModel || '',
    last4: ai.hint || '',
    readable: ai.readable !== false,
  };
}
