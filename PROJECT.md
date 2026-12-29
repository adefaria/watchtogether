# WatchTogether

A lightweight, open-source **Android TV / Fire TV** app and companion room server for synchronized watching ("Watch Together") across **Plex** and **Jellyfin** media servers—built around **one-click permanent rooms** with no room codes, no local database syncing, and no bloated media-center setup.

---

## Problem Statement

* **Plex** removed/deprecated Watch Together from its TV apps, and its clients are closed-source.
* **Jellyfin**'s official Android TV app lacks native SyncPlay support, and alternatives like Kodi + Kofin or JellyWatchParty are either kludgy to set up on Fire TVs, sync tens of thousands of items locally, or tear down rooms as soon as participants disconnect.
* **WatchTogether** solves one job cleanly: let two or more TVs (local or remote) click into a **permanent named room** and watch movies or shows from **Plex** or **Jellyfin** in tight sync.

---

## Core Design Goals

1. **Permanent Rooms (Zero Room Codes)**
   * Rooms are persistent server-side entities (e.g., `Andrew & Silvia`).
   * Closing the app, switching to YouTube, or putting a TV to sleep never destroys the room.
   * Opening WatchTogether puts you one click away from joining the room.
2. **Backend-Agnostic (`Plex` and `Jellyfin`)**
   * Shared `MediaBackend` interface supporting both **Plex** and **Jellyfin** HTTP APIs.
   * Live library browsing, search, and poster artwork queried on demand—never syncing 40k-item metadata databases onto storage-constrained Fire TV Sticks.
3. **TV-First, Remote-Friendly UX**
   * Designed for D-pad navigation on **Google TV / Android TV** and **Amazon Fire TV / Fire Stick** (`armeabi-v7a` & `arm64-v8a` compatible).
   * Standalone APK that does not try to replace the device launcher.
4. **Reliable Playback & Sync**
   * Built on **Android Media3 / ExoPlayer** for native hardware decoding and subtitle support (Direct Play first, with HLS/transcode fallback).
   * Low-latency WebSocket sync for `LOAD`, `PLAY`, `PAUSE`, `SEEK`, `BUFFERING`, and periodic drift correction.

---

## High-Level Architecture

```
+-----------------------+          WSS (Sync State)          +-----------------------+
|   TV 1 (Android TV)   | <--------------------------------> |   WatchTogether       |
|   WatchTogether APK   |                                    |   Room Server         |
+-----------------------+          WSS (Sync State)          |   (Docker / Node/Go)  |
|   TV 2 (Fire TV)      | <--------------------------------> +-----------------------+
|   WatchTogether APK   |                                    (Stores permanent rooms,
+-----------------------+                                     playback state, drift)
         |     ^
         v     |  HTTPS (Libraries, Posters, Media Streams)
+-----------------------+
|  Plex  OR  Jellyfin   |
|  Media Server         |
+-----------------------+
```

### 1. Room Server (`/server`)
* Lightweight containerized service (self-hosted via Docker behind HTTPS/WSS).
* Persists named rooms (SQLite or JSON store) so rooms survive disconnects and restarts.
* Broadcasts room state:
  * `backend`: `"plex"` | `"jellyfin"`
  * `itemId`: media identifier
  * `title`: display title
  * `isPlaying`: boolean
  * `positionMs`: playback position
  * `updatedAt`: server timestamp (for drift calculation)
  * `participants`: connected clients & buffering status

### 2. Android TV / Fire TV Client (`/app`)
* **Screens:**
  1. **Room Picker / Home:** List of permanent rooms (1-click **Join**), plus **Settings** (server URL, Plex/Jellyfin backend toggle, sign-in/token).
  2. **Library Browser:** Clean poster grid for Movies / TV Shows, Recently Added, and Search—queried live from Plex or Jellyfin.
  3. **Synced Player (Media3/ExoPlayer):** Fullscreen playback with subtle overlay for sync status (e.g., *Waiting for Silvia...*, *In sync*) and shared play/pause/seek controls.

---

## Milestones

- [x] **Phase 1 — Room Server MVP:** WebSocket + REST server with persistent named rooms, play/pause/seek broadcast, and Docker Compose (`compose.yaml`) setup.
- [x] **Phase 2 — Media Backends:** Implement `MediaBackend` for **Plex** (library browse, search, stream URL) and **Jellyfin** (auth, libraries, stream URL).
- [x] **Phase 3 — Android TV / Fire TV App:** Room screen, poster grid browser, and Media3/ExoPlayer integration with drift correction.
- [ ] **Phase 4 — Field Test & Open Source:** Test across LAN + remote Fire TV, polish UX, add README + MIT license, and publish to GitHub.
