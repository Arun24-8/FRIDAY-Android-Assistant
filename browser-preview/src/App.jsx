import { useEffect, useRef, useState } from 'react'
import { Icon } from './components/Icons.jsx'
import { useAssistant } from './hooks/useAssistant.js'
import { supportsSpeechInput } from './voice/speech.js'
import './App.css'

const quickActions = [
  { label: 'Set Alarm', icon: 'alarm' },
  { label: 'Open Apps', icon: 'apps' },
  { label: 'Make a Call', icon: 'phone' },
  { label: 'Send Message', icon: 'send' },
]

function formatTime(timestamp) {
  return new Intl.DateTimeFormat(undefined, {
    hour: 'numeric',
    minute: '2-digit',
  }).format(timestamp)
}

function App() {
  const {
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
  } = useAssistant()
  const [draft, setDraft] = useState('')
  const conversationRef = useRef(null)

  useEffect(() => {
    const conversation = conversationRef.current
    if (conversation) {
      conversation.scrollTo({ top: conversation.scrollHeight, behavior: 'smooth' })
    }
  }, [messages])

  function submitMessage(event) {
    event.preventDefault()
    const text = draft.trim()
    if (!text || status === 'PROCESSING') return
    setDraft('')
    sendText(text)
  }

  function handleMicrophone() {
    if (status === 'LISTENING') {
      stopListening()
    } else if (status === 'SPEAKING') {
      stopSpeaking()
    } else if (status === 'READY') {
      startListening()
    }
  }

  function handleClearConversation() {
    if (messages.length === 0) return
    if (window.confirm('Clear the saved conversation from this browser?')) {
      clearConversation()
    }
  }

  return (
    <div className="app-shell">
      <div className="ambient ambient-one" aria-hidden="true" />
      <div className="ambient ambient-two" aria-hidden="true" />

      <header className="topbar">
        <div className="brand">
          <div className="brand-mark" aria-hidden="true"><span>F</span></div>
          <div className="brand-copy">
            <div className="brand-name">FRIDAY</div>
            <div className="brand-subtitle">PERSONAL AI ASSISTANT</div>
          </div>
        </div>
        <div className="system-indicator"><span className="indicator-dot" />BROWSER PREVIEW</div>
        <div className="topbar-right">
          <span className="topbar-label">SYSTEM ONLINE</span>
          <span className="settings-mark" title="Settings coming soon" aria-hidden="true">
            <Icon name="settings" size={19} />
          </span>
        </div>
      </header>

      <main className="dashboard">
        <section className="assistant-column" aria-labelledby="welcome-title">
          <div className="welcome-block">
            <div className="eyebrow"><span /> YOUR PERSONAL ASSISTANT</div>
            <h1 id="welcome-title">Hello! I am <span>FRIDAY.</span></h1>
            <p className="welcome-subtitle">How can I help you today?</p>
            <div className={`status-pill status-${status.toLowerCase()}`}>
              <span className="status-dot" />{status}
            </div>
          </div>

          <div className={`mic-stage ${status === 'LISTENING' ? 'is-listening' : ''} ${status === 'SPEAKING' ? 'is-speaking' : ''}`}>
            <div className="orbit orbit-outer" />
            <div className="orbit orbit-middle" />
            <div className="orbit orbit-inner" />
            <div className="orbit-core" />
            <button
              className={`mic-button ${status === 'LISTENING' ? 'mic-active' : ''}`}
              type="button"
              onClick={handleMicrophone}
              disabled={status === 'PROCESSING'}
              aria-label={status === 'LISTENING' ? 'Stop listening' : status === 'SPEAKING' ? 'Stop speaking' : 'Start voice input'}
            >
              {status === 'PROCESSING'
                ? <span className="loader" aria-label="Processing" />
                : <Icon name={status === 'LISTENING' ? 'stop' : 'mic'} size={29} />}
            </button>
            {status === 'LISTENING' && (
              <div className="sound-bars" aria-hidden="true">
                {Array.from({ length: 15 }, (_, i) => <i key={i} />)}
              </div>
            )}
          </div>

          <div className="mic-caption">
            <span className="caption-main">
              {status === 'READY' && 'TAP TO SPEAK'}
              {status === 'LISTENING' && 'I’M LISTENING'}
              {status === 'PROCESSING' && 'PROCESSING'}
              {status === 'SPEAKING' && 'FRIDAY IS SPEAKING'}
            </span>
            <span className="caption-sub">
              {status === 'READY' && 'Voice or message — your choice'}
              {status === 'LISTENING' && 'Tap the center to stop'}
              {status === 'PROCESSING' && 'Preparing a response'}
              {status === 'SPEAKING' && 'Tap the center to stop playback'}
            </span>
          </div>

          {status === 'SPEAKING' && (
            <button className="stop-speaking" type="button" onClick={stopSpeaking}>
              <Icon name="stop" size={13} /> Stop speaking
            </button>
          )}

          {notice && (
            <div className="notice" role="status">
              <span>{notice}</span>
              <button type="button" aria-label="Dismiss message" onClick={dismissNotice}>×</button>
            </div>
          )}

          <form className="message-form" onSubmit={submitMessage}>
            <label className="visually-hidden" htmlFor="message-input">Send a text message to FRIDAY</label>
            <input
              id="message-input"
              value={draft}
              onChange={(event) => setDraft(event.target.value)}
              placeholder="Type a message..."
              maxLength={500}
              disabled={status === 'PROCESSING'}
            />
            <button
              type="submit"
              aria-label="Send message"
              disabled={!draft.trim() || status === 'PROCESSING'}
            >
              <Icon name="send" size={17} />
            </button>
          </form>

          <section className="quick-actions" aria-labelledby="quick-actions-title">
            <div className="section-heading">
              <h2 id="quick-actions-title">QUICK ACTIONS</h2>
              <span className="section-line" />
            </div>
            <div className="quick-grid">
              {quickActions.map((action) => (
                <button
                  className="quick-card"
                  key={action.label}
                  type="button"
                  onClick={() => showNotice(`${action.label} is coming soon.`)}
                >
                  <span className="quick-icon"><Icon name={action.icon} size={17} /></span>
                  <span>{action.label}</span>
                  <span className="quick-arrow">↗</span>
                </button>
              ))}
            </div>
          </section>
        </section>

        <section className="conversation-column" aria-labelledby="conversation-title">
          <div className="conversation-header">
            <div>
              <div className="eyebrow">YOUR SESSION</div>
              <h2 id="conversation-title">Conversation</h2>
            </div>
            <div className="history-state">
              <span className={historyPersistent ? 'history-dot' : 'history-dot history-memory'} />
              {historyPersistent ? 'SAVED LOCALLY' : 'SESSION ONLY'}
            </div>
          </div>

          <div className={`conversation-body ${messages.length === 0 ? 'is-empty' : ''}`} ref={conversationRef} aria-live="polite">
            {messages.length === 0 ? (
              <div className="empty-state">
                <div className="empty-orbit"><span className="empty-core">F</span></div>
                <h3>A clear channel.</h3>
                <p>Your conversation will appear here.<br />Speak or send a message to begin.</p>
                <div className="empty-signal"><span /><span /><span /><span /><span /></div>
              </div>
            ) : (
              <div className="message-list">
                {messages.map((message) => (
                  <article className={`message-row message-${message.sender}`} key={message.id}>
                    {message.sender === 'assistant' && <div className="message-avatar">F</div>}
                    <div className="message-content">
                      <div className="message-meta">
                        <span>{message.sender === 'assistant' ? 'FRIDAY' : 'YOU'}</span>
                        <time dateTime={new Date(message.timestamp).toISOString()}>{formatTime(message.timestamp)}</time>
                      </div>
                      <div className="message-bubble">{message.text}</div>
                    </div>
                  </article>
                ))}
                {status === 'PROCESSING' && (
                  <div className="thinking-row"><span /><span /><span /> FRIDAY is thinking</div>
                )}
              </div>
            )}
          </div>

          <div className="conversation-footer">
            <div className="voice-note">
              <Icon name="shield" size={14} />
              <span>Browser voice services may use a network connection.</span>
            </div>
            <button
              className="clear-button"
              type="button"
              onClick={handleClearConversation}
              disabled={messages.length === 0}
            >
              <Icon name="trash" size={14} />
              Clear conversation
            </button>
          </div>
        </section>
      </main>

      <footer className="app-footer">
        <span><span className="footer-orbit">◉</span> POWERED BY FRIDAY</span>
        <span>{supportsSpeechInput() ? 'VOICE READY' : 'VOICE INPUT NOT SUPPORTED IN THIS BROWSER'}</span>
        <span>LOCAL RESPONSE MODE <i /></span>
      </footer>
    </div>
  )
}

export default App
