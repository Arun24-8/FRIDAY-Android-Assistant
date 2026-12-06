export function createLocalResponse(message) {
  const text = message.trim()
  const lower = text.toLowerCase()

  if (/\b(hello|hi|hey)\b/.test(lower)) {
    return 'Hello. It’s good to hear from you. How can I help?'
  }
  if (lower.includes('how are you')) {
    return 'I’m operating normally and ready to assist.'
  }
  if (lower.includes('your name') || lower.includes('who are you')) {
    return 'I’m JARVIS, your personal assistant.'
  }
  if (lower.includes('time')) {
    return `The current time is ${new Intl.DateTimeFormat(undefined, {
      hour: 'numeric',
      minute: '2-digit',
    }).format(new Date())}.`
  }
  return `I heard you say: “${text}”. I’m using simple local response logic for now.`
}
