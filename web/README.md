# Baam Messenger — React PWA

A Persian-first, bilingual React / TypeScript client for [frank-vpl/Baam](https://github.com/frank-vpl/Baam), using its original forest/mint identity and a responsive liquid-glass interface. The installed app's name is **Baam Messenger** on every language setting.

Start with **[INSTALL.fa.md](INSTALL.fa.md)** for the Persian installation guide.

## Run and build

Use Node.js 22.12+ or 24 LTS and npm.

```bash
npm ci
npm run dev
```

The Vite development server does not register a service worker. For a production build:

```bash
npm run build
npm test
npm run preview
```

Deploy **the contents of `dist/` at the origin root**, over HTTPS. Paths in the manifest and service worker deliberately assume `/`. `dist/` is included in this archive for immediate deployment, but always rebuild after changing source or `.env`.

## Included

- React 19, TypeScript, Vite, Lucide icons; locally hosted Vazirmatn fonts and original brand assets with their licenses.
- Persian RTL and English LTR, light/dark/system appearance, safe-area-aware mobile navigation, responsive conversation details, keyboard and reduced-motion support.
- Server-address sign-in and registration against the real Baam API; opt-in persistent sign-in. Passwords are never persisted.
- Direct chats, groups and channels; creation, contacts, public search/explore and invitations.
- History pagination, drafts, replies, forwarding, editing, scoped deletion confirmations, reactions, polls, message/chat pins, read receipts and typing.
- Attachment previews; uploads only on send; progress and real cancellation; microphone recording with a playback preview; image, video, audio, document and location rendering.
- Stories: text/media creation, audiences, 24-hour expiry, viewing and own-story deletion.
- Profile editing/avatar upload, conversation details/editing, members, invitations, notification muting, reporting, blocking and leaving groups.
- Install manifest, genuine regular/maskable brand icons, Apple Touch icon, offline app shell, explicit update prompt and account-scoped IndexedDB history/drafts/outbox.
- Persisted client UUIDs before sending; reconnection retries preserve the same UUID for the backend's idempotency contract. Offline attachments require reconnecting; text can queue offline.

The initial, clearly labelled **interactive demo** works without a server. It is local to this browser and does not send anything to real people. Connect your Baam server to use a real account. Opening the demo does not create an account or a backend.

## Nginx and server compatibility

`nginx/baam.conf` serves static React files at `/`, proxies `/v1/` and `/healthz` to Go on `127.0.0.1:8080`, and preserves WebSocket upgrades and byte ranges. It includes a separate security-header snippet in locations that define their own cache headers. Use `nginx/baam-http-bootstrap.conf` to obtain the TLS certificate first.

The existing Android server accepts Authorization headers on WebSockets. The browser WebSocket constructor cannot set that header. The browser WebSocket compatibility layer is integrated into the Baam server (0.4.5+); `compat/baam-browser.patch` is kept for older servers for real browser WebSockets. It adds socket-only subprotocol authentication (never a URL token), negotiates only the non-secret `baam` protocol, and adds exact-origin CORS for separately hosted web clients. REST authentication and native Android auth remain compatible. Older servers still support the client's periodic REST refresh fallback.

The patch is based on repository commit `c822fee1fcf644c160c35f34dd03b38f15986bcc`. Run `git apply --check` first on another version; resolve differences before applying. A separate `compat/README.md` documents the integration.

For a web app served on the **same origin** as Go via the supplied Nginx file, `WEB_ORIGINS` is unnecessary. For separate hosting, set `WEB_ORIGINS` on the **Go server** to exact comma-separated web origins, e.g. `https://web.example.com`. Do not add a path, wildcard or token. Point Nginx's `/v1/` upstream to the correct backend if it runs elsewhere.

## PWA and storage behavior

The production build hashes all shell files and generates `dist/sw.js`. Installation precaches the complete shell. The service worker never caches `/v1/`, authenticated requests, media downloads or other origins. Updates wait for a click; drafts are flushed before activation. Opened chats/drafts and the text outbox are saved in IndexedDB under the exact server/account identity. Signing out clears that account's local history/drafts/outbox. Remembered sessions use localStorage only after the person checks the corresponding sign-in option; the default is sessionStorage.

An initial online visit is required. iOS installation is through Safari → Share → Add to Home Screen; Chromium exposes a native prompt when eligible. A native iOS device test has not been performed. HTTPS, a valid certificate and serving from the root are required outside localhost.

Notifications here are explicitly **while the app is open**, using a generic message notice when permission is granted. Closed-app browser Web Push requires a backend Web Push/VAPID integration; Android's FCM device endpoint alone is not that integration. Calls and E2EE are not implemented by the current Baam backend. System-role/retention/storage administration and advanced member-permission/ownership operations remain in the native client; this web build focuses on messaging and social features. Media is fetched on demand with bearer headers into revocable blob URLs; very large audio/video files require memory proportional to file size.

## Validation

`npm run build` runs the TypeScript compiler and production bundler, then generates the versioned service worker. `npm test` checks installation identity/icon dimensions, asset existence, update consent, offline shell navigation, API cache exclusion, URL validation and bearer-auth behavior. Build before running these tests.

See `VALIDATION.md` for the actual results for the supplied archive. The Nginx config must pass `sudo nginx -t` on your server after replacing the domain and installing your certificate. Private-site browser verification was blocked by the automated authentication approval gate, so no browser screenshot or native iOS verification is claimed.

## Files

- `src/` — all React components, styles, API and offline state code.
- `public/` — original brand icons and licensed local fonts.
- `scripts/` — production service-worker generation and template.
- `tests/` — Node-based functional checks.
- `nginx/` — TLS hosting, bootstrap and security configuration.
- `compat/` — the optional Go server patch and its tests.
- `dist/` — deployable production output.

Project code is MIT. Original Baam assets retain the upstream MIT license. Vazirmatn retains its SIL Open Font License, included beside the fonts.
