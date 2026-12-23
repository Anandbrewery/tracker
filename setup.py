"""Ask for the VamoSys share link and pickup stop, check them, save config.json.

Usage: python setup.py
"""
import base64
import json
import re
from urllib.parse import parse_qs, urlparse

from tracker import CONFIG, describe, fetch_bus

API_URL = "https://gpsvtsprobend.vamosys.com/v2/getSelectedVehicleLocationV2"
DEFAULTS = {"pickup_lat": None, "pickup_lng": None, "poll_seconds": 10, "stale_after_seconds": 180}


def parse_share_link(link):
    """Turn a share link into the request payload the tracking page sends."""
    url = urlparse(link.strip())
    match = re.fullmatch(r"/shareLinkForMultipleVehicles/([^/]+)/?", url.path)
    if url.hostname != "gpsvtspro.vamosys.com" or not match:
        raise ValueError("this is not a gpsvtspro.vamosys.com share link")
    query = parse_qs(url.query)
    if "key" not in query or "group" not in query:
        raise ValueError("the link is incomplete (key or group is missing); copy all of it")
    try:
        user_id = base64.b64decode(query["key"][0], validate=True).decode()
    except ValueError:
        raise ValueError("the key in the link is damaged; copy the link again") from None
    return {"vehicleList": [match[1]], "userId": user_id, "group": query["group"][0]}


def parse_coordinates(text):
    """Read 'lat, lng' as copied from Google Maps."""
    match = re.fullmatch(r"\(?\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*\)?", text.strip())
    if not match:
        raise ValueError("enter two numbers like 12.8406, 80.1534")
    lat, lng = float(match[1]), float(match[2])
    if abs(lat) > 90 or abs(lng) > 180:
        raise ValueError("those coordinates are out of range")
    return lat, lng


def main():
    cfg = dict(DEFAULTS)
    if CONFIG.exists():
        cfg.update(json.loads(CONFIG.read_text(encoding="utf-8")))
    cfg["url"] = API_URL

    while True:
        try:
            cfg["payload"] = parse_share_link(input("Paste your bus share link: "))
            bus = fetch_bus(cfg)
            break
        except (OSError, ValueError, KeyError, TypeError) as e:
            print(f"  Could not use that link: {e}\n")
    print(f"  Found bus {bus['reg']} at {bus['address']}\n")

    while True:
        saved = cfg["pickup_lat"] is not None and cfg["pickup_lng"] is not None
        hint = f" [Enter keeps {cfg['pickup_lat']}, {cfg['pickup_lng']}]" if saved else ""
        text = input(f"Pickup stop coordinates from Google Maps{hint}: ")
        if saved and not text.strip():
            break
        try:
            cfg["pickup_lat"], cfg["pickup_lng"] = parse_coordinates(text)
            break
        except ValueError as e:
            print(f"  {e}\n")

    CONFIG.write_text(json.dumps(cfg, indent=2) + "\n", encoding="utf-8")
    print(f"\nSaved. {describe(bus, cfg)}\nNow run: python tracker.py")


if __name__ == "__main__":
    try:
        main()
    except (KeyboardInterrupt, EOFError):
        print("\nSetup cancelled, nothing was saved.")
