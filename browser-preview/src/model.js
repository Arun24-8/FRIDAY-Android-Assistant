export const ASSISTANT_STATUS = {
  READY: 'READY',
  LISTENING: 'LISTENING',
  PROCESSING: 'PROCESSING',
  SPEAKING: 'SPEAKING',
}

export function createMessage(text, sender) {
  return {
    id: globalThis.crypto?.randomUUID?.() ?? `${Date.now()}-${Math.random().toString(16).slice(2)}`,
    text,
    sender,
    timestamp: Date.now(),
  }
}

export function isConversationMessage(value) {
  return value !== null
    && typeof value === 'object'
    && typeof value.id === 'string'
    && typeof value.text === 'string'
    && (value.sender === 'user' || value.sender === 'assistant')
    && Number.isFinite(value.timestamp)
}
