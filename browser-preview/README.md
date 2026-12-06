# JARVIS Browser Preview

This JavaScript browser app is a separate preview of the native Android JARVIS interface. It uses browser speech recognition and speech synthesis where available, local response logic, and `localStorage` for conversation history.

## Run locally

```cmd
npm.cmd install
npm.cmd run dev
```

Open the local URL printed by Vite, usually `http://localhost:5173`. Browser speech recognition requires a supported browser and microphone permission; its speech service may use the network. Text input works when speech recognition is unavailable.
