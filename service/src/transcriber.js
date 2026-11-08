import { Problem } from './store.js';

/** Audio the app records: AAC in MPEG-4, as `AudioRecorder` writes it. */
const AUDIO_TYPES = new Set(['audio/mp4', 'audio/m4a', 'audio/x-m4a', 'audio/aac', 'audio/mpeg', 'audio/wav', 'audio/webm', 'audio/ogg']);

export function audioType(value) {
  const type = (value || '').split(';')[0].trim().toLowerCase();
  if (!AUDIO_TYPES.has(type)) throw new Problem(415, 'audio_required', 'Send a voice recording.');
  return type;
}

/**
 * Speech-to-text through Deepgram's prerecorded endpoint. The key stays on the server: an Android
 * APK can be unpacked, so a key shipped in the app would not be a secret.
 */
export function deepgramTranscriber(config, fetcher = fetch) {
  return async (audio, contentType) => {
    if (!config.apiKey) throw new Problem(503, 'voice_unconfigured', 'Voice notes are being set up.');
    const language = config.language || 'en';
    const response = await fetcher(`https://api.deepgram.com/v1/listen?model=${encodeURIComponent(config.model || 'nova-3')}&smart_format=true&punctuate=true&language=${encodeURIComponent(language)}`, {
      method: 'POST', signal: AbortSignal.timeout(45_000),
      headers: { Authorization: `Token ${config.apiKey}`, 'Content-Type': contentType },
      body: audio,
    });
    if (!response.ok) throw new Problem(502, 'transcription_failed', 'That recording could not be transcribed. Please try again.');
    const text = await response.text();
    if (text.length > 200_000) throw new Error('Provider response too large');
    let result;
    try { result = JSON.parse(text); } catch { throw new Problem(502, 'transcription_failed', 'That recording could not be transcribed. Please try again.'); }
    const transcript = result.results?.channels?.[0]?.alternatives?.[0]?.transcript;
    if (typeof transcript !== 'string') throw new Problem(502, 'transcription_failed', 'That recording could not be transcribed. Please try again.');
    return transcript.trim().slice(0, 12_000);
  };
}
