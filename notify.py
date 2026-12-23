"""Send phone notifications through ntfy (https://ntfy.sh).

Usage: python notify.py     show your private topic and send a test notification
"""
import json
import secrets
import ssl
import urllib.request

import certifi

from tracker import CONFIG

NTFY_URL = "https://ntfy.sh"
# certifi, because an expired root in the Windows store can break ntfy's chain.
TLS = ssl.create_default_context(cafile=certifi.where())


def get_topic(cfg):
    """Return the ntfy topic, creating a random one on first use.

    Anyone who knows the topic can read the alerts, so it must be unguessable.
    """
    if not cfg.get("ntfy_topic"):
        cfg["ntfy_topic"] = "bus-" + secrets.token_hex(12)
        CONFIG.write_text(json.dumps(cfg, indent=2) + "\n", encoding="utf-8")
    return cfg["ntfy_topic"]


def send(cfg, title, message, priority=4):
    """Send one notification. Priority 5 is the most urgent, 3 is normal."""
    body = {"topic": get_topic(cfg), "title": title, "message": message,
            "priority": priority, "tags": ["bus"]}
    req = urllib.request.Request(
        NTFY_URL,
        data=json.dumps(body).encode(),
        headers={"Content-Type": "application/json"},
    )
    with urllib.request.urlopen(req, timeout=15, context=TLS) as resp:
        return json.load(resp)


if __name__ == "__main__":
    config = json.loads(CONFIG.read_text(encoding="utf-8"))
    print(f"Subscribe to this topic in the ntfy app: {get_topic(config)}")
    send(config, "Test alert", "Notifications are working.")
    print("Test notification sent.")
