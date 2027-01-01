// Subtle incoming-message tone, synthesized with WebAudio (no asset to load).
// Default ON; the user can turn it off in Settings, persisted in localStorage.
// Browsers only allow audio after a user gesture, so unlockChatSound() is
// called from pointer/key handlers and playChatSound() stays silent until
// the context is actually running.

export const CHAT_SOUND_KEY = 'baam-chat-sound';

export function chatSoundEnabled(): boolean {
  try { return localStorage.getItem(CHAT_SOUND_KEY) !== 'off'; } catch { return true; }
}

export function setChatSoundEnabled(on: boolean) {
  try { localStorage.setItem(CHAT_SOUND_KEY, on ? 'on' : 'off'); } catch { /* private mode */ }
}

let context: AudioContext | null = null;
let lastPlayed = 0;

export function unlockChatSound() {
  try {
    const Ctor = window.AudioContext || (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
    if (!Ctor) return;
    context ??= new Ctor();
    if (context.state === 'suspended') void context.resume().catch(() => {});
  } catch { /* audio unavailable: stay silent */ }
}

function tone(at: number, frequency: number) {
  if (!context) return;
  const osc = context.createOscillator(), gain = context.createGain();
  osc.type = 'sine';
  osc.frequency.value = frequency;
  gain.gain.setValueAtTime(0.0001, at);
  gain.gain.exponentialRampToValueAtTime(0.055, at + 0.02);
  gain.gain.exponentialRampToValueAtTime(0.0001, at + 0.32);
  osc.connect(gain).connect(context.destination);
  osc.start(at);
  osc.stop(at + 0.36);
}

/** Play the incoming tone (throttled so a burst of messages chirps once). */
export function playChatSound(force = false) {
  if (!chatSoundEnabled()) return;
  const now = Date.now();
  if (!force && now - lastPlayed < 900) return;
  unlockChatSound();
  if (!context || context.state !== 'running') return;
  lastPlayed = now;
  const at = context.currentTime + 0.01;
  tone(at, 1046.5);        // C6
  tone(at + 0.09, 1567.98); // G6, a soft two-note chime
}
