# Browser compatibility patch for the existing Baam Go server

Base: `frank-vpl/Baam` at `c822fee1fcf644c160c35f34dd03b38f15986bcc`.

From a clean checkout of that repository:

```bash
git apply --check /path/to/baam-web/compat/baam-browser.patch
git apply /path/to/baam-web/compat/baam-browser.patch
cd server
go test ./...
```

Rebuild/redeploy the Go binary with your existing release workflow and restart it. For same-origin hosting with the supplied Nginx config, leave `WEB_ORIGINS` unset. For cross-origin hosting, add the exact web origin to your existing backend environment file:

```dotenv
WEB_ORIGINS="https://web.example.com"
```

Multiple trusted frontends can be comma-separated. The patch rejects wildcard origins and does not enable cookie credentials. An Origin-free native Android request still follows the existing authentication path.

Browsers connect with protocols `['baam', 'baam-auth.' + token]`. The compatibility layer accepts this only on a real WebSocket upgrade to `/v1/socket`; ordinary REST requests still require `Authorization: Bearer`. The negotiated response contains only `baam`, and the URL never contains the bearer token. Existing native bearer-header WebSockets remain supported. Avoid logging sensitive HTTP authorization and WebSocket protocol request headers in your reverse proxy.

Included Go tests check exact origin matching, denied origins, authorized REST access, exclusion of subprotocol authentication from REST, browser socket authentication, the non-secret negotiated protocol and denied cross-origin sockets.
