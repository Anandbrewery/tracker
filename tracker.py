"""Step 2: print the bus's live location and its distance from the pickup stop.

Usage: python tracker.py          keep checking until Ctrl+C
       python tracker.py --once   check once and exit
"""
import json
import math
import sys
import time
import urllib.request
from pathlib import Path

CONFIG = Path(__file__).with_name("config.json")


def distance_m(lat1, lng1, lat2, lng2):
    """Straight-line (haversine) distance in metres."""
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp, dl = p2 - p1, math.radians(lng2 - lng1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * 6371000 * math.asin(math.sqrt(a))


def fetch_bus(cfg):
    req = urllib.request.Request(
        cfg["url"],
        data=json.dumps(cfg["payload"]).encode(),
        headers={"Content-Type": "application/json"},
    )
    with urllib.request.urlopen(req, timeout=15) as resp:
        body = json.load(resp)
    if not body.get("data"):
        raise ValueError(f"no bus data returned (error: {body.get('error')})")
    d = body["data"][0]
    return {
        "reg": d["regNo"],
        "lat": float(d["latitude"]),
        "lng": float(d["longitude"]),
        "speed": d["speed"],
        "ignition": d["ignitionStatus"],
        "address": d["address"],
        # Epoch time: "lastSeen" is a 12-hour clock without AM/PM, so ambiguous.
        "age": max(0, time.time() - d["date"] / 1000),
    }


def describe(bus, cfg):
    if cfg["pickup_lat"] is None or cfg["pickup_lng"] is None:
        dist = "pickup not set"
    else:
        metres = distance_m(cfg["pickup_lat"], cfg["pickup_lng"], bus["lat"], bus["lng"])
        dist = f"{metres:.0f} m away"
    stale = "  ** OLD GPS DATA **" if bus["age"] > cfg["stale_after_seconds"] else ""
    return (
        f"{time.strftime('%H:%M:%S')}  {bus['reg']}  {dist}  {bus['speed']} km/h  "
        f"ignition {bus['ignition']}  GPS {bus['age']:.0f}s old{stale}  "
        f"({bus['lat']}, {bus['lng']}) {bus['address']}"
    )


def main():
    cfg = json.loads(CONFIG.read_text(encoding="utf-8"))
    once = "--once" in sys.argv
    while True:
        try:
            print(describe(fetch_bus(cfg), cfg), flush=True)
        except (OSError, ValueError, KeyError, TypeError) as e:
            print(f"{time.strftime('%H:%M:%S')}  could not read bus: {e!r}", flush=True)
            if once:
                sys.exit(1)
        if once:
            return
        time.sleep(cfg["poll_seconds"])


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
