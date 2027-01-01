<div align="center">

<img src="brand/baam-logo-pack-v1/png/app-icon/rounded/baam-app-icon-rounded-256.png" width="128" alt="Baam logo" />

# Baam Messenger

<img src="brand/baam-logo-pack-v1/png/lockups/baam-lockup-en-primary-512.png" width="320" alt="Baam" />

**An open-source, self-hosted Persian messenger**

[![CI](https://github.com/frank-vpl/Baam/actions/workflows/ci.yml/badge.svg)](https://github.com/frank-vpl/Baam/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/frank-vpl/Baam)](https://github.com/frank-vpl/Baam/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Go](https://img.shields.io/badge/Go-1.27-00ADD8?logo=go&logoColor=white)](server/go.mod)
[![Android](https://img.shields.io/badge/Android-6%2B-3DDC84?logo=android&logoColor=white)](android)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF?logo=kotlin&logoColor=white)](android)

[Persian README](README.fa.md) · [Install](docs/INSTALL.fa.md) · [Features](docs/FEATURES.fa.md) · [API](docs/API.md) · [Architecture](docs/ARCHITECTURE.fa.md)

</div>

---

## What is Baam?

**Baam** is a complete open-source messenger: a fast, lightweight Go server plus an Android app built with Kotlin/Jetpack Compose, featuring a Persian right-to-left interface and the Vazirmatn font. It runs on your own server, so your data stays yours with no dependency on external services. Choose PostgreSQL or MariaDB, and install the offline Linux binary (amd64/arm64) without internet, Git, or Go.

## ✨ Features

- 🎨 **Upload progress with real cancel, upload-on-send only, voice record animation with preview, and seen receipts, pin up to 5 chats per user, admin-set forced-join channel for new registrations, and live chat-list last-message previews, circular stories with auto-advancing image/video/text playback and per-role daily limits, and VPS/FTP/S3 storage for new files, story upload progress with real cancel, and a stable realtime connection that no longer flaps to connecting during uploads/operations (0.4.11) — grey ticks until seen, blue ticks with an eye count and a who-saw-it list in groups/channels, updated live; plus polished interface — date separators above the first message of the day, broadcast-only channel composer hidden for plain members, correct system-bar layout on all sizes, Persian server errors, show/hide password, and message times in the device timezone; plus** — inline form errors, confirm dialogs for every destructive action, double-tap heart like/unlike, swipe-to-reply, date separators, voice waveform player, location/poll/file cards, fullscreen pinch-zoom image viewer, modern iOS-style floating glass tab bar, large titles, grouped cards and iMessage-style bubbles, light/dark/system theme, and fixed dark-theme button contrast
- 💬 **Private chats, groups, and channels** — public or private, public search, join by ID, and invite approval
- 🖼️ **Full media support** — up to 4 images per message, video, voice, music, documents, and location, with captions
- ↩️ Replies, forwarding, editing, delete for me/everyone, pinning, reactions, read ticks, and typing indicators
- 📊 Channel polls, 24-hour stories, Explore with admin approval, reports and moderation
- 👥 Contacts by email/ID, blocking, profiles, and avatars
- 🛡️ **Admin panel** — user management, bans, system roles with granular permissions, colored verification ticks for users/groups/channels
- 🔔 Optional FCM push + live WebSocket and a durable inbox
- 🔐 TLS, Argon2id passwords, revocable sessions, AES-GCM encryption at rest, access-controlled downloads with HTTP Range
- 🗄️ PostgreSQL or MariaDB — your choice
- 📦 Offline Linux installation; Docker, systemd, and Nginx ready

> The current version is **0.4.13**, including the React/PWA web client in [`web/`](web/) (live at https://web.baamapp.org, API https://api.baamapp.org). End-to-end encryption (E2EE) and voice/video calls are not implemented yet; see [Architecture](docs/ARCHITECTURE.fa.md) and [Validation](docs/VALIDATION.md) for the exact scope and limitations.

## 🚀 Quick start

Full online/offline installation, admin creation, and SSL guide: **[docs/INSTALL.fa.md](docs/INSTALL.fa.md)**

Build the server from source:

```bash
cd server
go mod download
go test ./...
cd ..
bash scripts/build-release.sh 0.4.13
```

Build the Android app (JDK 17+, Android SDK 37):

```bash
cd android
./gradlew assembleFossDebug -PSERVER_URL=https://chat.example.com
```

The server address can also be changed inside the app; the FOSS flavor ships without Google services and the GMS flavor includes FCM.

## 📚 Documentation

| Document | Description |
|---|---|
| [Install and setup](docs/INSTALL.fa.md) | Online/offline install, admin, SSL/Nginx |
| [Features](docs/FEATURES.fa.md) | Exact status of every feature |
| [API](docs/API.md) | All endpoints and WebSocket events |
| [Architecture](docs/ARCHITECTURE.fa.md) | Architecture, security, and limitations |
| [Validation](docs/VALIDATION.md) | Build and test results |

## 🤝 Contributing

Issues and pull requests are welcome. For bug reports, include the server/app version and reproduction steps.

## 📄 License

[MIT](LICENSE) — made by [Hossein Pira](https://github.com/frank-vpl)

## 🔐 Building and releasing with GitHub Actions

The release workflow (`.github/workflows/release.yml`) takes `version`/`publish`/`prerelease` inputs and produces two outputs: a **signed universal Android APK** and the **offline Linux backend tarball** (`baam-<version>-offline-linux.tar.gz`), with checksums.

For a stable signature, first run the keystore workflow (`.github/workflows/keystore.yml`), download the one-day artifact, put the four values from `secrets.txt` into **Settings → Secrets and variables → Actions**, then delete the artifact. Without the keystore secrets, releases are signed with an ephemeral CI keystore and the signature changes on the next release.

| Secret | Purpose |
|---|---|
| `KEYSTORE_BASE64` | Release keystore, base64-encoded |
| `KEYSTORE_PASSWORD` | Keystore password |
| `KEY_ALIAS` | Key alias (default `baam`) |
| `KEY_PASSWORD` | Key password |
| `SERVER_URL` | Default in-app server address (e.g. `https://chat.example.com`) |
| `FIREBASE_APP_ID` | Firebase app ID for FCM push |
| `FIREBASE_API_KEY` | Firebase API key |
| `FIREBASE_PROJECT_ID` | Firebase project ID |

If all three Firebase secrets are set, the GMS flavor with FCM is built; otherwise the FOSS flavor without Google services. The server address can also be changed inside the app.
