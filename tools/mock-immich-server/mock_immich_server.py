#!/usr/bin/env python3
"""
A small stand-in for an Immich server, for trying ImmichTV without a real library.

It serves a generated library of photos and videos spread over the last few years through the
parts of the Immich API the app uses (users, people, albums, timeline, thumbnails, video playback).
Response shapes follow Immich's OpenAPI spec. Images and videos are made on first request with
ImageMagick and ffmpeg and cached, and each one shows its own date and number so ordering is easy
to check. With --photos it shows the photos in a folder instead, for screenshots and demos.

Needs Python 3.10+, ImageMagick 7 (`magick`) and, to play videos, ffmpeg. Nothing else.

    python3 tools/mock-immich-server/mock_immich_server.py
    # From the Android emulator: http://10.0.2.2:2283, email "demo@example.com", password "password".
"""

import argparse
import base64
import colorsys
import hashlib
import itertools
import json
import math
import random
import re
import secrets
import shutil
import subprocess
import threading
import time
import uuid
from concurrent.futures import ThreadPoolExecutor
from datetime import date, datetime, timedelta
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

PLACES = [
    ("Hyderabad", "India", 5.5),
    ("Bengaluru", "India", 5.5),
    ("Goa", "India", 5.5),
    ("San Francisco", "United States of America", -7.0),
    ("New York", "United States of America", -4.0),
    ("London", "United Kingdom", 1.0),
    ("Paris", "France", 2.0),
    ("Tokyo", "Japan", 9.0),
    (None, None, 5.5),
]
RATIOS = [4 / 3, 3 / 4, 16 / 9, 1.0, 9 / 16, 3 / 2]
PEOPLE = ["Asha", "Ravi", "Meera", "Karthik", "Lakshmi"]
# Birthdays and favorites for some of PEOPLE, to see them on their pages and first in the list.
BIRTH_DATES = {"Asha": "1990-04-12", "Ravi": "1987-11-03"}
FAVORITE_PEOPLE = {"Meera"}
# Listed after PEOPLE: a name too long to fit under a face, and someone Immich found but nobody named.
EXTRA_PEOPLE = ["Venkata Subrahmanyam Chandrasekhar", ""]
ALBUM_NAMES = ["Goa trip", "Diwali at home", "Tokyo", "Karthik's birthday", "Weekend in Paris", "Monsoon walks",
               "New York", "Graduation day", "Hyderabad food crawl", "Family reunion", "London"]
FULLSIZE_SIZE = 2160
PREVIEW_SIZE = 1440
THUMBNAIL_SIZE = 250
VIDEO_SIZE = 960
PHOTO_TYPES = {".jpg", ".jpeg", ".png", ".webp"}
CAMERAS = [
    ("Apple", "iPhone 15 Pro", "iPhone 15 Pro back triple camera 6.765mm f/1.78", 1.78, 24.0, 125, "1/250"),
    ("Sony", "ILCE-7M4", "FE 35mm F1.4 GM", 1.4, 35.0, 200, "1/500"),
    ("Google", "Pixel 9 Pro", "Pixel 9 Pro back camera 6.9mm f/1.68", 1.68, 25.0, 80, "1/1000"),
    ("Canon", "Canon EOS R6", "RF 50mm F1.8 STM", 2.0, 50.0, 400, "1/125"),
]


def find_font(pattern):
    """The file of a font installed on this computer, or None to leave the choice to ffmpeg."""
    try:
        path = subprocess.run(["fc-match", "-f", "%{file}", pattern], capture_output=True, text=True).stdout
    except FileNotFoundError:
        return None
    return path if path and "'" not in path else None


# ffmpeg only reads bold from a font file, not from a font name.
CLOCK_FONT = find_font("Liberation Sans:bold")


def thumbhash(w, h, rgba):
    """Port of the ThumbHash reference encoder (https://github.com/evanw/thumbhash, MIT)."""

    def jround(x):  # Java's Math.round, which the reference relies on
        return math.floor(x + 0.5)

    n = w * h
    avg = [0.0, 0.0, 0.0]
    avg_a = 0.0
    for i in range(n):
        alpha = rgba[i * 4 + 3] / 255
        for c in range(3):
            avg[c] += alpha / 255 * rgba[i * 4 + c]
        avg_a += alpha
    if avg_a > 0:
        avg = [v / avg_a for v in avg]
    has_alpha = avg_a < n
    l_limit = 5 if has_alpha else 7
    lx = max(1, jround(l_limit * w / max(w, h)))
    ly = max(1, jround(l_limit * h / max(w, h)))
    l, p, q, a = [], [], [], []
    for i in range(n):
        alpha = rgba[i * 4 + 3] / 255
        r, g, b = (avg[c] * (1 - alpha) + alpha / 255 * rgba[i * 4 + c] for c in range(3))
        l.append((r + g + b) / 3)
        p.append((r + g) / 2 - b)
        q.append(r - g)
        a.append(alpha)

    def encode(channel, nx, ny):
        dc, ac, scale = 0.0, [], 0.0
        for cy in range(ny):
            cx = 0
            while cx * ny < nx * (ny - cy):
                fx = [math.cos(math.pi / w * cx * (x + 0.5)) for x in range(w)]
                f = 0.0
                for y in range(h):
                    fy = math.cos(math.pi / h * cy * (y + 0.5))
                    row = y * w
                    for x in range(w):
                        f += channel[row + x] * fx[x] * fy
                f /= n
                if cx > 0 or cy > 0:
                    ac.append(f)
                    scale = max(scale, abs(f))
                else:
                    dc = f
                cx += 1
        if scale > 0:
            ac = [0.5 + 0.5 / scale * v for v in ac]
        return dc, ac, scale

    l_dc, l_ac, l_scale = encode(l, max(3, lx), max(3, ly))
    p_dc, p_ac, p_scale = encode(p, 3, 3)
    q_dc, q_ac, q_scale = encode(q, 3, 3)
    a_dc, a_ac, a_scale = encode(a, 5, 5) if has_alpha else (0.0, [], 0.0)

    is_landscape = w > h
    header24 = (jround(63 * l_dc) | (jround(31.5 + 31.5 * p_dc) << 6) | (jround(31.5 + 31.5 * q_dc) << 12)
                | (jround(31 * l_scale) << 18) | ((1 << 23) if has_alpha else 0))
    header16 = ((ly if is_landscape else lx) | (jround(63 * p_scale) << 3) | (jround(63 * q_scale) << 9)
                | ((1 << 15) if is_landscape else 0))
    ac_start = 6 if has_alpha else 5
    acs = [l_ac, p_ac, q_ac] + ([a_ac] if has_alpha else [])
    out = bytearray(ac_start + (sum(len(x) for x in acs) + 1) // 2)
    out[0:5] = bytes([header24 & 255, (header24 >> 8) & 255, (header24 >> 16) & 255,
                      header16 & 255, (header16 >> 8) & 255])
    if has_alpha:
        out[5] = jround(15 * a_dc) | (jround(15 * a_scale) << 4)
    index = 0
    for ac in acs:
        for v in ac:
            out[ac_start + (index >> 1)] |= jround(15 * v) << ((index & 1) << 2)
            index += 1
    return bytes(out)


def gradient_thumbhash(top, bottom, ratio):
    """ThumbHash of a top-to-bottom gradient, matching the generated image without rendering it."""
    w, h = (24, max(1, round(24 / ratio))) if ratio >= 1 else (max(1, round(24 * ratio)), 24)
    rgba = []
    for y in range(h):
        t = y / max(1, h - 1)
        color = [round(top[c] + (bottom[c] - top[c]) * t) for c in range(3)]
        rgba += (color + [255]) * w
    return base64.b64encode(thumbhash(w, h, rgba)).decode()


def read_photos(folder):
    """
    The photos in a folder, by the subfolder they are in ("" for the folder itself), and the faces
    in its `people` subfolder, by the name of their file.
    """
    themes, faces = {}, {}
    for path in sorted(folder.rglob("*")):
        if path.suffix.lower() not in PHOTO_TYPES or not path.is_file():
            continue
        subfolder = path.parent.relative_to(folder).parts[:1]
        if subfolder == ("people",):
            faces[path.stem] = path
        else:
            themes.setdefault(subfolder[0] if subfolder else "", []).append(path)
    return themes, faces


def measure_photo(path):
    """A photo's width divided by its height, and its ThumbHash."""
    # The size hint lets a large JPEG be read at a fraction of its size, which is much faster.
    out = subprocess.run([
        "magick", "-define", "jpeg:size=96x96", str(path), "-auto-orient", "-format", "%w %h ", "-write", "info:-",
        "-resize", "24x24", "-depth", "8", "rgba:-",
    ], capture_output=True, check=True).stdout
    width, height, pixels = out.split(b" ", 2)
    ratio = int(width) / int(height)
    w, h = (24, len(pixels) // 96) if ratio >= 1 else (len(pixels) // 96, 24)
    return ratio, base64.b64encode(thumbhash(w, h, pixels)).decode()


def photo_key(path):
    """A name for the files made from a photo, which changes when the photo does."""
    stat = path.stat()
    return hashlib.sha1(f"{path.resolve()}:{stat.st_mtime_ns}:{stat.st_size}".encode()).hexdigest()[:16]


def random_color(rng, lightness):
    r, g, b = colorsys.hls_to_rgb(rng.random(), lightness, 0.45 + rng.random() * 0.4)
    return [round(r * 255), round(g * 255), round(b * 255)]


def hex_color(rgb):
    return "#%02x%02x%02x" % tuple(rgb)


class Library:
    def __init__(self, count, seed, years, photos=None):
        rng = random.Random(seed)
        themes, faces = read_photos(photos) if photos else ({}, {})
        self.user_id = str(uuid.UUID(int=rng.getrandbits(128), version=4))

        def person(rng, name):
            return {"id": str(uuid.UUID(int=rng.getrandbits(128), version=4)), "name": name,
                    "color": hex_color(random_color(rng, 0.5)), "face": faces.get(name)}

        self.people = [person(rng, name) for name in PEOPLE]
        # A separate generator, so adding people doesn't change the rest of the library.
        people_rng = random.Random(seed + 1)
        self.people += [person(people_rng, name) for name in EXTRA_PEOPLE]
        if faces:
            self.people = [person(people_rng, name) for name in faces]
        today = date.today()
        start = today - timedelta(days=365 * years)

        # Photos come in bursts, like real trips and parties, with today and yesterday always present.
        days = {today, today - timedelta(days=1)}
        while len(days) < max(2, count // 6):
            days.add(start + timedelta(days=rng.randrange((today - start).days)))
        days = sorted(days)

        per_day = [rng.choice([1, 2, 3, 4, 6, 8, 12, 15]) for _ in days]
        while sum(per_day) > count:
            i = rng.randrange(len(days))
            per_day[i] = max(1, per_day[i] - 1)
        while sum(per_day) < count:
            per_day[rng.randrange(len(days))] += 1

        self.assets = []
        for day, photos in zip(days, per_day):
            city, country, offset = rng.choice(PLACES)
            for _ in range(photos):
                local = datetime.combine(day, datetime.min.time()) + timedelta(
                    seconds=rng.randrange(7 * 3600, 23 * 3600), milliseconds=rng.randrange(1000))
                if day == today:
                    local = min(local, datetime.now() - timedelta(minutes=1))
                is_video = rng.random() < 0.08
                ratio = rng.choice(RATIOS)
                top, bottom = random_color(rng, 0.62), random_color(rng, 0.3)
                self.assets.append({
                    "id": str(uuid.UUID(int=rng.getrandbits(128), version=4)),
                    "local": local,
                    "utc": local - timedelta(hours=offset),
                    "offset": offset,
                    "is_video": is_video,
                    "duration_ms": rng.randrange(3_000, 180_000) if is_video else None,
                    "is_favorite": rng.random() < 0.1,
                    "ratio": ratio,
                    "photo": None,
                    "top": top,
                    "bottom": bottom,
                    "city": city,
                    "country": country,
                })

        # Newest first, as the server orders a bucket, then numbered for the image labels.
        self.assets.sort(key=lambda asset: (asset["local"].date(), asset["utc"]), reverse=True)
        for number, asset in enumerate(self.assets, start=1):
            asset["number"] = number
            asset["thumbhash"] = gradient_thumbhash(asset["top"], asset["bottom"], asset["ratio"])
            make, model, lens, f_num, focal, iso, exposure = CAMERAS[number % len(CAMERAS)]
            base_w = 4032 if asset["ratio"] >= 1 else 3024
            base_h = max(1, round(base_w / asset["ratio"]))
            asset["width"] = base_w
            asset["height"] = base_h
            asset["file_size"] = 2_400_000 + (number % 17) * 210_000
            asset["file_name"] = f"IMG_{number:04d}.MP4" if asset["is_video"] else f"IMG_{number:04d}.JPG"
            asset["camera"] = {
                "make": make,
                "model": model,
                "lens": lens,
                "fNumber": f_num,
                "focalLength": focal,
                "iso": iso,
                "exposureTime": exposure,
            }
            asset["live_photo_video_id"] = None
            asset["stack_id"] = None
            asset["stack_count"] = 0
            asset["stack_child"] = False

        self.by_id = {asset["id"]: asset for asset in self.assets}

        # Group a few consecutive image shots into stacks for Stack Strip testing.
        stack_rng = random.Random(seed + 5)
        self.stacks = {}
        i = 0
        while i + 2 < len(self.assets) and len(self.stacks) < 6:
            group = self.assets[i:i + 3]
            if all(not a["is_video"] and a["stack_id"] is None for a in group):
                stack_id = str(uuid.UUID(int=stack_rng.getrandbits(128), version=4))
                primary = group[0]
                primary["stack_id"] = stack_id
                primary["stack_count"] = len(group)
                for child in group[1:]:
                    child["stack_id"] = stack_id
                    child["stack_count"] = len(group)
                    child["stack_child"] = True
                self.stacks[stack_id] = {
                    "id": stack_id,
                    "primary_id": primary["id"],
                    "assets": group,
                }
                i += 15
            else:
                i += 1

        self.me = {"id": self.user_id, "name": "Demo User", "email": "demo@example.com"}
        self.friend = {"id": str(uuid.UUID(int=rng.getrandbits(128), version=4)), "name": "Asha Rao",
                       "email": "asha@example.com"}
        # Albums are named after the folders of photos, if there are any, so they can be given those photos.
        self.albums = self.make_albums(rng, [name for name in themes if name] or ALBUM_NAMES)
        if themes:
            self.use_photos(themes, random.Random(seed + 2))
        # Attach companion short motion clips AFTER use_photos() so --photos Live Photos inherit real photo paths.
        live_rng = random.Random(seed + 4)
        for index, asset in enumerate(self.assets):
            if not asset["is_video"] and not asset["stack_child"] and index % 10 == 4:
                clip_id = str(uuid.UUID(int=live_rng.getrandbits(128), version=4))
                asset["live_photo_video_id"] = clip_id
                self.by_id[clip_id] = {
                    **asset,
                    "id": clip_id,
                    "is_video": True,
                    "duration_ms": 2_000,
                    "live_photo_video_id": None,
                }
        self.memories = self.make_memories(random.Random(seed + 3))

    def make_memories(self, rng):
        """A few 'On this day' memories from previous years so the Home Memories row is always testable."""
        today = date.today()
        by_year = {}
        for asset in self.assets:
            year = asset["local"].year
            if year < today.year:
                by_year.setdefault(year, []).append(asset)
        memories = []
        for year in sorted(by_year, reverse=True)[:3]:
            candidates = by_year[year]
            # Prefer photos taken near today's month/day in that year.
            candidates.sort(key=lambda a: abs((a["local"].date().replace(year=today.year) - today).days)
                            if not (a["local"].month == 2 and a["local"].day == 29) else 365)
            chosen = candidates[:min(8, len(candidates))]
            if chosen:
                memories.append({
                    "id": str(uuid.UUID(int=rng.getrandbits(128), version=4)),
                    "type": "on_this_day",
                    "year": year,
                    "memory_at": datetime(year, today.month, min(today.day, 28), 0, 0, 0),
                    "assets": chosen,
                })
        return memories

    def make_albums(self, rng, names):
        """Albums of a few consecutive photo days each, like trips, with one of each kind the app shows."""
        by_day = {}
        for asset in self.assets:
            by_day.setdefault(asset["local"].date(), []).append(asset)
        days = sorted(by_day, reverse=True)
        starts = sorted(rng.sample(range(len(days) - 4), k=len(names)))
        albums = []
        for name, start in zip(names, starts):
            albums.append({
                "id": str(uuid.UUID(int=rng.getrandbits(128), version=4)),
                "name": name,
                "description": "",
                "assets": [asset for day in days[start:start + rng.randint(1, 4)] for asset in by_day[day]],
                "owner": self.me,
                "shared_with": [],
                "order": "desc",
            })
        # Slices, since folders of photos may make fewer albums than ALBUM_NAMES does.
        for album in albums[1:6:4]:
            album["owner"], album["shared_with"] = self.friend, [self.me]
        for album in albums[2:3]:
            album["shared_with"] = [self.friend]
        for album in albums[3:4]:
            album["order"] = "asc"
        if names is ALBUM_NAMES:
            albums[3]["description"] = "Shown oldest first, as chosen for this album in Immich."
            albums[4]["name"] = "A very long album name that will not fit on one line of its card"
            albums[4]["description"] = ("A long description that goes on for a while, to check that it wraps onto a "
                                        "second line and is then cut off neatly instead of pushing the photos down "
                                        "the screen. " * 3).strip()
        albums.append({"id": str(uuid.UUID(int=rng.getrandbits(128), version=4)), "name": "Ideas for next year",
                       "description": "", "assets": [], "owner": self.me, "shared_with": [], "order": "desc"})
        return albums

    def use_photos(self, themes, rng):
        """
        Gives every asset a real photo. Like the photos of a trip, a day's all come from one folder,
        and so do those of an album named after a folder.
        """
        # A day that two albums share goes to the later one in the list, which leaves each album at least
        # its newest day. That way every album has only its own folder's photos, and none ends up empty.
        themed = [album for album in self.albums if album["name"] in themes]
        day_theme = {asset["local"].date(): album["name"] for album in themed for asset in album["assets"]}
        for album in themed:
            album["assets"] = [asset for asset in album["assets"] if day_theme[asset["local"].date()] == album["name"]]
        upcoming = {name: itertools.cycle(rng.sample(paths, len(paths))) for name, paths in themes.items()}
        names = sorted(themes)
        for asset in self.assets:
            day = asset["local"].date()
            if day not in day_theme:
                day_theme[day] = rng.choice(names)
            asset["photo"] = next(upcoming[day_theme[day]])

        used = sorted({asset["photo"] for asset in self.assets})
        with ThreadPoolExecutor() as pool:
            measured = dict(zip(used, pool.map(measure_photo, used)))
        for asset in self.assets:
            asset["ratio"], asset["thumbhash"] = measured[asset["photo"]]

    def visible_albums(self):
        return [album for album in self.albums
                if album["owner"] is self.me or self.me in album["shared_with"]]

    def album(self, album_id):
        return next((album for album in self.visible_albums() if album["id"] == album_id), None)

    def filtered(self, params):
        assets = self.assets
        if params.get("withStacked") == "true":
            assets = [asset for asset in assets if not asset.get("stack_child")]
        if params.get("albumId"):
            album = self.album(params["albumId"])
            album_ids = {asset["id"] for asset in album["assets"]} if album else set()
            assets = [asset for asset in assets if asset["id"] in album_ids]
        if params.get("isFavorite") == "true":
            assets = [asset for asset in assets if asset["is_favorite"]]
        elif params.get("isFavorite") == "false":
            assets = [asset for asset in assets if not asset["is_favorite"]]
        if params.get("personId"):
            person_ids = self.person_asset_ids(params["personId"])
            assets = [asset for asset in assets if asset["id"] in person_ids]
        return assets

    def person(self, person_id):
        return next((person for person in self.people if person["id"] == person_id), None)

    def person_asset_ids(self, person_id):
        """Pretends each person is in a different share of the photos: the first in every third, and so on."""
        index = next((i for i, person in enumerate(self.people) if person["id"] == person_id), None)
        return set() if index is None else {asset["id"] for asset in self.assets[index::index + 3]}

    def people_for_asset(self, asset_id):
        return [person for person in self.people if asset_id in self.person_asset_ids(person["id"])]

    def city_assets(self):
        """One representative (newest) asset per distinct city in the library."""
        seen = set()
        result = []
        for asset in self.assets:
            city = asset.get("city")
            if city and city not in seen:
                seen.add(city)
                result.append(asset)
        return result

    def search_smart(self, query):
        """Simple keyword match over cities, countries, albums, people, dates, and media types."""
        terms = [t for t in query.strip().lower().split() if t]
        if not terms:
            return []
        album_names_by_asset = {}
        for album in self.visible_albums():
            name = album["name"].lower()
            for asset in album["assets"]:
                album_names_by_asset.setdefault(asset["id"], []).append(name)
        person_names_by_asset = {}
        for person in self.people:
            if not person["name"]:
                continue
            pname = person["name"].lower()
            for asset_id in self.person_asset_ids(person["id"]):
                person_names_by_asset.setdefault(asset_id, []).append(pname)
        matches = []
        for asset in self.assets:
            haystack = " ".join(filter(None, [
                (asset["city"] or "").lower(),
                (asset["country"] or "").lower(),
                "video" if asset["is_video"] else "photo image",
                "favorite favourite" if asset["is_favorite"] else "",
                asset["local"].strftime("%Y %B %b").lower(),
                *album_names_by_asset.get(asset["id"], ()),
                *person_names_by_asset.get(asset["id"], ()),
            ]))
            if all(term in haystack for term in terms):
                matches.append(asset)
        return matches

    def search_metadata(self, body):
        assets = self.assets
        city = body.get("city")
        if city:
            city_lower = str(city).strip().lower()
            assets = [a for a in assets if (a.get("city") or "").lower() == city_lower]
        country = body.get("country")
        if country:
            country_lower = str(country).strip().lower()
            assets = [a for a in assets if (a.get("country") or "").lower() == country_lower]
        if body.get("isFavorite") is True:
            assets = [a for a in assets if a["is_favorite"]]
        elif body.get("isFavorite") is False:
            assets = [a for a in assets if not a["is_favorite"]]
        if body.get("order") == "asc":
            assets = list(reversed(assets))
        return assets


class Handler(BaseHTTPRequestHandler):
    server_version = "MockImmich/1.0"
    library: Library
    email: str
    password: str
    api_key: str = "demo-api-key"
    required_headers: list = []
    sessions: set = set()
    sessions_guard = threading.Lock()
    delay: float
    legacy_durations: bool
    legacy_albums: bool
    cache_dir: Path
    render_locks: dict = {}
    render_locks_guard = threading.Lock()

    def _bearer_token(self):
        auth = self.headers.get("Authorization", "")
        if auth.lower().startswith("bearer "):
            return auth[7:]
        return None

    def _has_required_headers(self):
        for name, expected in self.required_headers:
            if self.headers.get(name) != expected:
                return False
        return True

    def _is_authorized(self):
        api_key = self.headers.get("x-api-key", "").strip()
        if api_key and self.api_key and api_key == self.api_key:
            return True
        token = self._bearer_token()
        if not token:
            return False
        with self.sessions_guard:
            return token in self.sessions

    def _read_json_body(self, raw):
        try:
            parsed = json.loads(raw.decode() or "{}")
        except (UnicodeDecodeError, json.JSONDecodeError):
            self.send_json({"message": "Invalid JSON", "statusCode": 400, "error": "Bad Request"},
                           HTTPStatus.BAD_REQUEST)
            return None
        if not isinstance(parsed, dict):
            self.send_json({"message": "Expected a JSON object", "statusCode": 400, "error": "Bad Request"},
                           HTTPStatus.BAD_REQUEST)
            return None
        return parsed

    def _paginate_search(self, assets, body, use_cursor=False):
        try:
            size = max(1, min(int(body.get("size") or 100), 500))
        except (TypeError, ValueError):
            size = 100
        cursor = body.get("cursor")
        if use_cursor and isinstance(cursor, str) and cursor.startswith("offset:"):
            try:
                start = max(0, int(cursor.split(":", 1)[1]))
            except ValueError:
                start = 0
            page = start // size + 1
        else:
            try:
                page = max(1, int(body.get("page") or 1))
            except (TypeError, ValueError):
                page = 1
            start = (page - 1) * size
        page_items = assets[start:start + size]
        next_offset = start + size
        has_next = next_offset < len(assets)
        return {
            "total": len(assets),
            "count": len(page_items),
            "items": [self.asset_response(a) for a in page_items],
            "nextPage": str(page + 1) if has_next else None,
            "nextCursor": f"offset:{next_offset}" if (use_cursor and has_next) else None,
        }

    def do_POST(self):
        path = urlparse(self.path).path.rstrip("/")
        if not path.startswith("/api/"):
            return self.not_found()
        if not self._has_required_headers():
            return self.send_json({"message": "Missing required proxy header", "statusCode": 403,
                                   "error": "Forbidden"}, HTTPStatus.FORBIDDEN)
        path = path[len("/api"):]
        length = int(self.headers.get("Content-Length", "0") or "0")
        raw = self.rfile.read(length) if length > 0 else b"{}"
        if self.delay:
            time.sleep(self.delay)

        if path == "/auth/login":
            body = self._read_json_body(raw)
            if body is None:
                return
            if (body.get("email") or "").strip().lower() != self.email.lower() or body.get("password") != self.password:
                return self.send_json({"message": "Incorrect email or password", "statusCode": 401,
                                       "error": "Unauthorized"}, HTTPStatus.UNAUTHORIZED)
            token = secrets.token_urlsafe(32)
            with self.sessions_guard:
                self.sessions.add(token)
            return self.send_json({
                "accessToken": token,
                "userId": self.library.user_id,
                "userEmail": self.email,
                "name": "Demo User",
                "profileImagePath": "profile.jpg",
                "isAdmin": True,
                "isOnboarded": True,
                "shouldChangePassword": False,
            }, HTTPStatus.CREATED)

        if path == "/auth/logout":
            token = self._bearer_token()
            if not token or not self._is_authorized():
                return self.send_json({"message": "Invalid session", "statusCode": 401,
                                       "error": "Unauthorized"}, HTTPStatus.UNAUTHORIZED)
            with self.sessions_guard:
                self.sessions.discard(token)
            return self.send_json({"successful": True, "redirectUri": "/auth/login"})

        if not self._is_authorized():
            return self.send_json({"message": "Invalid session", "statusCode": 401,
                                   "error": "Unauthorized"}, HTTPStatus.UNAUTHORIZED)

        if path == "/search/smart":
            body = self._read_json_body(raw)
            if body is None:
                return
            matches = self.library.search_smart(str(body.get("query") or ""))
            return self.send_json({
                "albums": {"total": 0, "count": 0, "items": []},
                "assets": self._paginate_search(matches, body),
            })

        if path == "/search/metadata":
            body = self._read_json_body(raw)
            if body is None:
                return
            matches = self.library.search_metadata(body)
            return self.send_json({
                "assets": self._paginate_search(matches, body, use_cursor=True),
            })

        return self.not_found()

    def do_GET(self):
        url = urlparse(self.path)
        params = {key: values[0] for key, values in parse_qs(url.query).items()}
        path = url.path.rstrip("/")
        if not path.startswith("/api/"):
            return self.send_json({"message": "Not found", "statusCode": 404}, HTTPStatus.NOT_FOUND)
        if not self._has_required_headers():
            return self.send_json({"message": "Missing required proxy header", "statusCode": 403,
                                   "error": "Forbidden"}, HTTPStatus.FORBIDDEN)
        path = path[len("/api"):]

        if path == "/server/ping":
            return self.send_json({"res": "pong"})
        if path == "/server/version":
            return self.send_json({"major": 3, "minor": 2, "patch": 2, "prerelease": None})
        if not self._is_authorized():
            return self.send_json({"message": "Invalid session", "statusCode": 401,
                                   "error": "Unauthorized"}, HTTPStatus.UNAUTHORIZED)
        if self.delay:
            time.sleep(self.delay)

        parts = path.strip("/").split("/")
        if path == "/server/about":
            return self.send_json({"version": "v3.2.2", "build": "mock", "licensed": False})
        if path == "/users/me":
            return self.send_json({"id": self.library.user_id, "email": self.email, "name": "Demo User",
                                   "profileImagePath": "profile.jpg"})
        if len(parts) == 3 and parts[0] == "users" and parts[2] == "profile-image":
            return self.send_image(f"profile-{parts[1]}", lambda out: self.render_avatar(out, "#5c6bc0", "DU"))
        if path == "/memories":
            for_param = params.get("for")
            if for_param is not None:
                valid = bool(re.fullmatch(r"\d{4}-\d{2}-\d{2}", for_param))
                if valid:
                    try:
                        date.fromisoformat(for_param)
                    except ValueError:
                        valid = False
                if not valid:
                    return self.send_json({
                        "message": "Validation failed",
                        "errors": [{"code": "invalid_format", "format": "date", "path": ["for"],
                                    "message": "Invalid input: expected ISO date string (YYYY-MM-DD), received string"}],
                    }, HTTPStatus.BAD_REQUEST)
            return self.send_json([self.memory_response(memory) for memory in self.library.memories])
        if path == "/search/cities":
            return self.send_json([self.asset_response(asset) for asset in self.library.city_assets()])
        if path == "/albums":
            albums = self.library.visible_albums()
            if self.legacy_albums:
                # Before v3, only your own albums unless asked for shared ones (by you or with you).
                is_shared = {"true": True, "false": False}.get(params.get("shared"))
                if is_shared is None:
                    albums = [album for album in albums if album["owner"] is self.library.me]
                else:
                    albums = [album for album in albums if self.is_shared(album) == is_shared]
            return self.send_json([self.album_response(album) for album in albums])
        if len(parts) == 2 and parts[0] == "albums":
            album = self.library.album(parts[1])
            if album is None:
                return self.send_json({"message": "Not found or no album.read access", "statusCode": 400,
                                       "error": "Bad Request"}, HTTPStatus.BAD_REQUEST)
            return self.send_json(self.album_response(album))
        if path == "/people":
            # Immich's order: favorites, then named people, then those in the most photos.
            people = sorted(self.library.people, key=lambda person: (
                person["name"] not in FAVORITE_PEOPLE, not person["name"],
                -len(self.library.person_asset_ids(person["id"]))))
            return self.send_json({"people": [self.person_response(person) for person in people],
                                   "total": len(people), "hidden": 0, "hasNextPage": False})
        if parts[0] == "people" and len(parts) in (2, 3):
            person = self.library.person(parts[1])
            if len(parts) == 3 and parts[2] == "thumbnail":
                if person is None:
                    return self.not_found()
                if person["face"]:
                    return self.send_image(f"face-{photo_key(person['face'])}",
                                           lambda out: self.render_face(out, person["face"]))
                return self.send_image(f"person-{person['id']}",
                                       lambda out: self.render_avatar(out, person["color"], person["name"][:1] or "?"))
            if person is None:
                return self.send_json({"message": "Not found or no person.read access", "statusCode": 400,
                                       "error": "Bad Request"}, HTTPStatus.BAD_REQUEST)
            if len(parts) == 2:
                return self.send_json(self.person_response(person))
            if parts[2] == "statistics":
                return self.send_json({"assets": len(self.library.person_asset_ids(person["id"]))})
        if path == "/timeline/buckets":
            counts = {}
            for asset in self.library.filtered(params):
                key = asset["local"].strftime("%Y-%m-01")
                counts[key] = counts.get(key, 0) + 1
            return self.send_json([{"timeBucket": key, "count": counts[key]}
                                   for key in sorted(counts, reverse=params.get("order") != "asc")])
        if path == "/timeline/bucket":
            bucket = params.get("timeBucket", "")[:7]
            assets = [asset for asset in self.library.filtered(params)
                      if asset["local"].strftime("%Y-%m") == bucket]
            if params.get("order") == "asc":
                assets.reverse()
            return self.send_json(self.bucket_response(assets))
        if len(parts) == 2 and parts[0] == "stacks":
            stack = self.library.stacks.get(parts[1])
            if stack is None:
                return self.not_found()
            return self.send_json({
                "id": stack["id"],
                "primaryAssetId": stack["primary_id"],
                "assets": [self.asset_response(a) for a in stack["assets"]],
            })
        if len(parts) == 2 and parts[0] == "assets":
            asset = self.library.by_id.get(parts[1])
            if asset is None:
                return self.not_found()
            return self.send_json(self.asset_detail_response(asset))
        if len(parts) == 3 and parts[0] == "assets" and parts[2] == "thumbnail":
            asset = self.library.by_id.get(parts[1])
            if asset is None:
                return self.not_found()
            requested_size = params.get("size")
            if requested_size == "fullsize":
                size = FULLSIZE_SIZE
            elif requested_size == "preview":
                size = PREVIEW_SIZE
            else:
                size = THUMBNAIL_SIZE
            return self.send_image(f"{self.cache_name(asset)}-{size}", lambda out: self.render_asset(out, asset, size))
        if len(parts) == 4 and parts[0] == "assets" and parts[2:] == ["video", "playback"]:
            asset = self.library.by_id.get(parts[1])
            if asset is None:
                return self.not_found()
            if not asset["is_video"]:
                return self.send_json({"message": "Asset is not a video", "statusCode": 400,
                                       "error": "Bad Request"}, HTTPStatus.BAD_REQUEST)
            if shutil.which("ffmpeg") is None:
                return self.send_json({"message": "The mock server needs ffmpeg to make videos", "statusCode": 500,
                                       "error": "Internal Server Error"}, HTTPStatus.INTERNAL_SERVER_ERROR)
            video = self.cached(f"video-{self.cache_name(asset)}.mp4", lambda out: self.render_video(out, asset))
            return self.send_file_range(video, "video/mp4")
        return self.not_found()

    def format_duration(self, asset):
        ms = asset["duration_ms"]
        if ms is None:
            return None
        if not self.legacy_durations:
            return ms
        seconds = ms / 1000
        return "%d:%02d:%09.6f" % (seconds // 3600, seconds % 3600 // 60, seconds % 60)

    def asset_response(self, asset):
        stack = None
        if asset.get("stack_id") and asset.get("stack_count", 0) > 1:
            stack_entry = self.library.stacks.get(asset["stack_id"])
            stack = {
                "id": asset["stack_id"],
                "assetCount": asset["stack_count"],
                "primaryAssetId": stack_entry["primary_id"] if stack_entry else asset["id"],
            }
        cam = asset.get("camera") or {}
        return {
            "id": asset["id"],
            "ownerId": self.library.user_id,
            "originalFileName": asset.get("file_name"),
            "type": "VIDEO" if asset["is_video"] else "IMAGE",
            "fileCreatedAt": asset["utc"].isoformat(timespec="milliseconds") + "Z",
            "localDateTime": asset["local"].isoformat(timespec="milliseconds") + "Z",
            "isFavorite": asset["is_favorite"],
            "isTrashed": False,
            "isArchived": False,
            "duration": self.format_duration(asset),
            "thumbhash": asset["thumbhash"],
            "livePhotoVideoId": asset.get("live_photo_video_id"),
            "visibility": "timeline",
            "width": asset.get("width"),
            "height": asset.get("height"),
            "stack": stack,
            "exifInfo": {
                "make": cam.get("make"),
                "model": cam.get("model"),
                "lensModel": cam.get("lens"),
                "fNumber": cam.get("fNumber"),
                "focalLength": cam.get("focalLength"),
                "iso": cam.get("iso"),
                "exposureTime": cam.get("exposureTime"),
                "exifImageWidth": asset.get("width"),
                "exifImageHeight": asset.get("height"),
                "fileSizeInByte": asset.get("file_size"),
                "city": asset["city"],
                "state": None,
                "country": asset["country"],
            },
        }

    def asset_detail_response(self, asset):
        detail = self.asset_response(asset)
        detail["people"] = [
            {"id": p["id"], "name": p["name"], "isHidden": False}
            for p in self.library.people_for_asset(asset["id"])
        ]
        return detail

    def memory_response(self, memory):
        return {
            "id": memory["id"],
            "type": memory["type"],
            "data": {"year": memory["year"]},
            "memoryAt": memory["memory_at"].isoformat(timespec="milliseconds") + "Z",
            "isSaved": False,
            "ownerId": self.library.user_id,
            "assets": [self.asset_response(a) for a in memory["assets"]],
        }

    def bucket_response(self, assets):
        return {
            "id": [asset["id"] for asset in assets],
            "ownerId": [self.library.user_id for _ in assets],
            "ratio": [round(asset["ratio"], 3) for asset in assets],
            "isFavorite": [asset["is_favorite"] for asset in assets],
            "visibility": ["timeline" for _ in assets],
            "isTrashed": [False for _ in assets],
            "isImage": [not asset["is_video"] for asset in assets],
            "thumbhash": [asset["thumbhash"] for asset in assets],
            # Postgres sends UTC timestamps without an offset.
            "fileCreatedAt": [asset["utc"].isoformat(timespec="milliseconds") for asset in assets],
            "createdAt": [asset["utc"].isoformat(timespec="milliseconds") for asset in assets],
            "localOffsetHours": [asset["offset"] for asset in assets],
            "duration": [self.format_duration(asset) for asset in assets],
            "projectionType": [None for _ in assets],
            "livePhotoVideoId": [asset.get("live_photo_video_id") for asset in assets],
            "stack": [
                [asset["stack_id"], str(asset["stack_count"])]
                if asset.get("stack_id") and not asset.get("stack_child") and asset.get("stack_count", 0) > 1
                else None
                for asset in assets
            ],
            "city": [asset["city"] for asset in assets],
            "country": [asset["country"] for asset in assets],
        }

    def is_shared(self, album):
        return album["owner"] is not self.library.me or bool(album["shared_with"])

    def person_response(self, person):
        return {"id": person["id"], "name": person["name"], "isHidden": False,
                "isFavorite": person["name"] in FAVORITE_PEOPLE, "thumbnailPath": f"/people/{person['id']}.jpeg",
                "birthDate": BIRTH_DATES.get(person["name"]), "updatedAt": "2025-01-01T00:00:00.000Z",
                "color": person["color"]}

    def album_response(self, album):
        def user(u):
            return {"id": u["id"], "name": u["name"], "email": u["email"], "profileImagePath": "",
                    "avatarColor": "primary", "profileChangedAt": "2025-01-01T00:00:00.000Z"}

        def local_as_utc(asset):
            # Immich writes the local time the photo was taken as if it were UTC.
            return asset["local"].isoformat(timespec="milliseconds") + "Z"

        assets = album["assets"]
        me, owner = self.library.me, album["owner"]
        response = {
            "id": album["id"],
            "albumName": album["name"],
            "description": album["description"],
            "albumThumbnailAssetId": assets[0]["id"] if assets else None,
            "assetCount": len(assets),
            "createdAt": "2025-01-01T00:00:00.000Z",
            "updatedAt": "2025-01-01T00:00:00.000Z",
            "hasSharedLink": False,
            "isActivityEnabled": True,
            "order": album["order"],
            "shared": self.is_shared(album),
        }
        if assets:
            newest = max(assets, key=lambda asset: asset["local"])
            response["startDate"] = local_as_utc(min(assets, key=lambda asset: asset["local"]))
            response["endDate"] = local_as_utc(newest)
            response["lastModifiedAssetTimestamp"] = newest["utc"].isoformat(timespec="milliseconds") + "Z"
        if self.legacy_albums:
            response["owner"] = user(owner)
            response["ownerId"] = owner["id"]
            response["assets"] = []
            response["albumUsers"] = [{"user": user(u), "role": "editor"} for u in album["shared_with"]]
        else:
            # The owner first, then the signed-in user if it's someone else's album, then the rest.
            others = [u for u in album["shared_with"] if u is not me]
            members = [owner] + ([me] if owner is not me else []) + others
            response["albumUsers"] = [{"user": user(u), "role": "owner" if u is owner else "editor"}
                                      for u in members]
        return response

    @staticmethod
    def cache_name(asset):
        """What the files made for an asset are called: after its photo, if it has one, as assets can share one."""
        if asset["photo"]:
            return f"photo-{photo_key(asset['photo'])}-{asset['duration_ms'] or 0}"
        return f"asset-{asset['id']}"

    def render_asset(self, out, asset, size):
        ratio = asset["ratio"]
        # Thumbnails are sized by their short side and previews by their long side, as in Immich.
        if asset["photo"]:
            geometry = f"{size}x{size}^" if size == THUMBNAIL_SIZE else f"{size}x{size}"
            subprocess.run([
                "magick", "-define", f"jpeg:size={size * 2}x{size * 2}", str(asset["photo"]), "-auto-orient",
                "-resize", geometry, "-strip", "-quality", "85", str(out),
            ], check=True)
            return
        if size == THUMBNAIL_SIZE:
            w, h = (round(size * ratio), size) if ratio >= 1 else (size, round(size / ratio))
        else:
            w, h = (size, round(size / ratio)) if ratio >= 1 else (round(size * ratio), size)
        big = max(12, round(min(w, h) / 9))
        local = asset["local"]
        title = local.strftime("%b %d, %Y").replace(" 0", " ")
        subtitle = f"{local.strftime('%H:%M')}  ·  #{asset['number']}" + ("  ·  VIDEO" if asset["is_video"] else "")
        subprocess.run([
            "magick", "-size", f"{w}x{h}", f"gradient:{hex_color(asset['top'])}-{hex_color(asset['bottom'])}",
            "-gravity", "center", "-fill", "white", "-font", "Liberation-Sans-Bold",
            "-pointsize", str(big), "-annotate", f"+0-{round(big * 0.5)}", title,
            "-pointsize", str(round(big * 0.55)), "-annotate", f"+0+{round(big * 0.6)}", subtitle,
            "-quality", "85", str(out),
        ], check=True)

    def render_video(self, out, asset):
        """The asset's preview with a running clock, and a beep every second. A real photo gets neither."""
        background = out.with_suffix(".jpg")
        self.render_asset(background, asset, VIDEO_SIZE)
        seconds = asset["duration_ms"] / 1000
        clock = r"%{eif\:t/60\:d}\:%{eif\:mod(t,60)\:d\:2}"
        font = f"fontfile='{CLOCK_FONT}':" if CLOCK_FONT else ""
        sound = "aevalsrc='0.2*sin(2*PI*880*t)*lt(mod(t,1),0.08)':s=44100"
        picture = "scale=trunc(iw/2)*2:trunc(ih/2)*2"
        if asset["photo"]:
            sound = "anullsrc=r=44100:cl=mono"
        else:
            picture += (f",drawtext={font}text='{clock}':fontsize=h/10:fontcolor=white:"
                        "box=1:boxcolor=black@0.4:boxborderw=12:x=(w-tw)/2:y=h*0.78")
        subprocess.run([
            "ffmpeg", "-hide_banner", "-loglevel", "error", "-y",
            "-loop", "1", "-framerate", "10", "-i", str(background),
            "-f", "lavfi", "-i", sound,
            "-t", f"{seconds:.3f}",
            "-vf", picture,
            "-c:v", "libx264", "-preset", "ultrafast", "-tune", "stillimage", "-pix_fmt", "yuv420p", "-g", "20",
            "-c:a", "aac", "-b:a", "64k", "-shortest", "-movflags", "+faststart", "-f", "mp4", str(out),
        ], check=True)
        background.unlink()

    @staticmethod
    def render_face(out, face):
        subprocess.run([
            "magick", str(face), "-auto-orient", "-resize", "256x256^", "-gravity", "center", "-extent", "256x256",
            "-strip", "-quality", "85", str(out),
        ], check=True)

    @staticmethod
    def render_avatar(out, color, text):
        subprocess.run([
            "magick", "-size", "256x256", f"xc:{color}", "-gravity", "center", "-fill", "white",
            "-font", "Liberation-Sans-Bold", "-pointsize", "120", "-annotate", "+0+0", text,
            "-quality", "85", str(out),
        ], check=True)

    def cached(self, file_name, render):
        """Makes a file with render(path) the first time it's asked for, then reuses it."""
        out = self.cache_dir / file_name
        with self.render_locks_guard:
            lock = self.render_locks.setdefault(file_name, threading.Lock())
        with lock:
            if not out.exists():
                temp = out.with_name(f"tmp-{out.name}")
                render(temp)
                temp.replace(out)
        return out

    def send_image(self, name, render):
        body = self.cached(f"{name}.jpg", render).read_bytes()
        self.send_response(HTTPStatus.OK)
        self.send_header("Content-Type", "image/jpeg")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "private, max-age=86400, no-transform")
        self.end_headers()
        self.wfile.write(body)

    def send_file_range(self, path, content_type):
        """Sends a file, or the part asked for with a Range header, as Immich does for videos."""
        body = path.read_bytes()
        size = len(body)
        start, end = 0, size - 1
        requested = self.headers.get("Range")
        if requested:
            match = re.fullmatch(r"bytes=(\d*)-(\d*)", requested.strip())
            if match and match.group(1):
                start = int(match.group(1))
                end = min(int(match.group(2)), size - 1) if match.group(2) else size - 1
            elif match and match.group(2):
                start = max(0, size - int(match.group(2)))
            if not match or start >= size or start > end:
                self.send_response(HTTPStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                self.send_header("Content-Range", f"bytes */{size}")
                self.send_header("Content-Length", "0")
                self.end_headers()
                return
        self.send_response(HTTPStatus.PARTIAL_CONTENT if requested else HTTPStatus.OK)
        self.send_header("Content-Type", content_type)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(end - start + 1))
        if requested:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        self.send_header("Cache-Control", "private, max-age=86400, no-transform")
        self.end_headers()
        try:
            self.wfile.write(body[start:end + 1])
        except (BrokenPipeError, ConnectionResetError):
            pass  # Players drop the connection when they seek.

    def send_json(self, body, status=HTTPStatus.OK):
        data = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def not_found(self):
        self.send_json({"message": "Not found", "statusCode": 404, "error": "Not Found"}, HTTPStatus.NOT_FOUND)

    def log_message(self, format, *args):
        print(f"{self.address_string()} {format % args}", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--port", type=int, default=2283)
    parser.add_argument("--email", default="demo@example.com")
    parser.add_argument("--password", default="password")
    parser.add_argument("--api-key", default="demo-api-key", help="API key accepted via x-api-key header")
    parser.add_argument("--require-header", action="append", default=[], metavar="NAME:VALUE",
                        help="require a custom HTTP header on every /api/* request (repeatable)")
    parser.add_argument("--assets", type=int, default=800, help="how many photos and videos to make up")
    parser.add_argument("--years", type=int, default=3, help="how far back the library goes")
    parser.add_argument("--seed", type=int, default=42, help="same seed, same library")
    parser.add_argument("--delay-ms", type=int, default=0, help="slow every API response down, to see loading states")
    parser.add_argument("--legacy-durations", action="store_true",
                        help="send video durations as H:MM:SS strings, like Immich before v3")
    parser.add_argument("--legacy-albums", action="store_true",
                        help="list albums like Immich before v3: only your own unless shared=true is sent")
    parser.add_argument("--photos", type=Path, metavar="FOLDER",
                        help="show the photos in this folder instead of generated images: its subfolders become "
                             "albums, and its `people` subfolder holds a face for each person, named after them")
    parser.add_argument("--cache-dir", type=Path, default=Path.home() / ".cache" / "mock-immich-server")
    args = parser.parse_args()
    if args.photos and not read_photos(args.photos)[0]:
        parser.error(f"no photos ({', '.join(sorted(PHOTO_TYPES))}) in {args.photos}")

    parsed_headers = []
    for raw_header in args.require_header:
        if ":" not in raw_header:
            parser.error(f"--require-header must be NAME:VALUE, got {raw_header!r}")
        hname, hval = raw_header.split(":", 1)
        parsed_headers.append((hname.strip(), hval.strip()))

    args.cache_dir.mkdir(parents=True, exist_ok=True)
    Handler.library = Library(args.assets, args.seed, args.years, args.photos)
    Handler.email = args.email
    Handler.password = args.password
    Handler.api_key = args.api_key
    Handler.required_headers = parsed_headers
    Handler.delay = args.delay_ms / 1000
    Handler.legacy_durations = args.legacy_durations
    Handler.legacy_albums = args.legacy_albums
    Handler.cache_dir = args.cache_dir

    library = Handler.library
    months = len({asset["local"].strftime("%Y-%m") for asset in library.assets})
    print(f"Mock Immich server on http://0.0.0.0:{args.port} (emulator: http://10.0.2.2:{args.port})")
    print(f"Login: {args.email} / {args.password}  |  API key: {args.api_key}")
    videos = sum(asset["is_video"] for asset in library.assets)
    print(f"Library: {len(library.assets)} assets ({videos} videos) over {months} months and "
          f"{len(library.albums)} albums, images and videos cached in {args.cache_dir}", flush=True)
    if shutil.which("ffmpeg") is None:
        print("ffmpeg isn't installed, so videos won't play", flush=True)
    ThreadingHTTPServer(("0.0.0.0", args.port), Handler).serve_forever()


if __name__ == "__main__":
    main()
