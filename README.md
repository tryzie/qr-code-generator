# EventDrop

Guests scan a QR code at an event and send the host their photos and videos. No app to install, no account for guests.
Built to be dropped into other projects (events platforms, ticketing, venues) through a REST API, API keys, single sign-on and webhooks.

- **Backend:** Java 21, Undertow, PostgreSQL, `conf.xml` with auto-encryption
- **Portal:** React 18 + TypeScript + Vite + Tailwind (host dashboard, admin console and the guest upload page)
- **Media:** ZXing (QR), OpenHTMLtoPDF (posters), Thumbnailator + ffmpeg (thumbnails, video length)
- **Storage:** local disk always, plus optional copies to the host's Google Drive, OneDrive or Dropbox

## What it does

| For | Features |
|---|---|
| Guests | Scan → upload page. Pick many files or take a photo/video directly. Large videos upload in resumable chunks (a dropped connection carries on where it stopped). See their own uploads, and the shared gallery if the host allows it. |
| Hosts | Events with a QR code (PNG/SVG), printable A4 poster and table cards, embed code. Review/approve uploads, lightbox, bulk actions, ZIP download with a CSV of who sent what. Guest list with blocking. Connect a cloud drive. |
| Admins | Hosts with **access start/end dates**, plans (limits per host), integrating platforms with API keys and webhooks, audit log. |
| The venue | A **live slideshow** link for a TV or projector: approved photos loop, new uploads appear within seconds with a "Just shared" badge, and a QR card invites more guests. Its own unguessable link, no login. |

### Optional smart features (off until the server and the host switch them on)

- **AI tagging (Claude).** Each upload gets search tags ("first dance", "cake", "group photo"), a one-line description and a
  family-friendly check. Uploads flagged as unsuitable are held for review even on auto-publish events. Hosts search and
  filter by tag; guests can filter the gallery by tag. Uses `claude-opus-5-5` at low effort with structured output, sends a
  1024px copy (never the original), and has server-side refusal fallback enabled. Expect roughly 1-2 US cents per photo
  with `claude-opus-5-5` (estimate, not yet measured); `MODEL` in conf.xml can point at a cheaper Claude model.
- **Face search ("Find photos of me").** Guests tick a consent box and take a selfie; they see the gallery photos they
  appear in. Hosts can search by any photo too. Runs locally with OpenCV (YuNet detector + SFace recognizer); nothing is sent
  to a third party. Selfies are processed in memory and never stored.

> **Face prints are biometric data.** Under Kenya's Data Protection Act 2019 (and GDPR) that is sensitive personal data.
> Face search is opt-in per event, requires consent for each search, only searches photos the guest can already see, and
> deletes every face print of an event when the host switches it off (and each print when its photo is deleted). Tell
> guests before the event, for example on the poster, and record the purpose in your privacy notice.

### Everything configurable per event

| Setting | Values |
|---|---|
| Guest identification | `ACTIVE` / `INACTIVE` |
| Details asked | any of `NAME`, `EMAIL`, `PHONE` |
| Verification | `NONE`, `EMAIL_OTP`, `SMS_OTP` |
| Event PIN | optional |
| Moderation | `AUTO_APPROVE` / `MANUAL` |
| Gallery visibility | `HOST_ONLY`, `GUESTS`, `PUBLIC`, plus "open gallery from" date |
| Guest permissions | see uploader names, download originals, delete own uploads, captions |
| Media types | `IMAGE`, `VIDEO` |
| Limits | max file size, max video length, files per guest, bytes per guest, total files, total bytes, max guests |
| Time window | uploads open at / close at |
| Duplicates | reject identical files (SHA-256) |
| Storage | this server only, or a connected cloud drive |
| Slideshow | seconds per photo, show QR, include videos, show captions |
| Smart features | AI tagging (+ hold flagged uploads), face search |

Limits stack: **server (`conf.xml`) ≥ plan ≥ event**. An event can never be looser than its host's plan.
File types are checked from the file's bytes, not its name or the browser's MIME type.

### Host accounts that expire

A host has `account_valid_from` / `account_valid_until` and a status. Outside that window they can't log in, existing
sessions stop working, and their events stop accepting uploads (galleries stay viewable). Set it in **Hosts → Edit**
or through the API.

## Running it

Requirements: Java 21, Maven, Node 20+, PostgreSQL 13+. ffmpeg is optional but recommended (video thumbnails,
video length limits, HEIC thumbnails).

```bash
createdb eventdrop
```

```bash
./build.sh
```

```bash
cd backend && java -jar target/eventdrop.jar conf.xml
```

Open `http://localhost:9010/portal` and log in with the `BOOTSTRAP_ADMIN` from `conf.xml`
(default `admin@eventdrop.local` / `ChangeMe@123` — change it under **Account**).
The database schema is created automatically (versioned migrations in `backend/src/main/resources/db/migration`).

### Development

```bash
cd backend && mvn -q package -DskipTests && java -jar target/eventdrop.jar conf.xml
```

```bash
cd frontend && npm install && npm run dev
```

The Vite dev server (`http://localhost:5173/portal/`) proxies `/api` to the backend.

### conf.xml

Every element with `TYPE="CLEARTEXT"` and a value is encrypted the next time the jar starts and rewritten as
`TYPE="ENCRYPTED"` (AES-256-CBC, key wrapped with RSA-2048, stored in `files_storage/keys/`). Empty `CLEARTEXT`
values are left alone so you can fill them in later. **Back up `files_storage/keys/`** — without it the encrypted values
and stored cloud-drive tokens can't be read.

Things you will want to change for production:

| Element | Why |
|---|---|
| `UNDERTOW/PUBLIC_URL` | The address encoded in QR codes, e.g. `https://photos.example.com` |
| `SECURITY/JWT_SECRET` | Long random string |
| `UNDERTOW/TRUST_PROXY_HEADERS` | `YES` behind nginx/a load balancer |
| `UNDERTOW/CORS_ALLOWED_ORIGINS` | Origins of platforms calling the API from browsers |
| `MESSAGING/EMAIL MODE="SMTP"` | Real OTP emails (default `LOG` prints codes to the console) |
| `MESSAGING/SMS MODE="HTTP"` | Any HTTP SMS gateway; `BODY_TEMPLATE` gets `{phone}` and `{message}` |
| `STORAGE/GOOGLE_DRIVE` etc. | `ENABLED="YES"` + OAuth client id/secret |
| `LIMITS/*` | Server-wide ceilings |
| `AI_TAGGING` | `ENABLED="YES"` + `API_KEY` (or `ANTHROPIC_API_KEY` in the environment). `MAX_PER_MINUTE` caps API calls |
| `FACE_SEARCH` | `ENABLED="YES"` after running `backend/scripts/download-face-models.sh` (≈39 MB, checksummed) |

Behind nginx, allow large bodies for chunk uploads (`client_max_body_size 40m;`) and keep the default chunk size (5 MB).

### Cloud drives

Register an OAuth app with each provider using the redirect URI
`{PUBLIC_URL}/api/rest/v1/storage/oauth/{GOOGLE_DRIVE|ONEDRIVE|DROPBOX}/callback`:

- **Google Drive:** Google Cloud console → OAuth client (Web), enable the Drive API. Scope `drive.file` (only files EventDrop creates).
- **OneDrive:** Azure portal → App registrations → Web platform. Permissions `Files.ReadWrite`, `offline_access`, `User.Read`.
- **Dropbox:** dropbox.com/developers → App folder access, scopes `files.content.write`, `files.content.read`, `account_info.read`.

Files land in `EventDrop/<Event name (CODE)>/`. Copies are made by a background worker with retries; the dashboard shows
the sync status of every file. **iCloud Drive is not supported:** Apple has no API that lets a server write into a
user's iCloud Drive. iPhone users can connect any of the three above, or use **Download all**.

### Smart features setup

```bash
backend/scripts/download-face-models.sh
```

Then in `conf.xml` set `<FACE_SEARCH ENABLED="YES" .../>` and/or `<AI_TAGGING ENABLED="YES">` with an Anthropic API key
in `<API_KEY TYPE="CLEARTEXT">` (encrypted on the next start like every other secret). Restart; hosts then see the
switches under **Event → Settings → Smart features**. `PROVIDER="MOCK"` labels everything with fixed tags without
calling the API, for testing.

## Integrating with another platform

For Java projects, use the client library in [`client/`](client/README.md) instead of raw HTTP.

1. Admin → **Integrations → Add platform** (gives a webhook signing secret) → **Create key** (gives an API key).
2. Call the API with header `X-API-Key: edk_...`. A platform only sees the hosts and events it created.

```bash
# create a host for one of your organisers, valid for 30 days on the PRO plan
curl -X POST $BASE/api/rest/v1/users -H "X-API-Key: $KEY" -H 'Content-Type: application/json' -d '{
  "full_name": "Amina Otieno", "email": "amina@example.com", "external_ref": "org-42",
  "plan_code": "PRO", "account_valid_until": "2027-01-31T23:59:00Z"}'
```

```bash
# create an event for them; the response includes links.upload_url and the QR endpoints
curl -X POST $BASE/api/rest/v1/events -H "X-API-Key: $KEY" -H 'Content-Type: application/json' -d '{
  "title": "Nairobi Tech Gala", "host_external_ref": "org-42", "external_ref": "evt-9001",
  "starts_at": "2026-12-12T16:00:00Z",
  "settings": { "moderation_mode": "MANUAL", "gallery_visibility": "GUESTS",
                "guest_identification_status": "ACTIVE", "guest_identification_fields": ["NAME", "PHONE"],
                "guest_verification_method": "SMS_OTP", "max_files_per_guest": 30 } }'
```

```bash
# send the organiser straight into their dashboard (single sign-on link, default 60 min)
curl -X POST $BASE/api/rest/v1/users/{id}/sso -H "X-API-Key: $KEY" -d '{"ttl_minutes": 15, "redirect_path": "/events"}'
```

Embed the upload form anywhere with the event's `links.embed_html` (an iframe of `upload_url?embed=1`), or show the QR
with `GET /api/rest/v1/public/events/{upload_token}/qr?format=svg` (public, no key needed).

### API reference (v1)

All responses are `{"success": true, "data": ...}` or `{"success": false, "error": "...", "code": "..."}`.
Auth: `Authorization: Bearer <jwt>` (dashboard users) or `X-API-Key` (platforms). Times are ISO-8601 UTC.

| Method | Path | Who |
|---|---|---|
| POST | `/auth/login` · GET `/auth/me` · POST `/auth/change-password` | users |
| GET/POST | `/users` · GET/PUT `/users/{id}` · POST `/users/{id}/sso` | admin, API key |
| POST | `/users/{id}/reset-password` | admin |
| GET | `/plans` · POST `/admin/plans` · PUT `/admin/plans/{id}` | any / admin |
| GET/POST | `/admin/tenants` · PUT `/admin/tenants/{id}` · GET/POST `/admin/tenants/{id}/api-keys` · DELETE `/admin/api-keys/{id}` | admin |
| GET | `/tenant/me` | API key |
| GET/POST | `/events` (filters `status`, `q`, `external_ref`, `user_id`) | host, admin, API key |
| GET/PUT/DELETE | `/events/{id}` (PUT accepts a nested `settings` object; DELETE removes the event and its files) | 〃 |
| PUT | `/events/{id}/settings` | 〃 |
| POST | `/events/{id}/status` `{status: DRAFT|ACTIVE|CLOSED|ARCHIVED}` · `/events/{id}/rotate-token` | 〃 |
| GET | `/events/{id}/qr?format=png|svg&size=&color=` · `/events/{id}/poster?layout=a4|cards` · `/events/{id}/stats` | 〃 |
| GET | `/events/{id}/media?moderation_status=&media_type=&sync_status=&guest_uid=&since=&page=&size=` | 〃 |
| POST | `/events/{id}/media/moderate` `{action: APPROVE|REJECT|RESET, media_uids, all_pending}` | 〃 |
| POST | `/events/{id}/media/delete` `{media_uids}` · `/events/{id}/media/download-link` `{moderation_status}` | 〃 |
| GET | `/events/{id}/guests` · POST `/events/{id}/guests/{guestId}/block` `{blocked}` | 〃 |
| POST | `/events/{id}/storage/sync` (copy existing files to the event's drive) | 〃 |
| POST | `/events/{id}/rotate-slideshow-token` · GET `/events/{id}/tags` · POST `/events/{id}/ai/retag` | 〃 |
| POST | `/events/{id}/face-search` (raw image body) | 〃 |
| GET | `/public/slideshow/{slideshow_token}?after_id=` (venue screen feed) | anyone with the link |
| GET | `/public/events/{token}/tags` · POST `/public/events/{token}/face-search?consent=true` (raw image body) | guests |
| GET | `/storage/providers` · `/storage/connections` · POST `/storage/oauth/{provider}/start` · DELETE `/storage/connections/{id}` | users |
| GET/POST | `/webhooks/deliveries` · `/webhooks/deliveries/{id}/retry` | admin, API key |
| — | `/public/events/{token}` + `/join`, `/verify`, `/resend-otp`, `/me`, `/uploads`, `/gallery`, `/my-media`, `/qr` | guests |
| PUT | `/public/uploads/{uid}/chunks/{index}` · POST `/public/uploads/{uid}/complete` | guests |

Media items carry `thumb_url`, `file_url` and `download_url`: signed links (valid 6 h) that work in `<img>`/`<video>`
tags and support HTTP Range (video seeking).

### Webhooks

Events: `event.created`, `event.updated`, `event.status_changed`, `guest.joined`, `media.uploaded`, `media.approved`,
`media.rejected`, `media.deleted`, `media.synced`, `media.tagged`. Failed deliveries retry with exponential back-off.

```json
{ "id": "whd_...", "type": "media.uploaded", "created_at": "2026-12-12T18:04:11Z",
  "data": { "event_id": 12, "external_ref": "evt-9001", "title": "...", "host_external_ref": "org-42",
            "media": { "media_uid": "med_...", "media_type": "IMAGE", "thumb_url": "...", "guest": { ... } } } }
```

Verify `X-EventDrop-Signature: t=<unix>,v1=<hex>` = HMAC-SHA256(secret, `t + "." + rawBody`):

```java
String[] parts = header.split(",");
String t = parts[0].substring(2), v1 = parts[1].substring(3);
Mac mac = Mac.getInstance("HmacSHA256");
mac.init(new SecretKeySpec(secret.getBytes(UTF_8), "HmacSHA256"));
String expected = HexFormat.of().formatHex(mac.doFinal((t + "." + rawBody).getBytes(UTF_8)));
boolean valid = MessageDigest.isEqual(expected.getBytes(UTF_8), v1.getBytes(UTF_8))
        && Math.abs(Instant.now().getEpochSecond() - Long.parseLong(t)) < 300;
```

## Flexicore beans

The code uses `FlexicoreHashMap`, `FlexicoreArrayList` and `TransactionWrapper` from
`ke.co.skyworld.smp.query_manager.beans`. So the project builds anywhere, API-compatible copies live in
`backend/flexicore-shim/` and are compiled by default. To use your real library instead, set its coordinates in
`pom.xml` (`flexicore.groupId/artifactId/version`) and build with `mvn package -P flexicore,!shim`.

## Tests

```bash
cd backend && mvn test
```

```bash
python3 backend/scripts/e2e_test.py --log server.log --media <dir with photo1.jpg photo2.png clip.mp4 long.mp4 fake.jpg>
```

```bash
python3 backend/scripts/e2e_features_test.py --faces <dir with face photos> --media <dir>
```

```bash
cd client && mvn test
```

The end-to-end script runs 56 checks against a live server: OTP join, chunked uploads, every limit, duplicate and
fake-file rejection, moderation, gallery visibility, Range requests, ZIP export, tenant isolation, SSO, webhook
signatures and account expiry. The features script (35 checks) covers AI tags and flag holds, display copies, face
search accuracy, consent and privacy rules, and the slideshow feed.

## Layout

```
backend/
  conf.xml                      configuration (auto-encrypting)
  src/main/java/com/eventdrop/
    Main.java                   Undertow bootstrap
    config/                     AppConfig, ConfXMLHandler, AESUtils
    constants/AppConstants.java enums (mirrored in frontend/src/types/enums.ts)
    db/                         Db (Hikari/JDBC), MigrationRunner
    http/                       Router, Ctx, Auth (JWT + API keys), signed URLs, CORS, portal
    api/                        route registration per area
    services/                   events, guests, uploads, media, storage sync, webhooks, QR, posters
    storage/                    local disk, Google Drive, OneDrive, Dropbox
    messaging/                  email (SMTP) and SMS (HTTP gateway)
    workers/                    cloud sync, webhook delivery, housekeeping
  src/main/resources/db/migration/  V1__init.sql (+ index.txt)
  flexicore-shim/               stand-in Flexicore beans
client/                         Java client library (eventdrop-client)
frontend/
  src/pages/guest/              the page the QR code opens
  src/pages/event/              Share, Uploads, Guests, Settings tabs
  src/pages/admin/              Hosts, Plans, Integrations
  src/pages/show/               the venue slideshow
  src/services/uploader.ts      resumable chunked uploader
docs/skill-update/              collins-java-stack skill with CLEARTEXT instead of PLAIN
```
