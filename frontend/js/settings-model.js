// Pure logic for the Settings page: the providers, form checks and the saved-key line. No DOM.
// The checks mirror PUT /api/me/ai-key; the server validates again.

export const PROVIDERS = [
  {
    id: 'GEMINI', label: 'Google Gemini', name: 'Google Gemini',
    defaultModel: 'gemini-flash-latest', modelRequired: false, placeholder: 'gemini-flash-latest',
    help: 'Leave empty to use gemini-flash-latest.',
  },
  {
    id: 'OPENAI', label: 'OpenAI', name: 'OpenAI',
    defaultModel: '', modelRequired: true, placeholder: 'e.g. gpt-…',
    help: 'Required. Copy a model name from your OpenAI account.',
  },
  {
    id: 'ANTHROPIC', label: 'Anthropic Claude', name: 'Anthropic Claude',
    defaultModel: 'claude-opus-5-6', modelRequired: false, placeholder: 'claude-opus-5-6',
    help: 'Leave empty to use claude-opus-5-6. Needs 30-day data retention enabled on your Anthropic account.',
  },
  {
    id: 'OPENROUTER', label: 'OpenRouter (many models with one key)', name: 'OpenRouter',
    defaultModel: '', modelRequired: true, placeholder: 'e.g. meta-llama/…',
    help: 'Required. Use the model ID shown on OpenRouter, in the form vendor/model.',
  },
];

export const provider = (id) => PROVIDERS.find((p) => p.id === id);

// Returns {field: message} for every invalid field; {} means the form can be sent.
export function validate({ provider: id, model = '', apiKey = '' }) {
  const errors = {};
  const p = provider(id);
  const m = model.trim();
  const key = apiKey.trim();
  if (!p) errors.provider = 'Choose a provider.';
  if (!m && p?.modelRequired) errors.model = `Enter a model name for ${p.name}.`;
  else if (m.length > 100) errors.model = 'Use at most 100 characters.';
  else if (m && !/^[A-Za-z0-9._:/-]+$/.test(m)) errors.model = 'Use only letters, digits and . _ : / - (no spaces).';
  if (!key) errors.apiKey = 'Enter your API key.';
  else if (/\s/.test(key)) errors.apiKey = 'An API key has no spaces or line breaks.';
  else if (key.length < 10 || key.length > 300) errors.apiKey = 'An API key is 10 to 300 characters long.';
  return errors;
}

// "Saved · Anthropic Claude · claude-opus-5-6 · ends in …a1b2", or null when no key is saved.
export function savedLine(ai) {
  if (!ai) return null;
  if (ai.readable === false) return 'This key can no longer be read. Save it again.';
  return ['Saved', provider(ai.provider)?.name || ai.provider, ai.model, ai.hint && `ends in …${ai.hint}`]
    .filter(Boolean).join(' · ');
}
