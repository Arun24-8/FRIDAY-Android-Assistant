import { isConversationMessage } from '../model.js'

const STORAGE_KEY = 'jarvis.browser.conversation.v1'

export function loadConversation() {
  let serialized
  try {
    serialized = window.localStorage.getItem(STORAGE_KEY)
  } catch {
    throw new Error('Browser storage is unavailable. Conversation history will remain in this session.')
  }

  if (!serialized) return []

  let parsed
  try {
    parsed = JSON.parse(serialized)
  } catch {
    throw new Error('Saved conversation data could not be read.')
  }

  if (!Array.isArray(parsed) || !parsed.every(isConversationMessage)) {
    throw new Error('Saved conversation data has an invalid format.')
  }
  return parsed
}

export function saveConversation(messages) {
  try {
    window.localStorage.setItem(STORAGE_KEY, JSON.stringify(messages))
  } catch {
    throw new Error('Conversation could not be saved in this browser.')
  }
}
