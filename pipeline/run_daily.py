"""The morning run (replaces the Hermes 08:00 job).

    python run_daily.py            normal scheduled run; exits early if today is already published
    python run_daily.py --force    run again even if today is published (treats it as a draft)
    python run_daily.py --dry-run  write + render, but do not publish or send anything

Steps, each logged to ~/.briefing/logs/daily-<date>.log:
  1. context    briefing_context.py: workout (Hevy), market tape, Dalamud version, standing prefs
  2. write      headless Claude with WebSearch/WebFetch writes the markdown (one retry on bad output)
  3. render     render_briefing.py -> dated page, index, archive, feeds, edition json, og card
  4. validate   feed_validate.py (the contract the Android app depends on)
  5. publish    publish.py: one commit with only the generated files, then wait until Pages serves it
  6. digest     one line per section to Telegram
Any failure in 1-5 sends one Telegram alert with the step and the log path.
"""
import datetime
import json
import os
import re
import subprocess
import sys
import time
import traceback

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import config  # noqa: E402
import publish  # noqa: E402
import tg  # noqa: E402

PY = sys.executable
STATE = os.path.join(config.HOME, "state.json")
HEADING_RE = re.compile(r"^\*\*(.+?)\*\*\s*$")


class Run:
    def __init__(self, date):
        os.makedirs(config.LOG_DIR, exist_ok=True)
        self.path = os.path.join(config.LOG_DIR, f"daily-{date}.log")
        self.fh = open(self.path, "a", encoding="utf-8")
        self.limit = None      # the UsageLimit that stopped a writer, if one did
        self.missing = []      # sections no writer delivered because of it

    def log(self, *parts):
        line = f"[{datetime.datetime.now():%H:%M:%S}] " + " ".join(str(p) for p in parts)
        print(line, flush=True)
        self.fh.write(line + "\n")
        self.fh.flush()


def sh(cmd, timeout, **kw):
    return subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace",
                          timeout=timeout, cwd=config.CODE, **kw)


def load_state():
    try:
        with open(STATE, encoding="utf-8") as fh:
            return json.load(fh)
    except Exception:
        return {}


def save_state(**kw):
    st = load_state()
    st.update(kw)
    with open(STATE, "w", encoding="utf-8") as fh:
        json.dump(st, fh, indent=1)


def long_date(d):
    return f"{d:%A}, {d.day} {d:%B %Y}"


def _read_md(name):
    with open(os.path.join(config.MD_DIR, name), encoding="utf-8") as fh:
        return fh.read()


def previous_edition(today):
    # a data-only edition (usage limit) has no news to continue from, so look past it
    names = sorted(n for n in os.listdir(config.MD_DIR) if re.fullmatch(r"\d{4}-\d{2}-\d{2}\.md", n)
                   and not is_data_only(_read_md(n)[:2000]))
    if f"{today}.md" in names:
        pick = f"{today}.md"  # a same-day draft: the prompt tells the writer how to treat it
    else:
        older = [n for n in names if n < f"{today}.md"]
        pick = older[-1] if older else None
    if not pick:
        return "(none)", "(no previous edition)"
    with open(os.path.join(config.MD_DIR, pick), encoding="utf-8") as fh:
        return pick[:-3], fh.read()


# sections whose lines are schedules or results, where a link can legitimately come back
REPEATABLE = {"🔜 Coming up", "📅 Tonight", "🏀 NBA", "⚽ Football"}
LINK_RE = re.compile(r"(https?://\S+?)[.,;)]?\s*(?:\(paywall\))?\s*$", re.I)


def recent_stories(today, days=7):
    """{url: (date, headline)} for every story of the last week's editions, today's drafts excluded.

    The writers only see yesterday's edition, so a story from two or three days back came round
    again (seven repeats on 2026-11-27). This list goes into the prompt, and write_group drops
    any story whose link is on it."""
    cutoff = (datetime.date.fromisoformat(today) - datetime.timedelta(days=days)).isoformat()
    skip = {norm(n) for n in REPEATABLE}
    out = {}
    for name in sorted(os.listdir(config.MD_DIR)):
        m = re.fullmatch(r"(\d{4}-\d{2}-\d{2})\.md", name)
        if not m or not cutoff <= m.group(1) < today:
            continue
        section = None
        with open(os.path.join(config.MD_DIR, name), encoding="utf-8") as fh:
            for line in fh:
                line = line.strip()
                head = HEADING_RE.match(line)
                if head:
                    section = norm(head.group(1))
                    continue
                link = LINK_RE.search(line) if line.startswith("- ") and section not in skip else None
                if link:
                    head = re.split(r"\s+[—–]\s+", line[2:], maxsplit=1)[0][:110]
                    out[link.group(1)] = (m.group(1), head, section)
    return out


def recent_listing(recent, names):
    """The prompt's <recently_run> list, for this writer's own sections only (the full week is ~10k tokens)."""
    mine = {norm(n) for n in names}
    rows = sorted((d, h, u) for u, (d, h, sec) in recent.items() if sec in mine)
    return "\n".join(f"- {d} — {h} — {u}" for d, h, u in rows) or "(none)"


def drop_repeats(got, recent):
    """Remove story lines whose link already ran this week. Returns (got, [descriptions])."""
    skip = {norm(n) for n in REPEATABLE}
    dropped = []
    for name, lines in got.items():
        if norm(name) in skip:
            continue
        keep = []
        for line in lines:
            link = LINK_RE.search(line.strip()) if line.lstrip().startswith("- ") else None
            if link and link.group(1) in recent:
                date, head, _section = recent[link.group(1)]
                dropped.append(f'{name}: "{head}" (ran {date})')
                continue
            keep.append(line)
        got[name] = keep
    return got, dropped


# Nine writers research in parallel, each owning a beat, then an editor writes the top block.
# One writer for all fifteen sections skimped (2 Polish stories, no long read); split, each
# beat gets a full research budget and wall time stays the same.
TOP = ["🎯 TL;DR", "🔄 What changed", "🔁 Following"]
GROUPS = [
    ("world", ["🌍 World", "🏛️ Brussels"]),
    ("poland-money", ["🇵🇱 Polska", "🧜‍♀️ Warszawa", "💰 Money"]),
    ("tech-games", ["💻 AI & Tech", "🎮 Games & Dev", "🐉 World of Warcraft Forever"]),
    ("culture", ["🎵 Music", "🎬 Culture", "📌 Long read"]),
    ("football", ["📅 Tonight", "⚽ Football"]),
    ("nba", ["🏀 NBA", "🏎️ F1"]),
    ("science", ["🔬 Science"]),
    ("gaming", ["🕹️ Gaming"]),
    ("agenda", ["🔜 Coming up"]),
]
ORDER = TOP + ["🌍 World", "🇵🇱 Polska", "🧜‍♀️ Warszawa", "💰 Money", "💻 AI & Tech", "🔬 Science", "🎮 Games & Dev",
               "🐉 World of Warcraft Forever", "🕹️ Gaming", "🎵 Music", "🎬 Culture", "🏛️ Brussels",
               "🔜 Coming up", "📅 Tonight", "🏀 NBA", "⚽ Football", "🏎️ F1", "📌 Long read"]
# fewest story lines a section may come back with before its writer is asked once more.
# Games & Dev has none: its beat is quiet most days, and the second attempt (~$0.6, ~2.5 min, on
# 28 Nov, 30 Nov and 1 Dec) only dug up week-old merges and unreviewed PRs to make up the count.
MINIMUM = {"🌍 World": 4, "🇵🇱 Polska": 4, "💰 Money": 4, "💻 AI & Tech": 4, "🕹️ Gaming": 3,
           "🎵 Music": 4, "🎬 Culture": 4, "🏛️ Brussels": 2, "🔬 Science": 4, "🧜‍♀️ Warszawa": 3, "🏎️ F1": 2, "📌 Long read": 1}


def prompt_file(name):
    with open(os.path.join(config.CODE, "prompts", name), encoding="utf-8") as fh:
        return fh.read()


def section_blocks():
    blocks = {}
    for block in re.split(r"\n(?=\*\*[^*\n]+\*\*\n)", "\n" + prompt_file("sections.md")):
        block = block.strip()
        if block:
            blocks[block.splitlines()[0].strip("* ")] = block
    return blocks


def norm(name):
    return re.sub(r"\W+", "", name).lower()


def fill(text, **values):
    for key, value in values.items():
        text = text.replace("{{" + key + "}}", value)
    return text


def split_sections(md):
    """{heading name: [lines]} for every **heading** in md, in order."""
    out, cur = {}, None
    for line in md.splitlines():
        m = HEADING_RE.match(line.strip())
        if m:
            cur = m.group(1).strip()
            out[cur] = []
        elif cur is not None and line.strip():
            out[cur].append(line.rstrip())
    return out


class UsageLimit(RuntimeError):
    """Claude's plan limit ran out: every call fails until it resets, so stop asking.

    2026-11-29 lost its whole edition this way ("You've hit your weekly limit · resets 3pm
    (Europe/Warsaw)"): eighteen calls failed in five seconds and nothing ran again that day."""


LIMIT_RE = re.compile(r"hit your [\w -]*limit|usage limit|limit reached|limit will reset|out of (?:extra )?usage", re.I)
RESET_RE = re.compile(r"resets?\s+(?:at\s+)?(?:(?P<mon>[A-Z][a-z]{2})[a-z]*\.?\s+(?P<day>\d{1,2}),?\s+(?:at\s+)?)?"
                      r"(?P<h>\d{1,2})(?::(?P<m>\d{2}))?\s*(?P<ap>am|pm)", re.I)


def reset_time(text, now):
    """'resets 3pm (Europe/Warsaw)' / 'resets Dec 3, 9:30am' / 'limit reached|1764597600' -> local datetime."""
    epoch = re.search(r"limit reached\|(\d{10})", text)
    if epoch:
        return datetime.datetime.fromtimestamp(int(epoch.group(1)))
    m = RESET_RE.search(text)
    if not m:
        return None
    hour = int(m.group("h")) % 12 + (12 if m.group("ap").lower() == "pm" else 0)
    when = datetime.time(hour, int(m.group("m") or 0))
    if m.group("mon"):
        month = datetime.datetime.strptime(m.group("mon")[:3].title(), "%b").month
        day = datetime.date(now.year + (month < now.month), month, int(m.group("day")))
        return datetime.datetime.combine(day, when)
    at = datetime.datetime.combine(now.date(), when)
    return at if at > now else at + datetime.timedelta(days=1)


def limit_words(limit, now):
    """"Claude's usage limit ran out (it resets at 15:00)" for the page and Telegram."""
    reset = reset_time(str(limit), now)
    if not reset or reset <= now:
        return "Claude's usage limit ran out"
    if reset.date() == now.date():
        return f"Claude's usage limit ran out (it resets at {reset:%H:%M})"
    return f"Claude's usage limit ran out (it resets on {reset.day} {reset:%B} at {reset:%H:%M})"


def retry_at(limit, now):
    """Ten minutes after the limit resets, when that is still today and before 22:00; else None
    (tomorrow's 07:30 run is the retry then)."""
    reset = reset_time(str(limit), now)
    if not reset:
        return None
    at = reset + datetime.timedelta(minutes=10)
    return at if at.date() == now.date() and at.hour < 22 and at > now + datetime.timedelta(minutes=5) else None


def claude(prompt, run, label, tools=True, timeout=30 * 60):
    cmd = [config.CLAUDE, "-p", "--model", config.MODEL]
    cmd += ["--tools", "WebSearch", "WebFetch", "--allowedTools", "WebSearch", "WebFetch"] if tools else ["--tools", ""]
    if tools and config.EFFORT:
        cmd += ["--effort", config.EFFORT]
    cmd += ["--no-session-persistence", "--strict-mcp-config", "--setting-sources", "project", "--output-format", "json"]
    t0 = time.time()
    res = subprocess.run(cmd, input=prompt, capture_output=True, text=True, encoding="utf-8",
                         errors="replace", timeout=timeout, cwd=config.HOME)
    try:
        out = json.loads(res.stdout)
    except Exception:
        said = (res.stderr or res.stdout).strip()
        if LIMIT_RE.search(said):
            raise UsageLimit(said[:300])
        raise RuntimeError(f"{label}: claude exited {res.returncode}: {said[:300]}")
    models = ",".join(m.replace("claude-", "") for m in (out.get("modelUsage") or {}) if "haiku" not in m)
    run.log(f"{label}: {out.get('num_turns')} turns, {time.time() - t0:.0f}s, "
            f"${out.get('total_cost_usd') or 0:.2f}, error={out.get('is_error')}"
            + (f", {models}" if models else ""))
    if out.get("is_error"):
        said = str(out.get("result"))
        if LIMIT_RE.search(said):
            raise UsageLimit(said[:300])
        raise RuntimeError(f"{label}: claude reported an error: " + said[:300])
    return re.sub(r"^```[a-z]*\s*$", "", (out.get("result") or "").strip(), flags=re.M).strip()


MERGE_FLOOR = 3   # never thin a section below this to remove a duplicate


def merge_duplicates(parts, run):
    """The same event written up by two writers (they run in parallel and can't see each other):
    keep it in the section that owns the subject and drop the other copy.

    Matching is by meaning, not words: World is in English and Money in Polish, so one short
    model call with no tools reads the headlines and names the duplicates. Never raises."""
    skip = {norm(n) for n in REPEATABLE | {"📌 Long read"}}
    index, rows = {}, []
    for name, lines in parts.items():
        if norm(name) in skip:
            continue
        for i, line in enumerate(lines):
            if line.lstrip().startswith("- ") and LINK_RE.search(line.strip()):
                sid = f"S{len(index) + 1}"
                index[sid] = (name, i)
                text = re.sub(r"\s*·\s*matters:.*$|\s+https?://\S+\s*$", "", line.strip()[2:])
                rows.append(f"{sid} [{name}] {text[:220]}")
    if len(rows) < 2:
        return parts
    try:
        answer = claude(fill(prompt_file("merge.md"), STORIES="\n".join(rows)), run, "merge", tools=False, timeout=300)
        drop = json.loads(re.search(r"\{.*\}", answer, re.S).group(0)).get("drop", [])
    except Exception as exc:
        run.log("merge skipped:", exc)
        return parts
    gone = {}
    for sid in drop:
        if sid not in index:
            continue
        name, i = index[sid]
        stories = sum(1 for l in parts[name] if l.lstrip().startswith("- ") and LINK_RE.search(l.strip()))
        if stories - len(gone.get(name, set())) <= MERGE_FLOOR:
            run.log(f"merge: kept {sid} in {name}, which is down to {MERGE_FLOOR} stories")
            continue
        gone.setdefault(name, set()).add(i)
        run.log(f"merge: dropped from {name}:", parts[name][i].strip()[2:90])
    return {n: [l for i, l in enumerate(lines) if i not in gone.get(n, set())] for n, lines in parts.items()}


def shortfalls(names, got):
    problems = []
    for name in names:
        lines = [l for l in got.get(name, []) if l.lstrip().startswith("- ")]
        need = MINIMUM.get(name, 0)
        if need and len(lines) < need:
            problems.append(f"{name} has {len(lines)} stories; its rule asks for more. Search harder before settling.")
        if name in MINIMUM and name != "📌 Long read":
            bare = [l for l in lines if re.search(r"https?://", l) and "matters:" not in l]
            if len(bare) > 1:
                problems.append(f"{name}: {len(bare)} story lines lack the mandatory '· matters:' clause.")
        if name == "⚽ Football":
            problems += [f"Football: {g}. List EVERY scorer with the minute." for g in scorer_gaps(lines)]
    return problems


SCORE_LINE = re.compile(r"^-\s*(.+?)\s+(\d{1,2})\s*[-–]\s*(\d{1,2})\s+(.+?)(?:\s+[—–]\s+(.*))?$")
GOAL_MINUTE = re.compile(r"\d{1,3}(?:\+\d+)?'(?:\+\d+')?")


def scorer_gaps(lines):
    """Score lines that name fewer goal minutes than goals were scored, e.g. a 4-0 with one scorer."""
    gaps = []
    for line in lines:
        m = SCORE_LINE.match(line.strip())
        if not m:
            continue
        goals = int(m.group(2)) + int(m.group(3))
        found = len(GOAL_MINUTE.findall(m.group(5) or ""))
        if goals and found < goals:
            gaps.append(f"'{m.group(1)} {m.group(2)}-{m.group(3)} {m.group(4)}' names {found} of {goals} goals")
    return gaps


_FEEDS = {}
_FEEDS_LOCK = __import__("threading").Lock()


def feed_lists(recent, run):
    """Every section's feed headlines, fetched once per run however many writers ask."""
    with _FEEDS_LOCK:
        if "found" not in _FEEDS:
            import feeds
            t0 = time.time()
            try:
                _FEEDS["found"], _FEEDS["failed"] = feeds.collect(skip_links=list(recent or {}))
            except Exception as exc:
                _FEEDS["found"], _FEEDS["failed"] = {}, [f"all feeds ({type(exc).__name__})"]
            run.log(f"feeds: {sum(map(len, _FEEDS['found'].values()))} items for {len(_FEEDS['found'])} sections "
                    f"in {time.time() - t0:.1f}s" + (f"; no answer from {', '.join(_FEEDS['failed'])}" if _FEEDS["failed"] else ""))
        return _FEEDS["found"], _FEEDS["failed"]


def write_group(key, names, base, blocks, run, recent=None):
    import feeds
    # each section's rules plus the code-fed data that belongs to it, so a retry can carry only its own
    data = {n: [] for n in names}
    matches = []
    if "⚽ Football" in names:
        # scorers come from code (ESPN match data), not from whatever a search finds
        try:
            import football_data
            matches = football_data.collect()
            text = football_data.block(matches)
        except Exception as exc:
            text = f"FOOTBALL DATA unavailable this morning ({type(exc).__name__}): find scorers from match reports."
        run.log(text.splitlines()[0], f"({len(text.splitlines()) - 1} matches)")
        data["⚽ Football"].append("<football_data>\n" + text + "\n</football_data>")
    if "📅 Tonight" in names:
        # kick-off and tip-off times come from the fixture APIs, converted to Warsaw time by code
        try:
            import agenda_data
            text = agenda_data.tonight_block(agenda_data.tonight(now=agenda_data.warsaw(
                datetime.datetime.now(datetime.timezone.utc))))
        except Exception as exc:
            text = f"TONIGHT DATA unavailable this morning ({type(exc).__name__}): use the ESPN scoreboards yourself."
        run.log(text.splitlines()[0][:60], f"({len(text.splitlines()) - 1} slots)")
        data["📅 Tonight"].append("<tonight_data>\n" + text + "\n</tonight_data>")
    if "🏀 NBA" in names:
        # the slate, scores and performers come from ESPN's JSON; the writer adds the context
        try:
            import nba_data
            text = nba_data.block(nba_data.collect())
        except Exception as exc:
            text = f"NBA DATA unavailable this morning ({type(exc).__name__}): use the ESPN scoreboard yourself."
        run.log(text.splitlines()[0], f"({len(text.splitlines()) - 1} games)")
        data["🏀 NBA"].append("<nba_data>\n" + text + "\n</nba_data>")
    if "🔜 Coming up" in names:
        # F1 sessions and UEFA nights are known exactly; the writer adds everything else
        try:
            import agenda_data
            text = agenda_data.block(agenda_data.collect())
        except Exception as exc:
            text = f"CALENDAR DATA unavailable this morning ({type(exc).__name__}): check Jolpica and ESPN yourself."
        run.log(text.splitlines()[0][:60], f"({len(text.splitlines()) - 1} entries)")
        data["🔜 Coming up"].append("<calendar_data>\n" + text + "\n</calendar_data>")
    found, failed = feed_lists(recent, run) if any(n in feeds.FEEDS for n in names) else ({}, [])

    def compose(subset):
        """The SECTIONS text for these sections: their rules, their data blocks, their feeds."""
        parts = [blocks[n] for n in subset if n in blocks] + [d for n in subset for d in data.get(n, [])]
        mine = [n for n in subset if n in feeds.FEEDS]
        if mine and found:
            # the feeds named in WHERE TO LOOK, read by code: the writer no longer spends its first turns on them
            domains = {u.split("/")[2] for n in mine for u in feeds.FEEDS[n]}
            parts.append("<feeds>\n" + feeds.block({n: found.get(n, []) for n in mine},
                                                   [f for f in failed if f.split(" ")[0] in domains]) + "\n</feeds>")
        return "\n\n".join(parts)

    feedback, best, todo = "", {}, list(names)
    for attempt in (1, 2):
        prompt = fill(prompt_file("researcher.md"), NAMES=", ".join(todo), SECTIONS=compose(todo),
                      FEEDBACK=feedback, **base)
        prompt = fill(prompt, RECENT=recent_listing(recent or {}, todo))
        try:
            got = split_sections(claude(prompt, run, f"writer[{key}#{attempt}]"))
        except UsageLimit as exc:      # a second attempt would fail the same way
            run.log(f"writer[{key}] stopped by the usage limit:", exc)
            run.limit = exc
            run.missing += [n for n in names if n not in best]
            break
        except Exception as exc:
            run.log(f"writer[{key}] failed:", exc)
            continue
        canon = {norm(n): n for n in todo}  # "🏛 Brussels" and "🏛️ Brussels" are the same section
        got = {canon[norm(n)]: v for n, v in got.items() if norm(n) in canon}
        got, repeats = drop_repeats(got, recent or {})
        if repeats:
            run.log(f"writer[{key}] repeats dropped:", "; ".join(repeats))
        for n, lines in got.items():  # keep the fuller version of each section across attempts
            if len(lines) >= len(best.get(n, [])):  # ties go to the newer, feedback-driven draft
                best[n] = lines
        problems = shortfalls(names, best)
        if not problems:   # a section left out on purpose (Tonight with nothing on) is not a shortfall
            break
        # the second attempt rewrites only what fell short (or never came back), not the whole group:
        # a full redo cost as much as the first draft (Games & Dev alone was short most mornings)
        todo = [n for n in names if any(p.startswith((n, n.split(" ", 1)[-1])) for p in problems)] or list(names)
        run.log(f"writer[{key}] short:", "; ".join(problems), f"-> retrying {', '.join(todo)}")
        feedback = ("\nA FIRST DRAFT OF THESE SECTIONS CAME BACK SHORT. Fix this and return them again in full:\n- "
                    + "\n- ".join(problems) + "\n")
        if repeats:
            feedback += ("These stories already ran earlier this week and were removed; replace them with new ones:\n- "
                         + "\n- ".join(repeats) + "\n")
    if matches and "⚽ Football" in best:
        best["⚽ Football"], patched = patch_scorers(best["⚽ Football"], matches)
        if patched:
            run.log(f"football: filled scorers from ESPN data on {patched} line(s) the writer left short")
        left = scorer_gaps(best["⚽ Football"])
        if left:
            run.log("football: still missing scorers (not in ESPN data):", "; ".join(left))
    return best


def _team_key(name):
    return re.sub(r"[^a-z]", "", name.lower().replace("fc", "").replace(".", ""))


def patch_scorers(lines, matches):
    """Last line of defence: rewrite any short score line from ESPN's goal list, when ESPN has the match."""
    index = {(_team_key(m["home"]), _team_key(m["away"])): m for m in matches if m["scorers_complete"]}
    out, patched = [], 0
    for line in lines:
        m = SCORE_LINE.match(line.strip())
        if m and scorer_gaps([line]):
            hit = index.get((_team_key(m.group(1)), _team_key(m.group(4))))
            if hit:
                surname = lambda s: re.sub(r"^(?:\S+\s+)+(?=\S+ \d)", "", s)  # "Florian Wirtz 60'" -> "Wirtz 60'"
                home = ", ".join(surname(x) for x in hit["home_scorers"])
                away = ", ".join(surname(x) for x in hit["away_scorers"])
                line = f"- {m.group(1)} {m.group(2)} - {m.group(3)} {m.group(4)} — {home or '-'}; {away or '-'}"
                patched += 1
        out.append(line)
    return out, patched


def write_edition(now, context, prev_date, prev_md, run):
    from concurrent.futures import ThreadPoolExecutor
    blocks = section_blocks()
    recent = recent_stories(now.date().isoformat())   # {{RECENT}} stays for write_group to fill per writer
    base = {"DATE_LONG": long_date(now), "TIME": f"{now:%H:%M}",
            "COMMON": fill(prompt_file("common.md"), CONTEXT=context.strip(), PREVIOUS_DATE=prev_date,
                           PREVIOUS=prev_md.strip(), DATE_LONG=long_date(now))}
    with ThreadPoolExecutor(len(GROUPS)) as pool:
        futures = [pool.submit(write_group, k, names, base, blocks, run, recent) for k, names in GROUPS]
        parts = {}
        for f in futures:
            parts.update(f.result())
    # belt and braces: the prompt forbids process notes, this drops any that slip through
    junk = re.compile(r"^\s*(sources?:|note:|i could not|i couldn't)", re.I)
    parts = {n: [l for l in lines if not junk.match(l)] for n, lines in parts.items()}
    # a side that didn't score leaves "— ; Sturm 29'" or "— none; Rabiot 8'": drop the empty half
    if "⚽ Football" in parts:
        parts["⚽ Football"] = [re.sub(r";\s*(?:none|[-–])(?=\.?$|\.\s)", "",
                                       re.sub(r"\s[—–]\s*(?:[-–]|none)?\s*;\s*", " — ", l, flags=re.I), flags=re.I)
                                for l in parts["⚽ Football"]]
    parts = merge_duplicates(parts, run)
    body ="\n\n".join(f"**{n}**\n" + "\n".join(parts[n]) for n in ORDER if n not in TOP and parts.get(n))
    if not body:
        if run.limit:
            return None        # main() falls back to the data-only edition
        raise RuntimeError("every writer failed")

    try:
        top = claude(fill(prompt_file("editor.md"), DATE_LONG=long_date(now), CONTEXT=context.strip(),
                          PREVIOUS_DATE=prev_date, PREVIOUS=prev_md.strip(), BODY=body,
                          TOP_SECTIONS="\n\n".join(blocks[n] for n in TOP)),
                     run, "editor", tools=False, timeout=10 * 60)
    except Exception as exc:   # eight writers' work is not thrown away for want of a TL;DR
        run.log("editor failed, plain top block instead:", exc)
        top = plain_top(now, context, parts)
    return extract_markdown(top.strip() + "\n\n" + body)


def _context_line(context, prefix):
    return next((l.split(":", 1)[1].strip() for l in context.splitlines() if l.startswith(prefix + ":")), "")


def _workout(context):
    return next((l.strip() for l in context.splitlines() if l.strip()[:1] in ("💪", "😴")), "")


def _greeting(now, context):
    workout = _workout(context)
    return [f"Good morning — {long_date(now)}.", ""] + ([workout, ""] if workout else [])


def plain_top(now, context, parts):
    """The top block without the editor: greeting, workout, and the lead headline of the main sections."""
    heads = []
    for name in ("🌍 World", "🇵🇱 Polska", "💰 Money", "💻 AI & Tech"):
        lead = next((l for l in parts.get(name, []) if l.startswith("- ") and LINK_RE.search(l.strip())), None)
        if lead:
            head = re.split(r"\s+[—–]\s+|\s*·\s*matters:", lead[2:], maxsplit=1)[0].strip().rstrip(".")
            heads.append(f"- {head}.")
    return "\n".join(_greeting(now, context) + ["**🎯 TL;DR**"] + heads[:3])


DATA_ONLY = "News is late today"


def is_data_only(md):
    return DATA_ONLY in (md or "")[:2000]


def tonight_lines(games, edition=None, limit=8):
    """Tonight's data lines for the data-only edition: Polish fixtures and the European nights
    first, then the rest in kick-off order, at most `limit` lines."""
    import agenda_data
    block = agenda_data.tonight_block(games, edition).splitlines()[1:]
    first = [l for l in block if l.startswith(("Ekstraklasa", "Poland", "Champions", "Europa", "Conference"))]
    rest = [l for l in block if l not in first]
    keep = set((first + rest)[:limit])
    return [l for l in block if l in keep]


def football_lines(matches):
    """ESPN's finished matches as Football score lines, under league labels."""
    import football_data
    order = list(football_data.LEAGUES.values())
    surname = lambda s: re.sub(r"^(?:\S+\s+)+(?=\S+ \d)", "", s)  # "Florian Wirtz 60'" -> "Wirtz 60'"
    out, group = [], None
    for m in sorted(matches, key=lambda m: order.index(m["competition"]) if m["competition"] in order else 99):
        if m["competition"] != group:
            group = m["competition"]
            out.append(group)
        home = ", ".join(surname(x) for x in m["home_scorers"])
        away = ", ".join(surname(x) for x in m["away_scorers"])
        goals = "; ".join(x for x in (home, away) if x) or "goalless"
        out.append(f"- {m['home']} {m['home_score']} - {m['away_score']} {m['away']} — {goals}")
    return out


def data_edition(now, context, run, retry):
    """The edition when Claude is out of usage before any writer finished: what the data feeds
    know on their own (results, the market tape, the calendar), so the morning still has scores.
    The retry run replaces it once the limit resets."""
    import agenda_data
    import football_data
    import nba_data
    today = now.date().isoformat()
    later = (f"The full briefing follows at about {retry:%H:%M}." if retry
             else "The news sections come back with the next run.")
    out = _greeting(now, context) + [
        "**🎯 TL;DR**",
        f"- {DATA_ONLY}: {limit_words(run.limit, now)}, so this edition carries only results, markets "
        f"and the calendar. {later}", ""]
    tape = _context_line(context, "TAPE")
    if tape:
        out += ["**💰 Money**", f"- {tape}", ""]
    feeds = [("📅 Tonight", lambda: tonight_lines(agenda_data.tonight(today, now=now), today)),
             ("🔜 Coming up", lambda: [agenda_data.line(e) for e in agenda_data.collect(today)]),
             ("🏀 NBA", lambda: [nba_data.line(g) for g in nba_data.collect(today) if g["final"]]),
             ("⚽ Football", lambda: football_lines(football_data.collect()))]
    for name, lines in feeds:
        try:
            got = lines()
        except Exception as exc:
            run.log(f"data edition: {name} skipped:", exc)
            continue
        if got:
            out += [f"**{name}**"] + got + [""]
    return "\n".join(out).strip() + "\n"


def extract_markdown(text):
    text = re.sub(r"^```[a-z]*\s*$", "", text.strip(), flags=re.M).strip()
    lines = text.splitlines()
    for i, line in enumerate(lines):
        if line.strip().lower().startswith("good morning"):
            return "\n".join(lines[i:]).strip() + "\n"
    return text + "\n"


def check(md, now):
    """Problems that would break the page or betray a bad run. Empty list = fine."""
    lines = [l.strip() for l in md.splitlines() if l.strip()]
    problems = []
    if not lines or not lines[0].lower().startswith("good morning"):
        problems.append("the first line must be the greeting starting 'Good morning'")
    elif str(now.day) not in lines[0] or now.strftime("%B") not in lines[0]:
        problems.append(f"the greeting must carry today's date, {long_date(now)}")
    heads = [l for l in lines if HEADING_RE.match(l)]
    if len(heads) < 8:
        problems.append(f"only {len(heads)} section headings (**emoji Name**); expected at least 8")
    links = sum(1 for l in lines if l.startswith("- ") and re.search(r"https?://\S+", l))
    if links < 25:
        problems.append(f"only {links} story lines end with a source URL; expected 25 or more")
    no_matters = [l for l in lines if l.startswith("- ") and re.search(r"https?://", l) and "matters:" not in l
                  and not re.search(r"\d+\s*-\s*\d+", l)]
    if len(no_matters) > 6:
        problems.append(f"{len(no_matters)} story lines are missing the mandatory '· matters:' clause")
    return problems


def digest(md):
    lines = [l.strip() for l in md.splitlines() if l.strip()]
    out = [lines[0]]
    if len(lines) > 1 and lines[1][:1] in "💪😴":
        out.append(lines[1])
    cur, firsts = None, {}
    for line in lines:
        m = HEADING_RE.match(line)
        if m:
            cur = m.group(1).strip()
            firsts.setdefault(cur, None)
        elif cur and line.startswith("- ") and firsts.get(cur) is None:
            text = re.sub(r"\s*https?://\S+.*$", "", line[2:])
            text = re.split(r"\s+[—–]\s+|\s*·\s*matters:", text)[0].strip().rstrip(".")
            words = text.split()
            firsts[cur] = " ".join(words[:9]) + ("…" if len(words) > 9 else "")
    out += [f"{name}: {first}" for name, first in firsts.items() if first]
    out.append(config.SITE_URL)
    return "\n".join(out)[:3900]


def main(argv):
    force, dry = "--force" in argv, "--dry-run" in argv
    now = datetime.datetime.now()
    today = now.date().isoformat()
    run = Run(today)
    run.log(f"=== morning run {today} force={force} dry={dry}")
    if not force and not dry and load_state().get("last_published") == today:
        run.log("already published today; use --force to run again")
        return 0

    step = "context"
    try:
        r = sh([PY, os.path.join(config.CODE, "briefing_context.py")], 120)
        context = r.stdout.strip()
        run.log("context:\n  " + context.replace("\n", "\n  "))

        step = "write"
        prev_date, prev_md = previous_edition(today)
        run.log("previous edition:", prev_date)
        md = write_edition(now, context, prev_date, prev_md, run)
        retry = None
        md_path = os.path.join(config.MD_DIR, f"{today}.md")
        if run.limit and not run.missing:   # it only cut a second attempt short; every section is there
            run.log("usage limit reached after every section was written; carrying on:", run.limit)
            run.limit = None
        if run.limit:
            retry = None if dry else retry_at(run.limit, now)
            run.log(f"usage limit: {run.limit} | sections missing: {', '.join(run.missing) or 'none'} "
                    f"| retry: {retry or 'none'}")
            if md is None and os.path.exists(md_path) and not is_data_only(_read_md(f"{today}.md")):
                run.log("kept the edition an earlier run published today; it has more than the data feeds")
                return 0 if dry else limit_followup(run, now, retry, None)
            if md is None:
                md = data_edition(now, context, run, retry)
                run.log("data-only edition: no writer finished before the limit")
        try:  # a score the writer got wrong, or a game it left out, is corrected from ESPN
            import nba_data
            md, fixed = nba_data.fix_markdown(md, nba_data.collect(today))
            if fixed:
                run.log("nba: corrected from ESPN:", "; ".join(fixed))
        except Exception as exc:
            run.log("nba check skipped:", exc)
        try:  # F1 sessions and UEFA nights the agenda writer dropped
            import agenda_data
            md, added = agenda_data.fix_markdown(md, agenda_data.collect(today))
            if added:
                run.log("agenda: added from data:", "; ".join(added))
        except Exception as exc:
            run.log("agenda check skipped:", exc)
        problems = [] if is_data_only(md) else check(md, now)
        if problems:
            heads = sum(1 for l in md.splitlines() if HEADING_RE.match(l.strip()))
            if heads < 4 or not md.lower().startswith("good morning"):
                raise RuntimeError("writer output unusable: " + "; ".join(problems))
            run.log("publishing a thinner edition despite:", "; ".join(problems))

        with open(md_path, "w", encoding="utf-8", newline="\n") as fh:
            fh.write(md)
        run.log(f"wrote {md_path} ({len(md)} chars)")

        step = "render"
        out_html = os.path.join(config.HOME, "cache", "render-out.html")
        r = sh([PY, os.path.join(config.CODE, "render_briefing.py"), md_path, out_html], 600)
        run.log("render:", (r.stdout or "").strip().replace("\n", " | ")[-600:])
        if r.returncode != 0:
            raise RuntimeError("render failed: " + (r.stderr or r.stdout).strip()[-400:])

        step = "validate"
        r = sh([PY, os.path.join(config.CODE, "feed_validate.py")], 60)
        run.log("validate:", r.stdout.strip().replace("\n", " | "))
        if r.returncode != 0:
            raise RuntimeError("feed.json breaks the app contract: " + r.stdout.strip()[:400])

        if dry:
            run.log("dry run: stopping before publish")
            return 0

        step = "publish"
        sha = publish.publish(publish.edition_files(today), f"briefing: {today}")
        live = publish.wait_live(today)
        run.log(f"published {sha}, live={live}")
        if run.limit:   # last_published stays put, so the retry run goes ahead
            save_state(incomplete=today, last_commit=sha)
        else:
            save_state(last_published=today, last_commit=sha, model=config.MODEL)
    except Exception as exc:
        run.log(f"FAILED at {step}: {exc}\n{traceback.format_exc()}")
        if not dry:
            tg.send_text(f"⚠️ Briefing failed at step '{step}': {str(exc)[:300]}\n\nLog: {run.path}")
        return 1

    if run.limit:
        return limit_followup(run, now, retry, md)

    step = "digest"
    run.log("telegram digest sent:", tg.send_text(digest(md)))
    if load_state().get("incomplete") == today:   # the canary held this morning's push back for this
        push("The full edition is in. Tap to read.")
        save_state(incomplete=None)
        run.log("push sent: the full edition replaced this morning's incomplete one")

    run.log("=== done")
    return 0


def push(text):
    if os.path.exists(config.PUSH_SUB):
        subprocess.run([config.VENV_PY, os.path.join(config.CODE, "send_push.py"), "Daily Briefing", text],
                       capture_output=True, text=True, timeout=90)


def schedule_retry(at, run):
    """Book a one-off \\Briefing\\Retry task that runs this script again at `at` (replacing any earlier
    booking). Same launcher as the morning task; wakes the PC. Returns True when it is booked."""
    pyw = os.path.join(os.path.dirname(sys.executable), "pythonw.exe")
    if not os.path.exists(pyw):
        pyw = sys.executable
    task = os.path.join(config.CODE, "task.py")
    ps = (f"$a = New-ScheduledTaskAction -Execute '{pyw}' -Argument '\"{task}\" run_daily.py' "
          f"-WorkingDirectory '{config.CODE}'; "
          f"$t = New-ScheduledTaskTrigger -Once -At ([datetime]'{at:%Y-%m-%dT%H:%M:%S}'); "
          "$s = New-ScheduledTaskSettingsSet -WakeToRun -StartWhenAvailable "
          "-ExecutionTimeLimit (New-TimeSpan -Hours 1); "
          "Register-ScheduledTask -TaskPath '\\Briefing\\' -TaskName 'Retry' -Action $a -Trigger $t "
          "-Settings $s -Force | Out-Null")
    try:
        r = subprocess.run(["powershell", "-NoProfile", "-NonInteractive", "-Command", ps],
                           capture_output=True, text=True, timeout=90)
        ok = r.returncode == 0
        run.log(f"retry booked for {at:%H:%M}" if ok else f"retry booking failed: {(r.stderr or r.stdout).strip()[:300]}")
        return ok
    except Exception as exc:
        run.log("retry booking failed:", exc)
        return False


def limit_followup(run, now, retry, md):
    """After a run the usage limit cut short: book the retry and say what happened on Telegram.
    md is what went out (None when an earlier, fuller edition was kept)."""
    booked = schedule_retry(retry, run) if retry else False
    if md is None:
        what = "This morning's earlier edition stays up."
    elif is_data_only(md):
        what = "Published results, markets and the calendar only."
    else:
        what = "Published without " + ", ".join(run.missing) + "." if run.missing else "Published in full."
    if booked:
        then = f"The full briefing runs again at {retry:%H:%M}."
    elif retry:
        then = f"Booking the {retry:%H:%M} retry failed; run python run_daily.py after the reset."
    else:
        then = "Tomorrow's 07:30 run tries again."
    text = f"⏸️ {limit_words(run.limit, now)}. {what} {then}"
    if md and not is_data_only(md):
        text += "\n\n" + digest(md)
    run.log("telegram limit notice sent:", tg.send_text(text))
    run.log("=== done (usage limit)")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
