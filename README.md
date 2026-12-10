# WaveTV

Open-source IPTV player built for **Android TV** and **Android** devices using Jetpack Compose, Media3 ExoPlayer, and FFmpeg software audio decoding.

> **Disclaimer:** WaveTV is a media player only. It does **not** host, bundle, distribute, or provide any live streams, channels, accounts, or copyrighted media. You must supply your own IPTV provider credentials (Xtream Codes host/username/password or custom M3U/M3U8 playlist & XMLTV EPG).

---

## Features

- **TV-First Jetpack Compose UI**: D-pad friendly navigation across Home, Live TV Guide, Sports Hub, DVR & Recordings, and Settings.
- **Media3 ExoPlayer + FFmpeg Decoder**: Built on Media3 ExoPlayer `1.5.1` with Jellyfin's FFmpeg extension for software AC3 / EAC3 / DTS / MP2 audio fallback, plus automatic stall/error recovery.
- **Live Timeshift Buffer**: Pause and rewind live MPEG-TS streams cleanly while watching.
- **Sports Hub**: Live scores and multi-feed channel matching across NBA, NFL, Formula 1, UFC & Boxing PPV, Golf Majors, Premier League, Champions League, LaLiga, Serie A, Bundesliga, MLS, International, Tennis, and MLB.
- **Curated Playlist Option (`playlists/curated.m3u`)**: Includes a credential-free curated M3U template with **517 channels across 14 groups** (`US Locals`, `US Sports`, `UK & International Sports`, `US News`, `US Entertainment`, `US Movies`, `US Kids`, `NFL Sunday Ticket`, `NBA League Pass`, `MLB.tv`, `NHL Center Ice`, `College Football`, `College Basketball`, `Live PPV & Events`). URLs use placeholder host and credential tokens until you enter your own Xtream server host, username, and password in **Settings -> Curated Stream Login** (or on first setup).
- **Custom Playlists & EPG**: Add any custom Xtream Codes login (`http(s)://host:port` + username + password) or custom M3U/M3U8 playlist and XMLTV EPG URL directly in Settings or via phone browser using the built-in LAN Setup Server (`port 8787`).
- **DVR Support**: Optional integration with a self-hosted LAN DVR server or Google Drive recording workflow.
- **In-App GitHub Releases OTA Updates**: Checks [`ota/latest.json`](ota/latest.json) for newer signed APKs published on GitHub Releases and verifies SHA-256 checksums before installation.

---

## Installation (APK)

1. Download the latest `WaveTV-v*.apk` from [GitHub Releases](https://github.com/Mrnapoleon/wavetv/releases).
2. Sideload onto your Android TV (`minSdk 25` / Android 7.1+) via `adb install -r WaveTV-v1.20.13.apk` or a TV file manager/downloader.
3. Open **Settings** on first launch and either:
   - Enter your own Xtream **Server Host**, **Username**, and **Password** for the curated channel lineup, **or**
   - Add your own **Custom M3U Playlist** and **XMLTV EPG** URLs (or scan/visit the Phone LAN Setup page on `http://<tv-ip>:8787`).

---

## Building from Source

Requires Android SDK (`compileSdk = 35`, Java 17). Set `sdk.dir` in `local.properties`:

```properties
sdk.dir=/path/to/android-sdk
```

Run unit tests:

```bash
./gradlew testDebugUnitTest
```

Build a signed release APK:

```bash
./gradlew assembleRelease \
  -PwavetvKeystorePath=/path/to/release.jks \
  -PwavetvKeystorePassword=your-store-password
```

Optional Gradle / `local.properties` / environment build overrides:
- `wavetvLocalMarket` (default `ALL`; optional `SAN_DIEGO` or `BAY_AREA` local-affiliate preference)
- `wavetvOtaManifestUrl` (default `https://raw.githubusercontent.com/Mrnapoleon/wavetv/main/ota/latest.json`)
- `wavetvOtaTrack` (default `public`)
- `wavetvStreamHost`, `wavetvStreamUsername`, `wavetvStreamPassword` (optional private build defaults; blank in public releases)
- `wavetvLocalDvrUrl`, `wavetvLocalDvrToken` (optional private DVR preset; blank in public releases)
- `wavetvDriveTvClientId`, `wavetvDriveTvClientSecret` (optional OAuth client ID; blank in public releases)

---

## License

Licensed under the [MIT License](LICENSE).
