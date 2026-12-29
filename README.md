# Tara AI — Personal Assistant (Android)

An original Hinglish personal assistant Android app built from scratch with Kotlin, Material 3, Accessibility Screen Control, Floating Orb, and the Gemini API (bring your own key).

## Features (v4.1.0)
- **Gemini 3.5 / 3.8 Auto-Fallback:** Uses `gemini-3.5-flash-lite` by default (with `gemini-3.8-flash` & `gemini-2.0-flash` fallback).
- **Sweet & Loving Hinglish Tone:** Natural, caring default persona + 4 other tone presets and editable custom prompt.
- **Natural Female Voice + Emotional Prosody:** Picks the best installed Indian English / Hindi (`en-IN` / `hi-IN`) female TTS voice with mood-adaptive rate & pitch and a **Test Female Voice** button in Settings.
- **Hands-Free Voice (VAD) & Barge-In:** Continuous turn detection with instant interruption (tap Orb, tap Mic, or say *"ruko"* / *"stop"*).
- **Mood & Laughter Awareness:** Detects user mood (`Laughing`, `Happy`, `Excited`, `Stressed`, `Tired`, `Sad`) to adapt tone & voice.
- **Smart Long-Term Memory (SQLite):** On-device categorized memory with relevance scoring and a Memory manager dialog.
- **Live Screen Reading & Smart Toggle Control:** Floating Tara Orb + Accessibility service reads visible UI text (passwords masked) and toggles switches ON/OFF accurately.
- **One-Tap Routines:** Good Morning, Study/Focus Mode, Sleep Mode, and Relax Mode.
- **Bank Mode (Privacy Pause):** One-tap `disableSelf()` pause + automatic screen-read pause and Floating Orb auto-hide on banking/UPI apps.
- **Quick Settings Tile, Morning Briefing, 4 Accent Themes & JSON Backup Export** (API keys are never exported).
- **Optimized for Android 15 / 20:9 pOLED Displays (e.g. Moto Edge 50 Pro):** Proper edge-to-edge `WindowInsets` handling for status bar, display cutout, gesture bar, and IME keyboard.

## Download APK
Grab the latest `TaraAI-v4.1.apk` from the **Releases** tab of this repository.

## Setup
1. Install `TaraAI-v4.1.apk` on Android 8.0+ (API 26–35).
2. Enable **Tara AI Screen Assistant** in Accessibility Settings for live screen control.
3. Tap **Floating Orb: OFF** and allow **Display over other apps** for on-screen control over any app.
4. Open **Settings** and paste your own Gemini API key.
