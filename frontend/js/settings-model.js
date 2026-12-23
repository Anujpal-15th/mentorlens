// Pure logic for the Settings page: the providers, form checks and the saved-key summary. No DOM.
// The checks mirror PUT /api/me/ai-key; the server validates again.

export const PROVIDERS = [
  { id: 'GEMINI', name: 'Google Gemini', about: 'Google’s Gemini models.' },
  { id: 'OPENAI', name: 'OpenAI', about: 'OpenAI’s GPT models.' },
  { id: 'ANTHROPIC', name: 'Anthropic Claude', about: 'Anthropic’s Claude models.' },
  { id: 'OPENROUTER', name: 'OpenRouter', about: 'Many companies’ models with one key.' },
];

export const provider = (id) => PROVIDERS.find((p) => p.id === id);

// Returns {field: message} for every invalid field; {} means the form can be sent.
export function validate({ provider: id, apiKey = '' }) {
  const errors = {};
  const key = apiKey.trim();
  if (!provider(id)) errors.provider = 'Choose a provider.';
  if (!key) errors.apiKey = 'Enter your API key.';
  else if (/\s/.test(key)) errors.apiKey = 'An API key has no spaces or line breaks.';
  else if (key.length < 10 || key.length > 300) errors.apiKey = 'An API key is 10 to 300 characters long.';
  return errors;
}

// What the saved-key row shows, or null when no key is saved.
export function savedKey(ai) {
  if (!ai) return null;
  return {
    provider: provider(ai.provider)?.name || ai.provider,
    model: ai.model || 'chosen on first use',
    last4: ai.hint || '',
    readable: ai.readable !== false,
  };
}
