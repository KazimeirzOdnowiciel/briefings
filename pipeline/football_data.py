"""Every finished football match of the last day, with ALL goal scorers, from ESPN's JSON.

The football writer gets this as authoritative data, so scorers come from code, not from
whatever round-up a search happens to find. run_daily.py then checks that each score line
names as many goals as the score has.

    python football_data.py            print the block the writer receives

Ekstraklasa is not in ESPN (HTTP 400 for soccer/pol.1), so it comes from ekstraklasa.org: the
fixtures page and each match page embed their data in the Next.js payload (self.__next_f.push),
including every goal with its scorer, minute and the side it counts for (own goals included).
"""
import datetime
import json
import re
import sys
import urllib.request
from concurrent.futures import ThreadPoolExecutor

API = "https://site.api.espn.com/apis/site/v2/sports/soccer/{league}/{what}"
UA = {"User-Agent": "Mozilla/5.0 (compatible; daily-briefing)"}
LEAGUES = {
    "eng.1": "Premier League", "esp.1": "La Liga", "ita.1": "Serie A", "ger.1": "Bundesliga", "fra.1": "Ligue 1",
    "uefa.champions": "Champions League", "uefa.europa": "Europa League", "uefa.europa.conf": "Conference League",
    "uefa.nations": "Nations League", "fifa.worldq.uefa": "World Cup qualifying (UEFA)",
    "uefa.euroq": "Euro qualifying", "fifa.friendly": "Friendlies",
}


def _get(league, what, query=""):
    url = API.format(league=league, what=what) + query
    with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=20) as r:
        return json.load(r)


def _goal_label(event):
    """'Kaprálik 90'+5'' with (pen) / (og) where it applies."""
    kind = (event.get("type") or {}).get("text", "").lower()
    who = (event.get("participants") or [{}])[0].get("athlete", {}).get("displayName", "?")
    minute = (event.get("clock") or {}).get("displayValue", "").strip()
    tag = " (og)" if "own" in kind else " (pen)" if "penalty" in kind else ""
    return f"{who} {minute}{tag}".strip()


def _minute(event):
    """"90'+3'" -> 90.03, for putting goals in order."""
    nums = [int(n) for n in re.findall(r"\d+", (event.get("clock") or {}).get("displayValue", ""))] or [0]
    return nums[0] + (nums[1] / 100 if len(nums) > 1 else 0)


def _match(league, event):
    comp = event["competitions"][0]
    if not comp["status"]["type"].get("completed"):
        return None
    sides = {c["homeAway"]: c for c in comp["competitors"]}
    home, away = sides["home"], sides["away"]
    hn, an = home["team"]["displayName"], away["team"]["displayName"]
    try:
        summary = _get(league, "summary", f"?event={event['id']}")
        goals = [k for k in summary.get("keyEvents", []) if k.get("scoringPlay")]
    except Exception:
        goals = None
    scorers = {hn: [], an: []}
    timeline, h, a = [], 0, 0
    for g in sorted(goals or [], key=_minute):
        # an own goal is credited to the team that benefits, which is how ESPN lists it
        team = (g.get("team") or {}).get("displayName")
        scorers.setdefault(team, []).append(_goal_label(g))
        h, a = h + (team == hn), a + (team == an)
        timeline.append(f"{_goal_label(g)} {h}-{a}")
    return {
        "competition": LEAGUES[league],
        "kickoff": event.get("date"),
        "home": hn, "away": an,
        "home_score": int(home.get("score") or 0), "away_score": int(away.get("score") or 0),
        "home_scorers": scorers.get(hn, []), "away_scorers": scorers.get(an, []),
        "timeline": timeline,
        "scorers_complete": goals is not None
        and len(scorers.get(hn, [])) == int(home.get("score") or 0)
        and len(scorers.get(an, [])) == int(away.get("score") or 0),
    }


EK = "https://www.ekstraklasa.org"
EK_UA = {"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131 Safari/537.36"}
_PUSH = re.compile(r'self\.__next_f\.push\(\[1,("(?:[^"\\]|\\.)*")\]\)')


def _ek_payload(path):
    """The page's React Server Components payload as one string (that is where the match data lives)."""
    req = urllib.request.Request(EK + path, headers=EK_UA)
    with urllib.request.urlopen(req, timeout=20) as r:
        html = r.read().decode("utf-8", "replace")
    return "".join(json.loads(m.group(1)) for m in _PUSH.finditer(html))


def _ek_objects(text, head):
    """Every JSON object in `text` that starts with the regex `head`."""
    dec, out = json.JSONDecoder(), []
    for x in re.finditer(head, text):
        try:
            out.append(dec.raw_decode(text, x.start())[0])
        except ValueError:
            pass
    return out


def _ek_match(m):
    hn, an = m["homeTeam"]["name"], m["awayTeam"]["name"]
    hs, as_ = int(m.get("homeScore") or 0), int(m.get("awayScore") or 0)
    try:
        events = _ek_objects(_ek_payload(f"/mecz/{m['matchId']}/mecz/przeglad/"), r'\{"matchId":"[0-9a-f-]+","eventId"')
        goals = list({e["eventId"]: e for e in events if e.get("eventType") == "goal"}.values())
    except Exception:
        goals = None
    scorers = {"home": [], "away": []}
    timeline, h, a = [], 0, 0
    for g in sorted(goals or [], key=lambda e: (e.get("period") or 0, e.get("minute") or 0)):
        sub = g.get("eventSubtype") or ""
        tag = " (og)" if sub == "own_goal" else " (pen)" if sub == "penalty_goal" else ""
        label = f"{g.get('personMatchName') or g.get('personLastName') or '?'} {g.get('matchTimeStr') or ''}{tag}".strip()
        side = g.get("teamType")  # the side the goal counts for, as with ESPN
        if side not in scorers:
            continue
        scorers[side].append(label)
        h, a = h + (side == "home"), a + (side == "away")
        timeline.append(f"{label} {h}-{a}")
    return {
        "competition": "Ekstraklasa",
        "kickoff": m.get("matchDatetime"),
        "home": hn, "away": an, "home_score": hs, "away_score": as_,
        "home_scorers": scorers["home"], "away_scorers": scorers["away"],
        "timeline": timeline,
        "scorers_complete": goals is not None and (len(scorers["home"]), len(scorers["away"])) == (hs, as_),
    }


def ek_matches(offsets=(0,)):
    """Ekstraklasa match objects of the round /terminarz shows now plus the rounds at `offsets`
    from it (-1 = the one before, 1 = the next): the page moves on once a round is over, so a
    match on either side of that switch would otherwise be missed. Raises if the page fails."""
    text = _ek_payload("/terminarz")
    texts = [text]
    found = re.search(r'"round","kolejka-(\d+)"', text)
    season = re.search(r'"season","([0-9]{4}-[0-9]{4})"', text)
    for off in offsets:
        if off and found and season and int(found.group(1)) + off >= 1:
            try:
                texts.append(_ek_payload(f"/terminarz/{season.group(1)}/kolejka-{int(found.group(1)) + off}"))
            except Exception:
                pass
    matches = {}
    for t in texts:
        for m in _ek_objects(t, r'\{"matchId":"[0-9a-f-]+","seasonId"'):
            matches[m["matchId"]] = m
    return list(matches.values())


def ekstraklasa(now, since):
    """Finished Ekstraklasa matches that kicked off between `since` and `now`."""
    try:
        found = ek_matches((0, -1))
    except Exception:
        return []
    picked = {}
    for m in found:
        try:
            kick = datetime.datetime.fromisoformat(m["matchDatetime"])
        except Exception:
            continue
        if m.get("status") == "played" and since <= kick <= now:
            picked[m["matchId"]] = m
    with ThreadPoolExecutor(6) as pool:
        return list(pool.map(_ek_match, sorted(picked.values(), key=lambda m: m["matchDatetime"])))


def collect(now=None, hours=30):
    """Finished matches whose kickoff falls in the last `hours`."""
    now = now or datetime.datetime.now(datetime.timezone.utc)
    days = sorted({(now - datetime.timedelta(days=d)).strftime("%Y%m%d") for d in (0, 1)})
    jobs = []
    for league in LEAGUES:
        for day in days:
            try:
                for ev in _get(league, "scoreboard", f"?dates={day}").get("events", []):
                    jobs.append((league, ev))
            except Exception:
                continue
    since = now - datetime.timedelta(hours=hours)
    seen, out = set(), []
    with ThreadPoolExecutor(8) as pool:
        for m in pool.map(lambda j: _match(*j), jobs):
            if not m or (m["home"], m["away"]) in seen:
                continue
            try:
                kick = datetime.datetime.fromisoformat(m["kickoff"].replace("Z", "+00:00"))
                if kick < since or kick > now:
                    continue
            except Exception:
                pass
            seen.add((m["home"], m["away"]))
            out.append(m)
    try:
        out += ekstraklasa(now, since)
    except Exception:
        pass
    return out


def block(matches):
    """The text the football writer receives."""
    if not matches:
        return "FOOTBALL DATA: ESPN and ekstraklasa.org list no finished matches in the last 30 hours."
    lines = ["FOOTBALL DATA (ESPN, plus ekstraklasa.org for Ekstraklasa; authoritative: every finished match of the last 30 h, with every goal; 'in order' gives the running score after each goal, home first, so take any comeback or lead from it):"]
    for m in matches:
        hs = ", ".join(m["home_scorers"]) or "-"
        as_ = ", ".join(m["away_scorers"]) or "-"
        flag = "" if m["scorers_complete"] else "  [scorer list incomplete: complete it from the match report]"
        order = f" | in order: {', '.join(m['timeline'])}" if m.get("timeline") else ""
        lines.append(f"{m['competition']} | {m['home']} {m['home_score']} - {m['away_score']} {m['away']} | "
                     f"{m['home']}: {hs} | {m['away']}: {as_}{order}{flag}")
    return "\n".join(lines)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    print(block(collect()))
