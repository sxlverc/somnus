#!/usr/bin/env python3
"""
Fetch ORIGINAL-quality CC0 recordings from Freesound.

Why this exists: Freesound's public preview files are re-encoded and lowpassed
at roughly 10.5 kHz. That is audible as lost "sizzle" on rain and lost crispness
on fire crackle. The untouched originals (usually WAV or FLAC) need OAuth2;
previews do not. Hence this script.

Freesound requires PKCE with S256 for credentials registered from Nov 2026 on,
so the plain authorization-code flow is not an option.

Credentials never pass through the chat: you write them into a 0600 file
yourself. There is no interactive prompt, because this is usually run without
an attached terminal.

    python3 scripts/freesound.py init          # writes the skeleton
    $EDITOR ~/.config/somnus/freesound.json    # fill in your credential
    python3 scripts/freesound.py login         # prints the URL to authorise
    python3 scripts/freesound.py code <CODE>   # completes the exchange

Credentials and tokens are written to ~/.config/somnus/freesound.json with mode
0600, outside the git repository.

    python3 scripts/freesound.py search "steady rain"   # CC0, 2 min and longer
    python3 scripts/freesound.py info 321227
    python3 scripts/freesound.py fetch rain:321227 wind:398411
"""
import base64
import hashlib
import json
import os
import secrets
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

API = "https://freesound.org/apiv2"
CFG = Path.home() / ".config" / "somnus" / "freesound.json"
RAW = Path(__file__).resolve().parent.parent / "raw-sounds"
UA = "somnus-sound-fetch/1.0"

# Freesound's own callback for applications that cannot host one (anything not
# web- or server-based). It renders the authorization code on a page to copy.
DEFAULT_REDIRECT = "https://freesound.org/home/app_permissions/permission_granted/"


# ---------------------------------------------------------------- credentials

def load():
    if not CFG.exists():
        sys.exit(f"No credentials yet. Run:  python3 {sys.argv[0]} login")
    return json.loads(CFG.read_text())


def save(cfg):
    CFG.parent.mkdir(parents=True, exist_ok=True)
    CFG.write_text(json.dumps(cfg, indent=2))
    CFG.chmod(0o600)


def post_form(url, data):
    body = urllib.parse.urlencode(data).encode()
    req = urllib.request.Request(
        url, data=body, headers={"User-Agent": UA,
                                 "Content-Type": "application/x-www-form-urlencoded"})
    with urllib.request.urlopen(req, timeout=60) as r:
        return json.load(r)


def init():
    """Write a credentials skeleton for the user to fill in with an editor.

    Deliberately not an interactive prompt: this script is usually run from a
    context with no attached terminal, and putting a client secret on a command
    line leaks it into shell history and process listings.
    """
    if CFG.exists():
        print(f"{CFG} already exists; edit it directly.")
        return
    save({
        "client_id": "",
        "client_secret": "",
        "api_key": "",
        "redirect_uri": DEFAULT_REDIRECT,
    })
    print(f"""Wrote {CFG} (mode 0600).

1. Register a credential at https://freesound.org/apiv2/apply
   Callback URL: {DEFAULT_REDIRECT}

2. Open {CFG} in an editor and fill in:
     client_id      - shown on the credentials page
     api_key        - the "Client secret/Api key" value
     client_secret  - same value; leave "" if the page shows only one

3. python3 scripts/freesound.py login      # prints the URL to authorise
4. python3 scripts/freesound.py code CODE  # paste the code it shows you
""")


def login():
    """Build the PKCE challenge and print the authorisation URL."""
    cfg = load()
    if not cfg.get("client_id"):
        sys.exit(f"client_id is empty in {CFG}. Run `init` first, then fill it in.")

    # PKCE S256, required for credentials registered from November 2026. The
    # verifier is kept in the config so `code` can complete the exchange in a
    # separate process.
    verifier = base64.urlsafe_b64encode(secrets.token_bytes(48)).decode().rstrip("=")
    challenge = base64.urlsafe_b64encode(
        hashlib.sha256(verifier.encode()).digest()).decode().rstrip("=")
    cfg["code_verifier"] = verifier
    cfg["state"] = secrets.token_urlsafe(16)
    save(cfg)

    qs = urllib.parse.urlencode({
        "client_id": cfg["client_id"],
        "response_type": "code",
        "redirect_uri": cfg.get("redirect_uri") or DEFAULT_REDIRECT,
        "code_challenge": challenge,
        "code_challenge_method": "S256",
        "state": cfg["state"],
    })
    print("Open this URL, log in, and authorise the application:\n")
    print(f"{API}/oauth2/authorize/?{qs}\n")
    print("Copy the code it displays, then run:")
    print("  python3 scripts/freesound.py code <THE_CODE>")
    print("\nThe code expires after 10 minutes and works only once.")


def exchange(code):
    cfg = load()
    if not cfg.get("code_verifier"):
        sys.exit("No PKCE verifier stored. Run `login` first.")
    data = {
        "client_id": cfg["client_id"],
        "grant_type": "authorization_code",
        "code": code,
        "redirect_uri": cfg.get("redirect_uri") or DEFAULT_REDIRECT,
        "code_verifier": cfg["code_verifier"],
    }
    if cfg.get("client_secret"):
        data["client_secret"] = cfg["client_secret"]
    try:
        tok = post_form(f"{API}/oauth2/access_token/", data)
    except urllib.error.HTTPError as e:
        sys.exit(f"Token exchange failed ({e.code}): {e.read().decode()[:500]}")

    cfg["access_token"] = tok["access_token"]
    cfg["refresh_token"] = tok.get("refresh_token")
    cfg["expires_at"] = time.time() + int(tok.get("expires_in", 86400)) - 300
    cfg.pop("code_verifier", None)
    cfg.pop("state", None)
    save(cfg)
    print(f"Authorised. Token saved to {CFG}, valid ~24 h, refreshes automatically.")


def bearer():
    cfg = load()
    if time.time() >= cfg.get("expires_at", 0) and cfg.get("refresh_token"):
        print("  (refreshing access token)", file=sys.stderr)
        data = {"client_id": cfg["client_id"], "grant_type": "refresh_token",
                "refresh_token": cfg["refresh_token"]}
        if cfg.get("client_secret"):
            data["client_secret"] = cfg["client_secret"]
        tok = post_form(f"{API}/oauth2/access_token/", data)
        cfg["access_token"] = tok["access_token"]
        cfg["refresh_token"] = tok.get("refresh_token", cfg["refresh_token"])
        cfg["expires_at"] = time.time() + int(tok.get("expires_in", 86400)) - 300
        save(cfg)
    return cfg["access_token"]


def api_get(path, params=None, auth="bearer"):
    url = f"{API}{path}"
    if params:
        url += "?" + urllib.parse.urlencode(params)
    cfg = load()
    if auth == "token" and cfg.get("api_key"):
        hdr = {"Authorization": f"Token {cfg['api_key']}"}
    else:
        hdr = {"Authorization": f"Bearer {bearer()}"}
    hdr["User-Agent"] = UA
    with urllib.request.urlopen(urllib.request.Request(url, headers=hdr), timeout=60) as r:
        return json.load(r)


# -------------------------------------------------------------------- actions

FIELDS = "id,name,duration,license,username,url,samplerate,bitdepth,channels,filesize,type,avg_rating,num_ratings"


def search(query, min_dur=120):
    res = api_get("/search/text/", {
        "query": query,
        # Only CC0: it is the one licence Somnus ships, and it needs no
        # attribution in-app (we credit anyway, in CREDITS.md).
        "filter": f'license:"Creative Commons 0" duration:[{min_dur} TO 3600]',
        "fields": FIELDS,
        "sort": "rating_desc",
        "page_size": 20,
    }, auth="token")
    print(f"{res['count']} CC0 results over {min_dur}s for {query!r}\n")
    for s in res["results"]:
        print(f"  {s['id']:>8}  {s['duration']:7.1f}s  {s['type']:>4} "
              f"{s['samplerate']/1000:5.1f}k/{s['bitdepth']:>2}bit/{s['channels']}ch "
              f"{s['filesize']/1e6:7.1f}MB  r{s['avg_rating']:.1f}  {s['name'][:44]}")


def info(sid):
    s = api_get(f"/sounds/{sid}/", {"fields": FIELDS}, auth="token")
    print(json.dumps(s, indent=2))


def fetch(specs):
    RAW.mkdir(exist_ok=True)
    token = bearer()
    for spec in specs:
        cat, sid = spec.split(":")
        meta = api_get(f"/sounds/{sid}/", {"fields": FIELDS}, auth="token")
        ext = (meta.get("type") or "wav").lower()
        dest = RAW / f"{cat}.{ext}"
        print(f"{cat} <- fs:{sid} {meta['name'][:44]} "
              f"({meta['duration']:.0f}s, {meta['filesize']/1e6:.0f}MB, "
              f"{meta['samplerate']/1000:.1f}kHz/{meta['bitdepth']}bit)", flush=True)
        if meta["license"] != "http://creativecommons.org/publicdomain/zero/1.0/":
            print(f"   ! not CC0 ({meta['license']}) - skipping", file=sys.stderr)
            continue
        # curl, not urllib: originals run to hundreds of MB and the connection
        # drops often enough that resume matters.
        rc = subprocess.call([
            "curl", "-sS", "-L", "--continue-at", "-",
            "--retry", "5", "--retry-delay", "3", "--retry-all-errors",
            "--connect-timeout", "30", "--max-time", "3600",
            "-A", UA, "-H", f"Authorization: Bearer {token}",
            "-o", str(dest), f"{API}/sounds/{sid}/download/",
        ])
        if rc != 0:
            print(f"   ! curl exited {rc}", file=sys.stderr)
            continue
        meta["_fetched_as"] = dest.name
        (RAW / f"{cat}.json").write_text(json.dumps(meta, indent=2))
        print(f"   -> {dest} ({dest.stat().st_size/1e6:.0f}MB)", flush=True)


if __name__ == "__main__":
    cmd = sys.argv[1] if len(sys.argv) > 1 else "help"
    if cmd == "init":
        init()
    elif cmd == "login":
        login()
    elif cmd == "code":
        exchange(sys.argv[2])
    elif cmd == "search":
        search(sys.argv[2], int(sys.argv[3]) if len(sys.argv) > 3 else 120)
    elif cmd == "info":
        info(sys.argv[2])
    elif cmd == "fetch":
        fetch(sys.argv[2:])
    else:
        print(__doc__)
