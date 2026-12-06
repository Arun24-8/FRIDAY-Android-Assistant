function getRecognitionConstructor() {
  return window.SpeechRecognition ?? window.webkitSpeechRecognition ?? null
}

export function supportsSpeechInput() {
  return getRecognitionConstructor() !== null
}

export function createSpeechRecognition({ onStart, onTranscript, onError, onEnd }) {
  const Recognition = getRecognitionConstructor()
  if (!Recognition) return null

  const recognition = new Recognition()
  recognition.lang = navigator.language || 'en-US'
  recognition.continuous = false
  recognition.interimResults = false
  recognition.maxAlternatives = 1
  recognition.onstart = onStart
  recognition.onresult = (event) => {
    const transcript = event.results[event.resultIndex]?.[0]?.transcript?.trim()
    if (transcript) onTranscript(transcript)
    else onError('No speech was recognized. Please try again.')
  }
  recognition.onerror = (event) => {
    if (event.error === 'aborted') return

    const messages = {
      'not-allowed': 'Microphone access was denied. Allow microphone access in your browser settings.',
      'service-not-allowed': 'The browser speech service is unavailable for this site.',
      network: 'Browser speech recognition could not connect. Check your connection and try again.',
      'no-speech': 'No speech was detected. Please try again.',
      'audio-capture': 'No microphone was found. Connect a microphone and try again.',
      'language-not-supported': 'Speech recognition does not support your browser language.',
    }
    onError(messages[event.error] || 'Speech recognition failed. Please try again.')
  }
  recognition.onend = onEnd
  return recognition
}

export function speakResponse(text, { onStart, onEnd, onError }) {
  if (!('speechSynthesis' in window) || !('SpeechSynthesisUtterance' in window)) {
    throw new Error('Spoken responses are not supported in this browser.')
  }

  const utterance = new SpeechSynthesisUtterance(text)
  utterance.lang = navigator.language || 'en-US'
  utterance.onstart = onStart
  utterance.onend = onEnd
  utterance.onerror = (event) => {
    if (event.error !== 'canceled' && event.error !== 'interrupted') {
      onError('The browser could not speak this response.')
    }
  }
  window.speechSynthesis.cancel()
  window.speechSynthesis.speak(utterance)
}
