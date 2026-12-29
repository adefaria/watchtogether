# Watch Together

A lightweight, open-source **Android TV / Amazon Fire TV** app and companion room server for synchronized watching across **Plex** and **Jellyfin**—built around **one-click permanent rooms** with zero room codes, zero local database syncing, and a clean TV-remote-first UI.

## Why Watch Together?

- **Plex** deprecated/removed Watch Together from its TV clients.
- **Jellyfin**'s official Android TV app lacks native SyncPlay, and alternatives like Kodi + Kofin or JellyWatchParty can be clunky on Fire TVs, sync huge metadata databases onto limited TV storage, or tear down rooms whenever someone disconnects.
- **Watch Together** solves one job cleanly: open the app on two or more TVs (on the same LAN or remotely), click **Join** on a permanent room, pick a movie or episode, and watch in sync.

## Features

- **Permanent Rooms:** Rooms live on your tiny self-hosted server (e.g., *Movie Night* or *Living Room & Away*). Leaving the app or putting a TV to sleep never destroys the room.
- **Works with Both Plex & Jellyfin:**
  - **Plex:** Built-in 4-character `plex.tv/link` PIN sign-in (**Get Plex Token**) and automatic local/remote `plex.direct` server discovery (**Find Plex Server**)—no typing long tokens or `plex.direct` URLs on a TV remote.
  - **Jellyfin:** Sign in with username/password or paste a Jellyfin API key.
- **Zero Local Database Syncing:** Queries libraries, artwork, and search live on demand—lightweight enough for storage-constrained Fire TV Sticks.
- **Customizable Categories & Libraries:** Toggle and reorder virtual categories (**Next Up**, **Continue Watching**, **New Movies**, **New Shows**, **Playlists**, **Watchlist**) and your server's libraries in Settings. Hidden categories remain accessible under **More ▾**.
- **Details Screen & Synced Playback:** Selecting an item opens its details page (poster, runtime, overview, and **▶ Play**). Built on **Android Media3 / ExoPlayer** with Direct Play first, automatic HLS transcode fallback, and WebSocket drift correction.
- **TV-First D-Pad UI:** High-contrast focus states across all screens, auto-focus on your last-used room's **Join** button, and modal text editing so the on-screen keyboard never traps your remote.

## Screenshots

| Home / Room Picker | Library Browser (Next Up) | Show Details |
| :---: | :---: | :---: |
| ![Room Picker](screenshots/watchtogether_rooms.png) | ![Library Browser](screenshots/watchtogether_browser.png) | ![Show Details](screenshots/watchtogether_details.png) |

---

## Architecture

```text
+-----------------------+       HTTPS / WSS (Sync State)      +-----------------------+
|   TV 1 (Android TV)   | <---------------------------------> |   Watch Together      |
|   Watch Together APK  |                                     |   Room Server         |
+-----------------------+       HTTPS / WSS (Sync State)      |   (Docker / Node.js)  |
|   TV 2 (Fire TV)      | <---------------------------------> +-----------------------+
|   Watch Together APK  |                                     (Stores permanent rooms,
+-----------------------+                                      playback state, drift)
         |     ^
         v     |  HTTPS (Libraries, Posters, Media Streams)
+-----------------------+
|  Plex  OR  Jellyfin   |
|  Media Server         |
+-----------------------+
```

- `server/` — Node.js + Express + WebSocket (`ws`) room server with atomic JSON persistence.
- `compose.yaml` — Docker Compose deployment for the room server (port `8090`).
- `app/` — Kotlin + Jetpack Compose + Media3/ExoPlayer Android TV / Fire TV app (`armeabi-v7a` & `arm64-v8a`).

---

## 1. Run the Room Server

The room server does **not** proxy or transcode video—it only relays small JSON room/sync messages, so it uses minimal CPU and bandwidth.

### Using Docker Compose (Recommended)

```bash
docker compose up -d --build
```

Default `compose.yaml` configuration:
- Port: `8090:8090`
- Volume: `./server/data:/data`
- Environment variables:
  - `PORT=8090`
  - `DATA_FILE=/data/rooms.json`
  - `SEED_ROOMS=WatchTogether` (comma-separated initial room names created on first boot)

### Using Node.js (20+)

```bash
cd server
npm install
SEED_ROOMS="Movie Night" npm start
```

Run server tests:

```bash
cd server
npm test
```

### Remote Access (HTTPS + WebSockets)

If one or more TVs are at a remote location, put your room server behind an HTTPS reverse proxy (Nginx, Caddy, Traefik, Cloudflare Tunnel, or Synology DSM Reverse Proxy) and forward WebSocket upgrade headers (`Upgrade` and `Connection: upgrade`) for `/ws`:

- **Nginx example:**
  ```nginx
  location / {
      proxy_pass http://127.0.0.1:8090;
      proxy_http_version 1.1;
      proxy_set_header Upgrade $http_upgrade;
      proxy_set_header Connection "upgrade";
      proxy_set_header Host $host;
      proxy_read_timeout 86400s;
      proxy_send_timeout 86400s;
  }
  ```
- **Synology DSM Reverse Proxy:** Edit your rule → **Custom Header** tab → **Create** → **WebSocket** → **Save**.

The app automatically converts `https://...` Room Server URLs to `wss://.../ws`.

---

## 2. Install the Android TV / Fire TV App

### Option A: Sideload via Fire TV **Downloader** (No PC Needed on the TV)

1. Host `app-debug.apk` (or a release APK) on any web server (e.g., `https://example.com/watchtogether.apk`).
2. On the Fire TV:
   - Go to **Settings → My Fire TV → About** and click your device name 7 times if **Developer Options** is not visible yet.
   - Go to **Settings → My Fire TV → Developer Options → Install unknown apps** and turn it **ON** for **Downloader**.
3. Install the free **Downloader** app from the Amazon Appstore.
4. Open **Downloader**, enter your APK URL, download it, and select **Install**.

### Option B: Install via ADB

```bash
adb connect <TV_IP>:5555
adb install -r app/app/build/outputs/apk/debug/app-debug.apk
```

### Building from Source

Requires JDK 17 and Android SDK (API 34):

```bash
cd app
./gradlew testDebugUnitTest assembleDebug
```

The APK is generated at `app/app/build/outputs/apk/debug/app-debug.apk`.

---

## 3. Configure & Watch

1. Open **Watch Together** on each TV and select **Settings**.
2. Set **Room Server URL** (e.g. `http://192.168.1.100:8090` on LAN, or `https://rooms.example.com` remotely) and **TV / Participant Name** (e.g. `Living Room TV`).
3. Choose your **Media Backend**:
   - **Plex:** Click **Get Plex Token**, enter the 4-character code at [https://plex.tv/link](https://plex.tv/link), and the app will automatically retrieve your token and discover your reachable Plex server. *(Note: if your Plex server has Secure Connections enabled, make sure Remote Access / port 32400 is reachable for remote TVs, or use **Find Plex Server** after moving networks.)*
   - **Jellyfin:** Enter your **Jellyfin Server URL** and either paste an API key or sign in with your username and password.
4. *(Optional)* Click **+ New Room** in Settings to create a permanent room, and toggle/reorder which **Categories & Libraries** appear in the browser.
5. Click **Test** to verify both connections, click **Save**, then **Back**.
6. Select **Join →** on your room, browse **Next Up** (or any library), pick a movie or episode, and press **▶ Play** to watch together in sync.

---

## License

See [LICENSE](LICENSE).
