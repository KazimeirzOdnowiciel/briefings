"""Telegram delivery straight through the Bot API.

The bot token and the chat id live in the briefing home (`.telegram_token`, `.telegram_chat`), never in the repo.
Until 2026-12-02 this went through Hermes's `D:\\Deepseek\\tools\\telegram-send.py`; that folder was deleted and
five days of digests were lost, so the pipeline no longer depends on anything outside its own folder.

    python tg.py some text      sends a test message
"""
import html
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import config  # noqa: E402

LIMIT = 4096


def _secret(name):
    with open(os.path.join(config.HOME, name), encoding="utf-8") as fh:
        return fh.read().strip()


def _html(text):
    """Escape for parse_mode=HTML, keeping **bold** (the weekly review uses it)."""
    return re.sub(r"\*\*(.+?)\*\*", r"<b>\1</b>", html.escape(text, quote=False))


def _chunks(text):
    while len(text) > LIMIT - 200:
        cut = text.rfind("\n", 0, LIMIT - 200)
        cut = cut if cut > 0 else LIMIT - 200
        yield text[:cut]
        text = text[cut:].lstrip("\n")
    if text.strip():
        yield text


def _post(method, fields):
    err = ""
    url = f"https://api.telegram.org/bot{_secret('.telegram_token')}/{method}"
    data = urllib.parse.urlencode(fields).encode()
    for attempt in range(3):
        try:
            with urllib.request.urlopen(url, data, timeout=30) as r:
                return json.load(r).get("ok", False), ""
        except urllib.error.HTTPError as exc:
            body = exc.read().decode("utf-8", "replace")[:200]
            if exc.code < 500 and exc.code != 429:
                return False, f"HTTP {exc.code}: {body}"
            err = f"HTTP {exc.code}"
        except (urllib.error.URLError, OSError) as exc:
            err = type(exc).__name__
        time.sleep(5 * (attempt + 1))
    return False, err


def send_text(text, silent=False):
    try:
        chat = _secret(".telegram_chat")
    except OSError as exc:
        print("telegram text failed: no token or chat id in the briefing home:", exc)
        return False
    ok_all = True
    for part in _chunks(text):
        ok, err = _post("sendMessage", {"chat_id": chat, "text": _html(part), "parse_mode": "HTML",
                                        "disable_web_page_preview": "true", "disable_notification": str(silent).lower()})
        if not ok:  # a stray tag can break HTML parsing; plain text always goes through
            ok, err = _post("sendMessage", {"chat_id": chat, "text": part, "disable_web_page_preview": "true", "disable_notification": str(silent).lower()})
        if not ok:
            print("telegram text failed:", err)
        ok_all &= ok
    return ok_all


if __name__ == "__main__":
    print("sent" if send_text(" ".join(sys.argv[1:]) or "test from the briefing pipeline") else "failed")
