#!/usr/bin/env python3
"""
End-to-end test for the slideshow, AI tagging and face search features.

  python3 scripts/e2e_features_test.py --base http://localhost:9010 --faces DIR --media DIR

Server requirements (conf.xml):
  <AI_TAGGING ENABLED="YES" PROVIDER="MOCK"/>   (MOCK labels every upload; caption "#flagme" gets flagged)
  <FACE_SEARCH ENABLED="YES" .../>              with the models downloaded (scripts/download-face-models.sh)

--faces must contain lena.jpg, lena_variant.jpg, lena_selfie.jpg, astronaut.jpg, astronaut_selfie.jpg, messi5.jpg, group.jpg
--media must contain photo1.jpg (no faces) and clip.mp4
"""
import argparse, io, os, struct, sys, time

import requests

ap = argparse.ArgumentParser()
ap.add_argument("--base", default="http://localhost:9010")
ap.add_argument("--faces", required=True)
ap.add_argument("--media", required=True)
ap.add_argument("--admin-email", default="admin@eventdrop.local")
ap.add_argument("--admin-password", default="ChangeMe@123")
args = ap.parse_args()
API = args.base + "/api/rest/v1"
passed = 0


def check(cond, label, extra=""):
    global passed
    if not cond:
        print(f"FAIL  {label} {extra}")
        sys.exit(1)
    passed += 1
    print(f"ok    {label}")


def call(method, path, token=None, guest=None, **kw):
    h = kw.pop("headers", {})
    if token: h["Authorization"] = "Bearer " + token
    if guest: h["X-Guest-Token"] = guest
    return requests.request(method, API + path, headers=h, timeout=120, **kw)


def jpeg_size(data):
    i = 2
    while i < len(data):
        if data[i] != 0xFF: i += 1; continue
        marker = data[i + 1]
        if marker in (0xC0, 0xC1, 0xC2):
            h, w = struct.unpack(">HH", data[i + 5:i + 9])
            return w, h
        i += 2 + struct.unpack(">H", data[i + 2:i + 4])[0]
    return None


admin = call("POST", "/auth/login", json={"email": args.admin_email, "password": args.admin_password}).json()["data"]["token"]
r = call("POST", "/events", admin, json={"title": "Features test", "settings": {
    "moderation_mode": "AUTO_APPROVE", "gallery_visibility": "PUBLIC", "reject_duplicates": False,
    "ai_tagging_enabled": True, "face_search_enabled": True, "slideshow_interval_seconds": 5}})
check(r.status_code == 201, "event created with AI tagging + face search on", r.text)
ev = r.json()["data"]
eid, token = ev["id"], ev["upload_token"]
check(ev["features"]["ai_tagging_available"] and ev["features"]["face_search_available"], "server reports both features available")
show_url = ev["links"]["slideshow_url"]
show_token = show_url.rsplit("/", 1)[1]
check("/portal/show/" in show_url and "slideshow_token" not in ev, "slideshow link present, raw token not leaked as a field")

r = call("PUT", f"/events/{eid}/settings", admin, json={"slideshow_interval_seconds": 1})
check(r.status_code == 400, "slideshow interval validated")

gt = call("POST", f"/public/events/{token}/join", json={"name": "Tester"}).json()["data"]["guest_token"]


def upload(path, caption=None):
    data = open(path, "rb").read()
    mime = "video/mp4" if path.endswith(".mp4") else "image/jpeg"
    u = call("POST", f"/public/events/{token}/uploads", guest=gt,
             json={"filename": os.path.basename(path), "size": len(data), "mime_type": mime, "caption": caption}).json()["data"]
    cs = u["chunk_size"]
    for i in range(u["total_chunks"]):
        assert call("PUT", f"/public/uploads/{u['upload_uid']}/chunks/{i}", guest=gt, data=data[i * cs:(i + 1) * cs]).status_code == 200
    r = call("POST", f"/public/uploads/{u['upload_uid']}/complete", guest=gt)
    assert r.status_code == 201, r.text
    return r.json()["data"]


F, M = args.faces, args.media
uploaded = {}
for name in ["lena.jpg", "lena_variant.jpg", "astronaut.jpg", "messi5.jpg", "group.jpg"]:
    uploaded[name] = upload(f"{F}/{name}")["media_uid"]
uploaded["photo1.jpg"] = upload(f"{M}/photo1.jpg")["media_uid"]
uploaded["clip.mp4"] = upload(f"{M}/clip.mp4")["media_uid"]
uploaded["flag.jpg"] = upload(f"{F}/messi5.jpg", caption="party #flagme")["media_uid"]
check(len(uploaded) == 8, "8 uploads completed")

# ---------------------------------------------------------------- background processing
deadline = time.time() + 90
while time.time() < deadline:
    items = call("GET", f"/events/{eid}/media?size=50", admin).json()["data"]["items"]
    if all(i["ai_status"] == "DONE" for i in items) and all(i["media_type"] == "VIDEO" or i["face_count"] is not None for i in items):
        break
    time.sleep(1)
by_uid = {i["media_uid"]: i for i in items}
check(all(i["ai_status"] == "DONE" for i in items), "every upload AI-tagged", str([i["ai_status"] for i in items]))
faces = {n: by_uid[u]["face_count"] for n, u in uploaded.items()}
print("      faces per upload:", faces)
check(faces["lena.jpg"] == 1 and faces["astronaut.jpg"] == 1 and faces["photo1.jpg"] == 0, "faces detected (1 / 1 / none in a test pattern)")
check(faces["group.jpg"] >= 2, "both faces found in the group photo")

# ---------------------------------------------------------------- AI tags
lena = by_uid[uploaded["lena.jpg"]]
check("celebration" in lena["tags"] and lena["ai_description"], "tags + description on media", str(lena.get("tags")))
flag = by_uid[uploaded["flag.jpg"]]
check(flag["ai_flagged"] and flag["moderation_status"] == "PENDING", "flagged upload held for review despite auto-approve")
tags = call("GET", f"/events/{eid}/tags", admin).json()["data"]
check(any(t["tag"] == "people" and int(t["count"]) == 8 for t in tags), "tag counts endpoint", str(tags))
r = call("GET", f"/events/{eid}/media?tag=people&size=50", admin).json()["data"]
check(r["total"] == 8, "filter by tag")
r = call("GET", f"/events/{eid}/media?q=gathered", admin).json()["data"]
check(r["total"] == 8, "free-text search over AI descriptions")
r = call("GET", f"/events/{eid}/media?flagged=true", admin).json()["data"]
check(r["total"] == 1, "filter flagged uploads")
g = call("GET", f"/public/events/{token}/gallery?tag=people").json()["data"]
check(g["total"] == 7 and "tags" in g["items"][0], "guest gallery tag filter hides the held upload")
check(call("GET", f"/public/events/{token}/tags").status_code == 200, "public tag list for open gallery")

# ---------------------------------------------------------------- display copies
disp = requests.get(lena["display_url"])
check(disp.status_code == 200 and disp.headers["Content-Type"] == "image/jpeg", "display copy served")
vid = by_uid[uploaded["clip.mp4"]]
vd = requests.get(vid["display_url"])
check(vd.status_code == 200 and jpeg_size(vd.content) == (1280, 720), "video gets a poster-frame display copy", str(jpeg_size(vd.content)))

# ---------------------------------------------------------------- face search
def guest_search(path, consent=True):
    return call("POST", f"/public/events/{token}/face-search?consent={'true' if consent else 'false'}", guest=gt,
                data=open(path, "rb").read(), headers={"Content-Type": "image/jpeg"})


r = guest_search(f"{F}/lena_selfie.jpg", consent=False)
check(r.status_code == 400, "face search needs consent")
r = guest_search(f"{M}/photo1.jpg")
check(r.status_code == 422 and r.json()["code"] == "NO_FACE", "selfie without a face is rejected clearly")
r = guest_search(f"{F}/lena_selfie.jpg")
found = {i["media_uid"]: i["similarity"] for i in r.json()["data"]["items"]}
names = {n for n, u in uploaded.items() if u in found}
print("      lena selfie ->", {n: found[uploaded[n]] for n in names})
check({"lena.jpg", "lena_variant.jpg", "group.jpg"} <= names, "finds the same person in 3 photos incl. the group shot")
check(not names & {"astronaut.jpg", "messi5.jpg", "photo1.jpg"}, "no false matches on other people")
r = guest_search(f"{F}/astronaut_selfie.jpg")
names = {n for n, u in uploaded.items() if u in {i['media_uid'] for i in r.json()['data']['items']}}
check(names == {"astronaut.jpg"}, "astronaut selfie matches only the astronaut", str(names))
r = call("POST", f"/events/{eid}/face-search", admin, data=open(f"{F}/messi5.jpg", "rb").read())
names = {n for n, u in uploaded.items() if u in {i['media_uid'] for i in r.json()['data']['items']}}
check({"messi5.jpg", "flag.jpg", "group.jpg"} <= names, "host search includes uploads held for review", str(names))
r = call("POST", f"/public/events/{token}/face-search?consent=true", guest=gt, data=open(f"{F}/messi5.jpg", "rb").read())
names = {n for n, u in uploaded.items() if u in {i['media_uid'] for i in r.json()['data']['items']}}
check("flag.jpg" not in names, "guest search never returns unapproved uploads")

# ---------------------------------------------------------------- slideshow feed
s = call("GET", f"/public/slideshow/{show_token}").json()["data"]
check(len(s["items"]) == 7 and s["settings"]["interval_seconds"] == 5 and s["event"]["qr_url"], "slideshow feed: approved items + settings")
cursor = s["cursor"]
check(call("GET", f"/public/slideshow/{show_token}?after_id={cursor}").json()["data"]["items"] == [], "nothing new after cursor")
new_uid = upload(f"{F}/astronaut_selfie.jpg")["media_uid"]
newer = call("GET", f"/public/slideshow/{show_token}?after_id={cursor}").json()["data"]
check([i["media_uid"] for i in newer["items"]] == [new_uid] and newer["cursor"] > cursor, "new upload appears on next poll")
qr = requests.get(s["event"]["qr_url"])
check(qr.status_code == 200 and qr.text.startswith("<svg"), "slideshow QR (SVG) loads without auth")
call("PUT", f"/events/{eid}/settings", admin, json={"slideshow_include_videos": False})
s2 = call("GET", f"/public/slideshow/{show_token}").json()["data"]
check(all(i["media_type"] == "IMAGE" for i in s2["items"]), "videos can be excluded from the slideshow")
ev2 = call("POST", f"/events/{eid}/rotate-slideshow-token", admin).json()["data"]
check(call("GET", f"/public/slideshow/{show_token}").status_code == 404 and ev2["links"]["slideshow_url"] != show_url, "replacing the slideshow link kills the old one")

# ---------------------------------------------------------------- privacy: turning face search off deletes embeddings
r = call("PUT", f"/events/{eid}/settings", admin, json={"face_search_enabled": False})
check(r.status_code == 200, "face search switched off")
check(guest_search(f"{F}/lena_selfie.jpg").status_code == 403, "guest face search refused when off")
items = call("GET", f"/events/{eid}/media?size=50", admin).json()["data"]["items"]
check(all(i["face_count"] is None for i in items), "face data cleared for every upload")
call("PUT", f"/events/{eid}/settings", admin, json={"face_search_enabled": True})
time.sleep(6)
r = guest_search(f"{F}/lena_selfie.jpg")
check(r.status_code == 200 and r.json()["data"]["total"] >= 3, "switching back on re-indexes existing uploads")

call("DELETE", f"/events/{eid}", admin)
print(f"\nAll {passed} checks passed.")
