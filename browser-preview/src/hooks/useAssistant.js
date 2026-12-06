import { useCallback, useEffect, useRef, useState } from 'react'
import { createLocalResponse } from '../data/localResponder.js'
import { loadConversation, saveConversation } from '../data/conversationStorage.js'
import { ASSISTANT_STATUS, createMessage } from '../model.js'
import { createSpeechRecognition, speakResponse } from '../voice/speech.js'

export function useAssistant() {
  const [initialConversation] = useState(() => {
    try {
      return {
        messages: loadConversation(),
        historyPersistent: true,
        notice: null,
      }
    } catch (error) {
      return {
        messages: [],
        historyPersistent: false,
        notice: error instanceof Error ? error.message : 'Conversation history could not be loaded.',
      }
    }
  })
  const [messages, setMessages] = useState(initialConversation.messages)
  const [status, setStatus] = useState(ASSISTANT_STATUS.READY)
  const [notice, setNotice] = useState(initialConversation.notice)
  const [historyPersistent, setHistoryPersistent] = useState(initialConversation.historyPersistent)
  const messagesRef = useRef(initialConversation.messages)
  const historyPersistentRef = useRef(initialConversation.historyPersistent)
  const statusRef = useRef(status)
  const recognitionRef = useRef(null)
  const responseTimerRef = useRef(null)
  const speechRequestRef = useRef(0)

  const updateStatus = useCallback((nextStatus) => {
    statusRef.current = nextStatus
    setStatus(nextStatus)
  }, [])

  const persistMessages = useCallback((nextMessages) => {
    if (!historyPersistentRef.current) return
    try {
      saveConversation(nextMessages)
    } catch (error) {
      historyPersistentRef.current = false
      setHistoryPersistent(false)
      setNotice(error instanceof Error ? error.message : 'Conversation history could not be saved.')
    }
  }, [])

  const addMessage = useCallback((text, sender) => {
    const nextMessages = [...messagesRef.current, createMessage(text, sender)]
    messagesRef.current = nextMessages
    setMessages(nextMessages)
    persistMessages(nextMessages)
  }, [persistMessages])

  const processMessage = useCallback((text) => {
    const cleanText = text.trim()
    if (!cleanText || responseTimerRef.current !== null) return

    setNotice(null)
    updateStatus(ASSISTANT_STATUS.PROCESSING)
    addMessage(cleanText, 'user')
    responseTimerRef.current = window.setTimeout(() => {
      responseTimerRef.current = null
      const response = createLocalResponse(cleanText)
      addMessage(response, 'assistant')

      const requestId = ++speechRequestRef.current
      updateStatus(ASSISTANT_STATUS.SPEAKING)
      try {
        speakResponse(response, {
          onStart: () => {
            if (speechRequestRef.current === requestId) updateStatus(ASSISTANT_STATUS.SPEAKING)
          },
          onEnd: () => {
            if (speechRequestRef.current === requestId) updateStatus(ASSISTANT_STATUS.READY)
          },
          onError: (message) => {
            if (speechRequestRef.current !== requestId) return
            updateStatus(ASSISTANT_STATUS.READY)
            setNotice(message)
          },
        })
      } catch (error) {
        updateStatus(ASSISTANT_STATUS.READY)
        setNotice(error instanceof Error ? error.message : 'Spoken response failed.')
      }
    }, 260)
  }, [addMessage, updateStatus])

  const startListening = useCallback(() => {
    setNotice(null)
    const recognition = createSpeechRecognition({
      onStart: () => updateStatus(ASSISTANT_STATUS.LISTENING),
      onTranscript: processMessage,
      onError: (message) => {
        recognitionRef.current = null
        updateStatus(ASSISTANT_STATUS.READY)
        setNotice(message)
      },
      onEnd: () => {
        recognitionRef.current = null
        if (statusRef.current === ASSISTANT_STATUS.LISTENING) {
          updateStatus(ASSISTANT_STATUS.READY)
        }
      },
    })

    if (!recognition) {
      setNotice('Speech input is not supported in this browser. Try a current Chrome or Edge browser, or send a text message.')
      return
    }

    recognitionRef.current = recognition
    updateStatus(ASSISTANT_STATUS.LISTENING)
    try {
      recognition.start()
    } catch (error) {
      recognitionRef.current = null
      updateStatus(ASSISTANT_STATUS.READY)
      setNotice(error instanceof Error ? error.message : 'Could not start browser speech recognition.')
    }
  }, [processMessage, updateStatus])

  const stopListening = useCallback(() => {
    const recognition = recognitionRef.current
    recognitionRef.current = null
    updateStatus(ASSISTANT_STATUS.READY)
    try {
      recognition?.stop()
    } catch (error) {
      setNotice(error instanceof Error ? error.message : 'Could not stop speech recognition.')
    }
  }, [updateStatus])

  const stopSpeaking = useCallback(() => {
    speechRequestRef.current += 1
    if ('speechSynthesis' in window) window.speechSynthesis.cancel()
    updateStatus(ASSISTANT_STATUS.READY)
  }, [updateStatus])

  const clearConversation = useCallback(() => {
    messagesRef.current = []
    setMessages([])
    setNotice(null)
    persistMessages([])
  }, [persistMessages])

  const sendText = useCallback((text) => processMessage(text), [processMessage])
  const showNotice = useCallback((message) => setNotice(message), [])
  const dismissNotice = useCallback(() => setNotice(null), [])

  useEffect(() => () => {
    recognitionRef.current?.abort()
    if (responseTimerRef.current !== null) window.clearTimeout(responseTimerRef.current)
    speechRequestRef.current += 1
    if ('speechSynthesis' in window) window.speechSynthesis.cancel()
  }, [])

  return {
    messages,
    status,
    notice,
    historyPersistent,
    startListening,
    stopListening,
    stopSpeaking,
    sendText,
    clearConversation,
    showNotice,
    dismissNotice,
  }
}
