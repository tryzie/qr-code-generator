#!/usr/bin/env python3
"""
End-to-end smoke test against a running EventDrop server.

  python3 scripts/e2e_test.py --base http://localhost:9010 --log /path/to/server.log --media /path/to/media-dir

Needs: requests. The media dir must contain photo1.jpg, photo2.png, clip.mp4 (~4s), long.mp4 (~12s), fake.jpg.
EMAIL MODE must be LOG so the OTP can be read from the server log.
"""
import argparse, hashlib, hmac, io, json, os, re, sys, threading, time, zipfile
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, HTTPServer

import requests

ap = argparse.ArgumentParser()
ap.add_argument("--base", default="http://localhost:9010")
ap.add_argument("--log", required=True)
ap.add_argument("--media", required=True)
ap.add_argument("--admin-email", default="admin@eventdrop.local")
ap.add_argument("--admin-password", default="ChangeMe@123")
args = ap.parse_args()
API = args.base + "/api/rest/v1"
RUN = str(int(time.time()))
passed = 0


def check(cond, label, extra=""):
    global passed
    if not cond:
        print(f"FAIL  {label} {extra}")
        sys.exit(1)
    passed += 1
    print(f"ok    {label}")


def call(method, path, token=None, key=None, guest=None, **kw):
    h = kw.pop("headers", {})
    if token: h["Authorization"] = "Bearer " + token
    if key: h["X-API-Key"] = key
    if guest: h["X-Guest-Token"] = guest
    return requests.request(method, API + path, headers=h, timeout=60, **kw)


# ---------------------------------------------------------------- webhook receiver
received = []


class Hook(BaseHTTPRequestHandler):
    def do_POST(self):
        body = self.rfile.read(int(self.headers["Content-Length"]))
        received.append((dict(self.headers), body))
        self.send_response(200); self.end_headers()

    def log_message(self, *a): pass


hook_server = HTTPServer(("127.0.0.1", 0), Hook)
threading.Thread(target=hook_server.serve_forever, daemon=True).start()
HOOK_URL = f"http://127.0.0.1:{hook_server.server_port}/hook"

# ---------------------------------------------------------------- admin
r = call("POST", "/auth/login", json={"email": args.admin_email, "password": "wrong-password"})
check(r.status_code == 401, "wrong password rejected")
r = call("POST", "/auth/login", json={"email": args.admin_email, "password": args.admin_password})
check(r.status_code == 200, "admin login", r.text)
admin = r.json()["data"]["token"]

plans = call("GET", "/plans", admin).json()["data"]
pro = next(p for p in plans if p["code"] == "PRO")
host_email = f"host{RUN}@example.com"
until = (datetime.now(timezone.utc) + timedelta(days=30)).strftime("%Y-%m-%dT%H:%M:%SZ")
r = call("POST", "/users", admin, json={"full_name": "Jane Host", "email": host_email, "password": "HostPass123",
                                       "plan_id": pro["id"], "account_valid_until": until})
check(r.status_code == 201 and r.json()["data"]["account_state"] == "ACTIVE", "admin creates time-limited host", r.text)
host_id = r.json()["data"]["id"]

host = call("POST", "/auth/login", json={"email": host_email, "password": "HostPass123"}).json()["data"]["token"]
check(call("GET", "/admin/stats", host).status_code == 403, "host cannot use admin endpoints")

# ---------------------------------------------------------------- event + settings
r = call("POST", "/events", host, json={
    "title": "Wanjiku & Otieno Wedding", "venue": "Nairobi", "starts_at": "2026-12-12T10:00:00Z",
    "settings": {
        "guest_identification_status": "ACTIVE", "guest_identification_fields": ["NAME", "EMAIL"],
        "guest_verification_method": "EMAIL_OTP", "moderation_mode": "MANUAL", "gallery_visibility": "GUESTS",
        "max_files_per_guest": 4, "max_video_duration_seconds": 10, "allow_guest_download": True}})
check(r.status_code == 201, "host creates event with settings", r.text)
ev = r.json()["data"]
eid, token = ev["id"], ev["upload_token"]
check(ev["settings"]["max_files_per_guest"] == 4 and ev["accepting_uploads"], "settings applied, accepting uploads")

r = call("PUT", f"/events/{eid}/settings", host, json={"guest_verification_method": "SMS_OTP"})
check(r.status_code == 400, "SMS_OTP without PHONE field rejected")
r = call("PUT", f"/events/{eid}/settings", host, json={"max_file_size_bytes": 50 * 1024 ** 3})
check(r.status_code == 422, "file size above plan cap rejected")

qr = call("GET", f"/events/{eid}/qr?format=png&size=400", host)
check(qr.status_code == 200 and qr.content[:4] == b"\x89PNG", "QR PNG")
svg = call("GET", f"/events/{eid}/qr?format=svg", host)
check(svg.status_code == 200 and svg.text.startswith("<svg"), "QR SVG")
pdf = call("GET", f"/events/{eid}/poster", host)
check(pdf.status_code == 200 and pdf.content[:4] == b"%PDF", "A4 poster PDF")
cards = call("GET", f"/events/{eid}/poster?layout=cards", host)
check(cards.status_code == 200 and cards.content[:4] == b"%PDF", "table-card PDF")

# ---------------------------------------------------------------- guest join with email OTP
pub = call("GET", f"/public/events/{token}").json()["data"]
check(pub["identification"]["verification_method"] == "EMAIL_OTP" and pub["gallery"]["open"] is False, "public event info")
r = call("POST", f"/public/events/{token}/join", json={"name": "Guest One"})
check(r.status_code == 400, "join without email rejected")
guest_email = f"guest{RUN}@example.com"
r = call("POST", f"/public/events/{token}/join", json={"name": "Guest One", "email": guest_email})
j = r.json()["data"]
check(j["verification_required"] and j["channel"] == "EMAIL", "join -> OTP required", r.text)
time.sleep(0.5)
codes = re.findall(r"Your code for Wanjiku & Otieno Wedding is (\d+)", open(args.log).read())
check(codes, "OTP written to log (EMAIL MODE=LOG)")
r = call("POST", f"/public/events/{token}/verify", json={"guest_uid": j["guest_uid"], "code": "000000" if codes[-1] != "000000" else "111111"})
check(r.status_code == 400, "wrong OTP rejected")
r = call("POST", f"/public/events/{token}/verify", json={"guest_uid": j["guest_uid"], "code": codes[-1]})
check(r.status_code == 200 and r.json()["data"]["guest_token"], "OTP verified -> guest token", r.text)
gt = r.json()["data"]["guest_token"]


def upload(path, caption=None, mime=None):
    data = open(path, "rb").read()
    mime = mime or ("video/mp4" if path.endswith(".mp4") else "image/png" if path.endswith(".png") else "image/jpeg")
    r = call("POST", f"/public/events/{token}/uploads", guest=gt,
             json={"filename": os.path.basename(path), "size": len(data), "mime_type": mime, "caption": caption})
    if r.status_code != 201:
        return r
    u = r.json()["data"]
    cs = u["chunk_size"]
    # send chunks in reverse order to prove order independence
    for i in reversed(range(u["total_chunks"])):
        cr = call("PUT", f"/public/uploads/{u['upload_uid']}/chunks/{i}", guest=gt, data=data[i * cs:(i + 1) * cs])
        assert cr.status_code == 200, cr.text
    st = call("GET", f"/public/uploads/{u['upload_uid']}", guest=gt).json()["data"]
    assert len(st["received_chunks"]) == u["total_chunks"]
    return call("POST", f"/public/uploads/{u['upload_uid']}/complete", guest=gt)


M = args.media
r = upload(f"{M}/photo1.jpg", "First dance")
check(r.status_code == 201 and r.json()["data"]["moderation_status"] == "PENDING", "photo uploaded (manual moderation -> PENDING)", r.text)
photo_uid = r.json()["data"]["media_uid"]
r = upload(f"{M}/clip.mp4", "Speech")
check(r.status_code == 201 and r.json()["data"]["media_type"] == "VIDEO", "multi-chunk video uploaded", r.text)
video = r.json()["data"]
check(float(video["duration_seconds"]) > 3.5 and video["width"] == 1280, "video probed (duration/size)")
r = upload(f"{M}/photo1.jpg")
check(r.status_code == 409, "duplicate rejected", r.text)
r = upload(f"{M}/long.mp4")
check(r.status_code == 422 and "at most" in r.json()["error"], "video over duration limit rejected", r.text)
r = upload(f"{M}/fake.jpg")
check(r.status_code == 415, "fake image rejected by content sniffing", r.text)
r = upload(f"{M}/photo2.png")
check(r.status_code == 201, "png uploaded")
r = call("POST", f"/public/events/{token}/uploads", guest=gt, json={"filename": "x.exe", "size": 10, "mime_type": "application/octet-stream"})
check(r.status_code == 415, "non-media type rejected at init")

me = call("GET", f"/public/events/{token}/me", guest=gt).json()["data"]
check(me["uploaded_files"] == 3 and me["remaining_files"] == 1, "guest quota tracked")

# per-guest file limit: use a fresh tiny image
import struct, zlib
def tiny_png(seed):
    raw = b"".join(b"\x00" + bytes([seed % 256, 0, 0]) for _ in range(1))
    def chunk(t, d): return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 1, 1, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b"")
for i in range(2):
    p = f"{M}/tiny{RUN}{i}.png"
    open(p, "wb").write(tiny_png(i + 7))
    r = upload(p)
check(r.status_code == 422 and "limit" in r.json()["error"], "per-guest file limit enforced", r.text)

# ---------------------------------------------------------------- gallery + moderation
r = call("GET", f"/public/events/{token}/gallery", guest=gt)
check(r.status_code == 200 and r.json()["data"]["total"] == 0, "gallery hides unapproved media")
check(call("GET", f"/public/events/{token}/gallery").status_code == 403, "gallery needs a guest (visibility GUESTS)")
media = call("GET", f"/events/{eid}/media?moderation_status=PENDING", host).json()["data"]
check(media["total"] == 4 and media["items"][0]["guest"]["email"] == guest_email, "host sees pending media with uploader")
r = call("POST", f"/events/{eid}/media/moderate", host, json={"action": "APPROVE", "media_uids": [photo_uid, video["media_uid"]]})
check(r.json()["data"]["updated"] == 2, "host approves 2 items")
g = call("GET", f"/public/events/{token}/gallery", guest=gt).json()["data"]
check(g["total"] == 2 and g["items"][0]["download_url"], "approved media in gallery with download links")

# ---------------------------------------------------------------- file serving
item = next(i for i in g["items"] if i["media_type"] == "VIDEO")
th = requests.get(item["thumb_url"])
check(th.status_code == 200 and th.content[:2] == b"\xff\xd8", "video thumbnail served (JPEG)")
rg = requests.get(item["file_url"], headers={"Range": "bytes=100-1099"})
check(rg.status_code == 206 and len(rg.content) == 1000 and rg.headers["Content-Range"].startswith("bytes 100-1099/"), "HTTP Range on video")
bad = requests.get(item["file_url"].replace("sig=", "sig=x"))
check(bad.status_code == 403, "tampered signed URL rejected")

link = call("POST", f"/events/{eid}/media/download-link", host, json={"moderation_status": "ALL"}).json()["data"]["url"]
z = requests.get(link)
names = zipfile.ZipFile(io.BytesIO(z.content)).namelist()
check(z.status_code == 200 and len(names) == 5 and "manifest.csv" in names, "ZIP export with manifest", str(names))

# ---------------------------------------------------------------- guest delete own
r = call("DELETE", f"/public/events/{token}/media/{photo_uid}", guest=gt)
check(r.status_code == 200, "guest deletes own upload")
check(requests.get(item["thumb_url"]).status_code == 200, "other media unaffected")

# ---------------------------------------------------------------- tenant integration
r = call("POST", "/admin/tenants", admin, json={"name": f"Events Platform {RUN}", "webhook_url": HOOK_URL})
check(r.status_code == 200 and r.json()["data"]["webhook_secret"].startswith("whsec_"), "tenant created with webhook secret", r.text)
tenant = r.json()["data"]["tenant"]; secret = r.json()["data"]["webhook_secret"]
k = call("POST", f"/admin/tenants/{tenant['id']}/api-keys", admin, json={"name": "prod"}).json()["data"]["api_key"]
check(call("GET", "/tenant/me", key=k).json()["data"]["id"] == tenant["id"], "API key authenticates tenant")
check(call("GET", "/events", key="edk_bad_key").status_code == 401, "bad API key rejected")

r = call("POST", "/users", key=k, json={"full_name": "Platform Host", "email": f"ph{RUN}@example.com", "external_ref": "org-42",
                                         "plan_code": "FREE", "account_valid_until": until})
check(r.status_code == 201 and r.json()["data"]["role"] == "HOST", "tenant creates host (no password, SSO)", r.text)
ph_id = r.json()["data"]["id"]
r = call("POST", "/events", key=k, json={"title": "Platform Gala", "host_external_ref": "org-42", "external_ref": "evt-9001",
                                          "settings": {"gallery_visibility": "PUBLIC"}})
check(r.status_code == 201 and r.json()["data"]["links"]["upload_url"], "tenant creates event for its host", r.text)
pe = r.json()["data"]
check(call("GET", f"/events/{eid}", key=k).status_code == 404, "tenant cannot see other events")
check(call("GET", "/events?external_ref=evt-9001", key=k).json()["data"]["total"] == 1, "lookup by external_ref")
sso = call("POST", f"/users/{ph_id}/sso", key=k, json={"ttl_minutes": 5}).json()["data"]
check("/portal/sso#token=" in sso["login_url"] and call("GET", "/auth/me", sso["token"]).status_code == 200, "SSO login token for dashboard")
r = call("PUT", f"/events/{pe['id']}/settings", key=k, json={"allowed_media_types": ["IMAGE", "VIDEO"], "max_file_size_bytes": 500 * 1024 ** 2})
check(r.status_code == 422, "FREE plan cap enforced for tenant host", r.text)

# anonymous join (identification INACTIVE) + upload triggers media.uploaded webhook
j = call("POST", f"/public/events/{pe['upload_token']}/join", json={}).json()["data"]
check(j["guest_token"] and not j["verification_required"], "anonymous guest join")
gt = j["guest_token"]; token = pe["upload_token"]
r = upload(f"{M}/photo2.png")
check(r.status_code == 201 and r.json()["data"]["moderation_status"] == "APPROVED", "auto-approved upload on tenant event", r.text)
check(call("GET", f"/public/events/{token}/gallery").json()["data"]["total"] == 1, "PUBLIC gallery visible without joining")

deadline = time.time() + 20
while time.time() < deadline and not any(json.loads(b)["type"] == "media.uploaded" for _, b in received):
    time.sleep(0.5)
types = [json.loads(b)["type"] for _, b in received]
check("event.created" in types and "media.uploaded" in types and "guest.joined" in types, "webhooks delivered", str(types))
h, body = next((h, b) for h, b in received if json.loads(b)["type"] == "media.uploaded")
sig = {p.split("=")[0]: p.split("=")[1] for p in h["X-EventDrop-Signature"].split(",")}
expected = hmac.new(secret.encode(), (sig["t"] + "." + body.decode()).encode(), hashlib.sha256).hexdigest()
check(hmac.compare_digest(expected, sig["v1"]), "webhook HMAC signature verifies")

# ---------------------------------------------------------------- account expiry
past = (datetime.now(timezone.utc) - timedelta(minutes=1)).strftime("%Y-%m-%dT%H:%M:%SZ")
call("PUT", f"/users/{host_id}", admin, json={"account_valid_until": past})
r = call("POST", "/auth/login", json={"email": host_email, "password": "HostPass123"})
check(r.status_code == 403 and r.json()["code"] == "ACCOUNT_EXPIRED", "expired host cannot log in")
check(call("GET", "/events", host).status_code == 403, "expired host's existing session blocked")
pub = call("GET", f"/public/events/{ev['upload_token']}").json()["data"]
check(pub["accepting_uploads"] is False, "expired host's event stops accepting uploads")

print(f"\nAll {passed} checks passed.")
