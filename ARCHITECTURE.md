# Android Auto Media Bridge — Architecture

## Overview

**Android Auto Media Bridge** is an Android background service application that exposes a proxy `MediaBrowserService` on behalf of media players that lack Android Auto support. Android Auto connects to this proxy, receives mirrored metadata/playback state, and sends media controls back through the bridge to the real player.

Apps to bridge are determined by a **bridge mode** setting (see `BridgeConfig`):
- **Auto mode (default):** detects all active media sessions whose package does not declare a `MediaBrowserService`, and bridges them automatically.
- **Manual mode:** the user provides an explicit allowlist of package names to bridge; auto-detection is disabled entirely.

```
┌─────────────────────────────────────────────────────────────┐
│                        Android Auto                         │
│  (connects via MediaBrowser / browses / sends controls)     │
└────────────────────────┬──────────────────┬─────────────────┘
                         │ MediaBrowser      │ MediaController
                         ▼                  ▼
┌─────────────────────────────────────────────────────────────┐
│               BridgeMediaBrowserService                     │
│  • Advertises itself to Android Auto                        │
│  • Holds one MediaSession per bridged player                │
│  • Routes commands → CommandDispatcher                      │
│  • Pushes metadata/state ← MetadataMirror                   │
└────────┬──────────────────────────────────────┬─────────────┘
         │                                      │
         ▼                                      ▼
┌──────────────────────┐            ┌───────────────────────┐
│  SessionScanner      │            │  CommandDispatcher    │
│  • Listens to        │            │  • Receives AA media  │
│    MediaSessionManager│           │    actions (play,      │
│  • Detects non-AA    │            │    pause, skip, seek) │
│    sessions          │            │  • Translates to      │
│  • Fires events to   │            │    MediaController    │
│    SessionRegistry   │            │    commands on target │
└──────────┬───────────┘            └──────────┬────────────┘
           │                                   │
           ▼                                   │
┌──────────────────────┐                       │
│  SessionRegistry     │◄──────────────────────┘
│  • Canonical list of │
│  BridgedSession      │
│  objects             │
│  • Manages lifecycle │
└──────────┬───────────┘
           │
           ▼
┌──────────────────────┐
│  MetadataMirror      │
│  • Subscribes to     │
│    MediaController   │
│    callbacks of      │
│    target session    │
│  • Converts          │
│    MediaMetadata,    │
│    PlaybackState,    │
│    queue to AA-      │
│    compatible forms  │
│  • Fetches/scales    │
│    album art bitmaps │
└──────────────────────┘
```

---

## Components

### 1. `BridgeMediaBrowserService` (Android Service)

The entry point Android Auto connects to. Declared in the manifest with the `android.media.browse.MediaBrowserService` intent filter and the `android.media.session.MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS` flag plus the `android.automotive.media` category so Android Auto discovers it.

Responsibilities:
- Implement `onGetRoot()` and `onLoadChildren()` to satisfy Android Auto's browse tree requirement (can expose a minimal single-item tree per bridged session, or a flat list of "now playing" items).
- Own a `MediaSession` per active `BridgedSession`; when only one session is bridged, expose it directly. When multiple exist, either expose them as children in the browse tree or use the most recently active one.
- Forward `MediaSession.Callback` events to `CommandDispatcher`.
- Receive state/metadata updates from `MetadataMirror` and call `MediaSession.setMetadata()` / `setPlaybackState()`.

### 2. `BridgeConfig`

A persistent configuration object (stored in `SharedPreferences` / `DataStore`) that controls bridging behaviour. Read by `SessionScanner` on every evaluation.

```kotlin
data class BridgeConfig(
    val mode: BridgeMode,
    val manualAllowlist: Set<String>,   // package names; used only in MANUAL mode
)

enum class BridgeMode { AUTO, MANUAL }
```

Changes to `BridgeConfig` are observed via a `Flow`; `SessionScanner` re-evaluates all active sessions immediately when the config changes.

### 3. `SessionScanner`

A component (runs inside the service) that continuously monitors other apps' media sessions.

Responsibilities:
- Calls `MediaSessionManager.getActiveSessions()` (requires `MEDIA_CONTENT_CONTROL` permission — granted via notification listener or device owner; see Permissions section).
- Registers an `OnActiveSessionsChangedListener` to react to sessions appearing/disappearing.
- For each active session, delegates to `BridgeFilter.shouldBridge()` to decide eligibility.
- Fires `SessionAddedEvent` / `SessionRemovedEvent` to `SessionRegistry`.
- Re-evaluates all active sessions when `BridgeConfig` changes (a session that was previously skipped may now be eligible, and vice-versa).

### 4. `BridgeFilter`

Stateless helper that encapsulates the eligibility logic, keeping `SessionScanner` free of policy decisions.

```kotlin
object BridgeFilter {
    fun shouldBridge(packageName: String, config: BridgeConfig, pm: PackageManager): Boolean =
        when (config.mode) {
            BridgeMode.AUTO   -> !hasAndroidAutoSupport(packageName, pm)
            BridgeMode.MANUAL -> packageName in config.manualAllowlist
        }

    private fun hasAndroidAutoSupport(pkg: String, pm: PackageManager): Boolean {
        // Query PackageManager for a MediaBrowserService in the target package.
        // If found → already AA-capable → return true (do NOT bridge).
    }
}
```

**Auto mode AA-support detection:** query the `PackageManager` for services with action `android.media.browse.MediaBrowserService` in the target package. If found → skip (already AA-capable). If not found → bridge it.

### 5. `SessionRegistry`

A simple in-memory store holding the current set of `BridgedSession` objects, keyed by `MediaSession.Token`.

Responsibilities:
- On `SessionAddedEvent`: create a `BridgedSession`, instantiate a `MetadataMirror` for it, allocate a proxy `MediaSession` inside `BridgeMediaBrowserService`, and register a `CommandDispatcher` binding.
- On `SessionRemovedEvent`: tear down the `BridgedSession`, release the proxy `MediaSession`, and unregister callbacks.
- Notify `BridgeMediaBrowserService` to refresh its browse tree and active session.

### 6. `BridgedSession` (Data/Lifecycle Object)

Encapsulates one mirrored player:

```kotlin
data class BridgedSession(
    val token: MediaSession.Token,
    val controller: MediaController,   // talks to the real player
    val proxySession: MediaSession,    // the AA-facing session
    val mirror: MetadataMirror,
    val dispatcher: CommandDispatcher,
)
```

### 7. `MetadataMirror`

Attaches a `MediaController.Callback` to the real player's `MediaController` and translates updates into the proxy `MediaSession`.

Responsibilities:
- `onMetadataChanged` → build `MediaMetadata` (title, artist, album, duration). Fetch album art: if the metadata contains a URI, load it with a simple HTTP/content resolver fetch; if it contains an embedded `Bitmap`, use it directly. Scale to Android Auto's preferred size (e.g. 800×800 px).
- `onPlaybackStateChanged` → translate `PlaybackState` (position, speed, actions bitmask) to an equivalent `PlaybackState.Builder` on the proxy session. Map custom actions if possible.
- `onQueueChanged` / `onQueueTitleChanged` → mirror the queue so Android Auto can display an "Up Next" list.
- `onSessionDestroyed` → signal `SessionRegistry` to remove this session.

### 8. `CommandDispatcher`

Receives `MediaSession.Callback` calls on the proxy session (triggered by Android Auto user actions) and re-issues them on the real player via its `MediaController.TransportControls`.

| AA Action | TransportControls call |
|---|---|
| `onPlay` | `play()` |
| `onPause` | `pause()` |
| `onSkipToNext` | `skipToNext()` |
| `onSkipToPrevious` | `skipToPrevious()` |
| `onSeekTo(pos)` | `seekTo(pos)` |
| `onSkipToQueueItem(id)` | `skipToQueueItem(id)` |
| `onPlayFromSearch(query)` | `playFromSearch(query, extras)` |
| `onStop` | `stop()` |
| `onSetRating(rating)` | `setRating(rating)` |
| Custom action | `sendCustomAction(action, args)` |

---

## Permissions

| Permission | Why needed |
|---|---|
| `android.permission.MEDIA_CONTENT_CONTROL` | Read other apps' `MediaSession`s via `MediaSessionManager`. Granted through the Notification Listener Service path (user enables in Settings → Notification access). |
| `android.permission.FOREGROUND_SERVICE` | Keep the bridge service alive. |
| `android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Required for media-type foreground services on API 34+. |
| `android.permission.INTERNET` | Fetch album art from remote URIs. |
| `android.permission.POST_NOTIFICATIONS` | Show a persistent notification (required to run as a foreground service on API 33+). |

Because `MEDIA_CONTENT_CONTROL` is a privileged permission not granted to normal apps, the app also declares a `NotificationListenerService` (with no actual notification handling). Enabling this service in system settings implicitly grants `getActiveSessions()` access.

---

## Manifest Declarations

```xml
<!-- Bridge entry point for Android Auto -->
<service
    android:name=".BridgeMediaBrowserService"
    android:exported="true"
    android:foregroundServiceType="mediaPlayback">
    <intent-filter>
        <action android:name="android.media.browse.MediaBrowserService" />
    </intent-filter>
    <!-- Required for Android Auto discovery -->
    <meta-data
        android:name="android.media.browse.MediaBrowserService"
        android:value="true" />
</service>

<!-- Required for MediaSessionManager.getActiveSessions() -->
<service
    android:name=".PermissionShimNotificationListenerService"
    android:exported="true"
    android:permission="android.permission.BIND_NOTIFICATION_LISTENER_SERVICE">
    <intent-filter>
        <action android:name="android.service.notification.NotificationListenerService" />
    </intent-filter>
</service>

<!-- automotive_app_desc.xml required for Android Auto -->
<meta-data
    android:name="com.google.android.gms.car.application"
    android:resource="@xml/automotive_app_desc" />
```

`automotive_app_desc.xml`:
```xml
<automotiveApp>
    <uses name="media" />
</automotiveApp>
```

---

## Data Flow: Session Appears

```
MediaSessionManager callback
        │
        ▼
SessionScanner.onActiveSessionsChanged()
        │  delegates to BridgeFilter.shouldBridge()
        │  (AUTO: no AA service found → eligible)
        │  (MANUAL: package in allowlist → eligible)
        ▼
SessionRegistry.add(controller)
        │
        ├──► creates BridgedSession
        │         • wraps MediaController for real player
        │         • creates proxy MediaSession
        │
        ├──► MetadataMirror.attach(controller, proxySession)
        │         • copies current metadata immediately
        │         • registers MediaController.Callback
        │
        ├──► CommandDispatcher.attach(proxySession, controller)
        │         • registers MediaSession.Callback on proxy
        │
        └──► BridgeMediaBrowserService.onSessionAdded(bridgedSession)
                  • activates proxy MediaSession
                  • notifies content change to Android Auto
```

## Data Flow: Android Auto Sends "Skip Next"

```
Android Auto
        │ MediaController.TransportControls.skipToNext()
        ▼
BridgeMediaBrowserService (proxy MediaSession callback)
        │
        ▼
CommandDispatcher.onSkipToNext()
        │
        ▼
realController.getTransportControls().skipToNext()
        │
        ▼
Target media player advances track
        │
        ▼ (MediaController.Callback fires)
MetadataMirror.onMetadataChanged()
        │
        ▼
proxy MediaSession.setMetadata(newMetadata)
        │
        ▼
Android Auto updates Now Playing screen
```

---

## Module / Package Structure

```
com.example.autobridge/
├── service/
│   ├── BridgeMediaBrowserService.kt   # MediaBrowserService + foreground service
│   └── PermissionShimNotificationListenerService.kt
├── config/
│   ├── BridgeConfig.kt                # BridgeMode enum + config data class
│   └── BridgeConfigRepository.kt      # DataStore persistence, exposes Flow<BridgeConfig>
├── scanner/
│   ├── SessionScanner.kt              # MediaSessionManager watcher
│   └── BridgeFilter.kt                # shouldBridge() policy (AUTO vs MANUAL)
├── registry/
│   ├── SessionRegistry.kt             # lifecycle coordinator
│   └── BridgedSession.kt              # data holder
├── mirror/
│   └── MetadataMirror.kt              # MediaController.Callback → proxy session
├── dispatch/
│   └── CommandDispatcher.kt           # proxy MediaSession.Callback → real player
├── art/
│   └── AlbumArtLoader.kt              # bitmap fetch + scale
└── ui/
    └── MainActivity.kt                # setup screen: notification access prompt,
                                       # mode toggle, allowlist editor, active sessions list
```

---

## UI (Setup / Status Screen)

A minimal `MainActivity` handles first-run setup and ongoing status:

- **Notification Access card** — detects whether the `NotificationListenerService` is enabled; if not, shows a button to open system settings.
- **Bridge mode toggle** — switches between **Auto** and **Manual** mode. Persists immediately to `BridgeConfigRepository`; `SessionScanner` re-evaluates all active sessions in response.
- **Manual allowlist editor** — visible only in Manual mode. Shows all installed apps (with media session capability surfaced first) and lets the user check/uncheck which ones to bridge. Checked packages are stored in `BridgeConfig.manualAllowlist`.
- **Active Sessions list** — live `RecyclerView` of currently bridged sessions (app name, track title, playback state) to confirm the bridge is working.
- **Persistent notification** — the foreground service notification shows the currently bridged app name and play/pause controls for quick access outside of Android Auto.

---

## Key Design Decisions

| Decision | Rationale |
|---|---|
| One proxy `MediaSession` exposed as the "active" session | Android Auto expects a single active session per `MediaBrowserService`. Multiple bridged players are handled by surfacing the most recently active one and providing a browse tree to switch between them. |
| `NotificationListenerService` shim for permissions | The only non-root path to `MEDIA_CONTENT_CONTROL` on stock Android. No actual notifications are intercepted. |
| Auto/Manual bridge mode | Auto mode requires no user configuration and handles most cases; Manual mode lets the user work around any auto-detection failures (false positives or false negatives) by explicitly controlling which apps are bridged. |
| Runtime AA-support detection via `PackageManager` (Auto mode) | Avoids maintaining a static denylist; automatically correct for any app that gains AA support in a future update. |
| `BridgeFilter` as a separate stateless object | Isolates policy from mechanics; swapping or extending eligibility logic (e.g. adding a per-app override layer) does not touch `SessionScanner`. |
| Bitmap scaling in `AlbumArtLoader` | Android Auto rejects oversized bitmaps; scaling on the bridge side prevents crashes in the AA client. |
| Per-session `MetadataMirror` + `CommandDispatcher` | Clean separation allows independent teardown when a session disappears without affecting other bridged sessions. |

---

## Limitations & Future Work

- **Search / voice commands** — `playFromSearch` is forwarded, but apps that don't implement it will silently ignore it.
- **Content browsing** — full browse tree delegation (proxying the real app's `MediaBrowserService`) is out of scope for v1; the tree exposes only a "Now Playing" root.
- **Multiple simultaneous sessions** — v1 surfaces the most-recently-active session. A future version could let the user pin a preferred app or switch from within the AA UI via the browse tree.
- **Gapless / position sync** — seek position is mirrored from `PlaybackState` but sub-second drift is possible due to callback latency.
- **Root / privileged install** — on rooted devices or custom ROMs, `MEDIA_CONTENT_CONTROL` can be granted directly, eliminating the `NotificationListenerService` workaround.
