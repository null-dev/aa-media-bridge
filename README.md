# AA Media Bridge

An Android app that bridges media sessions from apps without native Android Auto support into Android Auto.

## How it works

Android Auto only shows media apps that expose a `MediaBrowserService`. AA Media Bridge runs a background service that detects active media sessions, wraps them in a proxy `MediaBrowserService` that Android Auto can discover, and mirrors playback state and controls bidirectionally — so you can control any media app from your car's head unit.

## Features

- **Auto mode** — automatically detects and bridges apps that lack Android Auto support
- **Manual mode** — explicitly allowlist specific apps to bridge
- Mirrors playback metadata (title, artist, album art) and state (play/pause, position)
- Forwards media controls (play, pause, skip, seek, custom actions) back to the real app
- Only runs as a foreground service when actively connected to a car with bridged sessions

## Setup

1. Install the app
2. Grant **Notification Access** when prompted (required to access other apps' media sessions)
3. Connect to Android Auto — eligible media apps will be bridged automatically

## Requirements

- Android 9 (API 28) or higher
- Android Auto

## Building

```bash
./gradlew assembleDebug
```
