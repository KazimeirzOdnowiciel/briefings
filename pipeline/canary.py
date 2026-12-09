"""08:50 watchdog: silent when today's edition is live, one Telegram warning otherwise.

Checks the LIVE site (feed.json date) rather than local file times, so a run that
rendered but failed to publish is caught too. When everything landed it sends the
phone a web push, if a subscription has been stored.
"""
import datetime
import json
import os
import subprocess
import sys
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import config  # noqa: E402


def live_date():
    try:
        url = f"{config.SITE_URL}feed.json?cb={int(datetime.datetime.now().timestamp() * 1000)}"
        with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "daily-briefing"}), timeout=20) as r:
            return json.loads(r.read().decode()).get("date")
    except Exception as exc:
        return f"unreachable ({type(exc).__name__})"


def state():
    try:
        with open(os.path.join(config.HOME, "state.json"), encoding="utf-8") as fh:
            return json.load(fh)
    except Exception:
        return {}


def telegram(text):
    import tg
    print(f"telegram sent={tg.send_text(text)}")


def finish_nba(today):
    """Late West Coast games end around 07:00 in Warsaw, after the edition was written. Rewrite
    any line that was not final (or missing) with ESPN's final. True when the markdown changed."""
    try:
        import nba_data
        md_path = os.path.join(config.MD_DIR, f"{today}.md")
        md = open(md_path, encoding="utf-8").read()
        md, changes = nba_data.fix_markdown(md, nba_data.collect(today))
    except Exception as exc:
        print(f"nba: check skipped ({type(exc).__name__}: {exc})")
        return False
    if not changes:
        print("nba: every game was final")
        return False
    print("nba: " + "; ".join(changes))
    with open(md_path, "w", encoding="utf-8", newline="\n") as fh:
        fh.write(md)
    return True


def gaps():
    """(stories without article text, stories without a photo) in the rendered feed.json."""
    try:
        with open(os.path.join(config.SITE_DIR, "feed.json"), encoding="utf-8") as fh:
            items = [i for s in json.load(fh)["sections"] for i in s["items"] if i.get("type") == "story" and i.get("url")]
    except Exception:
        return 0, 0
    return sum(1 for i in items if not i.get("body")), sum(1 for i in items if not i.get("image"))


def refresh(today, nba_changed):
    """Re-render when the NBA lines changed or some stories went out without text or a photo:
    the renderer never caches a failed fetch, so a page that was slow or refused at 07:33 is
    tried again now. Republish only if something actually changed."""
    before = gaps()
    if not nba_changed and not any(before):
        return
    py = sys.executable
    md_path = os.path.join(config.MD_DIR, f"{today}.md")
    out_html = os.path.join(config.HOME, "cache", "render-out.html")
    for script, args, timeout in (("render_briefing.py", [md_path, out_html], 600), ("feed_validate.py", [], 60)):
        r = subprocess.run([py, os.path.join(config.CODE, script), *args], capture_output=True, text=True, timeout=timeout)
        if r.returncode != 0:
            print(f"refresh: {script} failed, edition left as published: {(r.stderr or r.stdout)[-300:]}")
            return
    after = gaps()
    print(f"refresh: missing text {before[0]} -> {after[0]}, missing photo {before[1]} -> {after[1]}")
    if not nba_changed and after == before:
        return      # nothing new; the local files match what is live apart from the timestamp
    import publish
    why = ", ".join(w for w, on in (("late NBA finals", nba_changed), ("late article text", after != before)) if on)
    sha = publish.publish(publish.edition_files(today), f"briefing: {today} ({why})")
    print(f"refresh: republished {sha}")


def main():
    today = datetime.date.today().isoformat()
    live = live_date()
    problems = []
    if live != today:
        problems.append(f"⚠️ Today's briefing is not live. The site still shows {live}.")

    if problems:
        log = os.path.join(config.LOG_DIR, f"daily-{today}.log")
        telegram("\n".join(problems) + f"\n\nLog: {log}")
        return 0

    if state().get("incomplete") == today:
        # the usage limit cut this morning's run short; the retry run sends the push with the full edition
        print("canary: edition is incomplete (usage limit); push waits for the retry")
        return 0
    try:
        refresh(today, finish_nba(today))
    except Exception as exc:
        print(f"refresh: skipped ({type(exc).__name__}: {exc})")
    if os.path.exists(config.PUSH_SUB):
        subprocess.run([config.VENV_PY, os.path.join(config.CODE, "send_push.py"),
                        "Daily Briefing", "Today's edition is live. Tap to read."],
                       capture_output=True, text=True, timeout=90)
    print("canary: all good")
    return 0


if __name__ == "__main__":
    sys.exit(main())
