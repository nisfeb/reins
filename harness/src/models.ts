// The Claude models this machine offers, wire id to label, in menu order.
// They ride the claude-code agent's meta, so a client lists what the harness
// can run: a new model needs a harness update (or harness.json's
// claudeModels), never an app release. An older client keeps its own list.
// "default" sends no model, so the bundled SDK picks its own.
import { isModel } from './driver.js';

export interface ModelEntry { id: string; label: string }

export const CLAUDE_MODELS: ModelEntry[] = [
  { id: 'default', label: 'Default (latest)' },
  { id: 'claude-fable-5-2', label: 'Fable 5.2' },
  { id: 'claude-opus-5-6', label: 'Opus 5.6' },
  { id: 'claude-sonnet-5-6', label: 'Sonnet 5.6' },
  { id: 'claude-haiku-5-5', label: 'Haiku 5.5' },
  { id: 'claude-opus-5-5', label: 'Opus 5.5' },
  { id: 'claude-fable-5-1', label: 'Fable 5.1' },
  { id: 'claude-sonnet-5-5', label: 'Sonnet 5.5' },
  { id: 'claude-opus-5', label: 'Opus 5' },
  { id: 'claude-sonnet-5', label: 'Sonnet 5' },
  { id: 'claude-fable-5', label: 'Fable 5' },
  { id: 'claude-opus-4-8', label: 'Opus 4.8' },
  { id: 'claude-haiku-4-5', label: 'Haiku 4.5' },
];

const LABEL_MAX = 40;

// harness.json's claudeModels: [{"id","label"}, ...] in place of the list
// above; null when unset, or when nothing in it is usable (then the list
// above stands). "default" stays first whether listed or not.
export function modelsFrom(raw: unknown, warn: (m: string) => void): ModelEntry[] | null {
  if (raw === undefined) return null;
  if (!Array.isArray(raw)) { warn('claudeModels must be a list of {"id","label"}; the built-in list is used'); return null; }
  const out: ModelEntry[] = [];
  for (const m of raw) {
    const id = m?.id, label = m?.label;
    if (!isModel(id) || typeof label !== 'string' || !label.trim() || label.length > LABEL_MAX) {
      warn(`claudeModels: ${JSON.stringify(m)} is not {"id": a model id, "label": up to ${LABEL_MAX} characters}; ignored`);
      continue;
    }
    if (!out.some(x => x.id === id)) out.push({ id, label: label.trim() });
  }
  if (!out.length) { warn('claudeModels: nothing usable; the built-in list is used'); return null; }
  const def = out.find(x => x.id === 'default') ?? CLAUDE_MODELS[0];
  return [def, ...out.filter(x => x.id !== 'default')];
}
