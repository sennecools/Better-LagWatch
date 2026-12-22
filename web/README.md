# Better LagWatch web viewer

One React app, used in two places:

- **In the mod:** the built files ship inside the jar and the server's own web UI serves them, by default on `http://127.0.0.1:8790`.
- **On Vercel (optional):** a public viewer plus a small API that stores uploaded reports, so you can share a report as `https://<your-viewer>/r/<id>`.

## Local build and sync

```sh
npm ci
npm run dev        # dev server, without /api
npm run typecheck
npm run build      # writes dist/
npm run sync       # copies dist/ into ../src/main/resources/web/
```

Run `build` before `sync`, then rebuild the mod so the jar contains the new files. `sync` replaces the bundled `assets` folder.

To run the API locally, use `vercel dev` in a linked project.

## Deploy to Vercel

Run everything from this `web/` directory. You need Vercel CLI 50.20.0 or newer.

```sh
vercel link
vercel blob create-store lagwatch-reports --access private --yes
vercel env add UPLOAD_TOKEN production
vercel --prod
```

1. The Blob store must be **private**. Creating it from the linked project also connects it to that project.
2. `UPLOAD_TOKEN` is a secret you choose, for example the output of `openssl rand -hex 32`. **Without it, anyone can upload to your store.**
3. Redeploy with `vercel --prod` after changing an environment variable.

| Variable | Set by | Purpose |
| --- | --- | --- |
| `BLOB_STORE_ID` | Vercel, when the store is connected | Finds the store; Vercel handles authentication |
| `BLOB_READ_WRITE_TOKEN` | You, only if you prefer a token | Alternative way to authenticate |
| `UPLOAD_TOKEN` | You | Secret required for uploads |

Without a connected store the API answers `503`; the viewer itself still works.

## Connect the Minecraft server

Set these keys under `webUi` in `config/betterlagwatch.json`:

```json
{
  "webUi": {
    "publicViewerUrl": "https://lagwatch.example.com",
    "uploadUrl": "https://lagwatch.example.com/api/reports",
    "uploadToken": "the same value as UPLOAD_TOKEN"
  }
}
```

| Key | Meaning |
| --- | --- |
| `publicViewerUrl` | Base URL of the viewer. Shared links become `<publicViewerUrl>/r/<id>` |
| `uploadUrl` | Full upload endpoint, including `/api/reports` |
| `uploadToken` | Sent as `Authorization: Bearer <token>`. Leave it empty only if `UPLOAD_TOKEN` is not set |

All three are optional and empty by default. Leave `publicViewerUrl` and `uploadUrl` empty to keep reports on your server and use local links.

Use the production domain. Vercel protects preview deployments with a login by default, which blocks uploads and shared links.

## Opening a report

| Link | Works on | Loads |
| --- | --- | --- |
| `/r/<id>` | Vercel | An uploaded report |
| `/?url=<encoded report URL>` | Vercel | Report JSON from another host |

For `?url=`, your browser fetches the file directly, so the other host must use HTTPS and allow cross-origin requests (CORS). URL-encode the address. The mod's built-in web UI blocks requests to other hosts, so `?url=` does not work there.

## Privacy

A report can contain the server name, player and team names, dimensions, coordinates and teleport commands.

- **Anyone with a `/r/<id>` link can read that report.** The id is random and cannot be guessed in practice, but there is no login. Share links accordingly.
- The Blob files are private and can only be read through the API.
- **Reports are kept until you delete them.** Browsers may also cache one for up to 5 minutes.
- Search engines are asked not to index `/r/` pages.
- With `?url=`, the other host sees the visitor's IP address.

Delete one report, or let it expire:

```sh
vercel blob delete reports/<id>.json.gz
vercel blob set-ttl reports/<id>.json.gz --ttl-days 30
```

## API

### `POST /api/reports`

The body is one gzipped report with `Content-Type: application/octet-stream`. Do not send `Content-Encoding`.

```sh
gzip -c report.json | curl --data-binary @- \
  -H 'Content-Type: application/octet-stream' \
  -H "Authorization: Bearer $UPLOAD_TOKEN" \
  https://lagwatch.example.com/api/reports
```

Returns `201` with `{"id":"<uuid>"}`. Limits: 4 MiB compressed, 32 MiB decompressed.

### `GET /api/reports?id=<uuid>`

Returns the report as JSON. No token is needed.

### Errors

Errors are returned as `{"error":"<message>"}`.

| Status | Meaning |
| --- | --- |
| `400` | Invalid id, gzip or JSON |
| `401` | Missing or wrong upload token |
| `404` | No report with this id |
| `413` | Report too large |
| `415` | Wrong content type |
| `422` | Valid JSON, but not a Better LagWatch report |
| `502` | Blob storage failed; see the Vercel function logs |
| `503` | No Blob store connected |
