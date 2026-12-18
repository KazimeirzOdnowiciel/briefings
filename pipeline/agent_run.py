"""Antigravity / T3 Code agent bridge for the daily briefing and weekly review.

Reuses all deterministic steps from run_daily.py / run_weekly.py (context, feeds,
authoritative ESPN/Ekstraklasa/agenda data, repeat dropping, scorer patching,
rendering, feed validation, GitHub Pages publishing, Telegram digest), while
leaving all LLM writing, cross-section deduplication, and editing to the active
T3 Code agent instead of `claude -p`.

Commands:
    python agent_run.py prepare [--force] [--date YYYY-MM-DD]
    python agent_run.py check-drafts [--date YYYY-MM-DD]
    python agent_run.py prepare-editor [--drop S1,S2,...] [--date YYYY-MM-DD]
    python agent_run.py finalize [--top-file PATH] [--dry-run] [--date YYYY-MM-DD]
    python agent_run.py weekly-prepare
    python agent_run.py weekly-send PATH [--print]
"""
import argparse
import datetime
import json
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import config  # noqa: E402
import publish  # noqa: E402
import run_daily  # noqa: E402
import run_weekly  # noqa: E402
import tg  # noqa: E402

AGENT_DIR = os.path.join(config.HOME, "agent")
DEFAULT_MODEL = os.environ.get("BRIEFING_AGENT_MODEL", "gemini-helium")


def _today(arg_date=None):
    if arg_date:
        return datetime.date.fromisoformat(arg_date)
    return datetime.date.today()


def _work_dir(day_str):
    return os.path.join(AGENT_DIR, day_str)


def _load_json(path):
    with open(path, encoding="utf-8") as fh:
        return json.load(fh)


def _save_json(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as fh:
        json.dump(data, fh, indent=2, ensure_ascii=False)


def _save_text(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as fh:
        fh.write(text)


def _collect_group_data(names, now, run):
    """Fetch authoritative code-fed data blocks for a group's sections."""
    data = {n: [] for n in names}
    matches = []
    if "⚽ Football" in names:
        try:
            import football_data
            matches = football_data.collect()
            text = football_data.block(matches)
        except Exception as exc:
            text = f"FOOTBALL DATA unavailable this morning ({type(exc).__name__}): find scorers from match reports."
        run.log(text.splitlines()[0], f"({len(text.splitlines()) - 1} matches)")
        data["⚽ Football"].append("<football_data>\n" + text + "\n</football_data>")
    if "📅 Tonight" in names:
        try:
            import agenda_data
            text = agenda_data.tonight_block(agenda_data.tonight(now=agenda_data.warsaw(
                datetime.datetime.now(datetime.timezone.utc))))
        except Exception as exc:
            text = f"TONIGHT DATA unavailable this morning ({type(exc).__name__}): use the ESPN scoreboards yourself."
        run.log(text.splitlines()[0][:60], f"({len(text.splitlines()) - 1} slots)")
        data["📅 Tonight"].append("<tonight_data>\n" + text + "\n</tonight_data>")
    if "🏀 NBA" in names:
        try:
            import nba_data
            text = nba_data.block(nba_data.collect())
        except Exception as exc:
            text = f"NBA DATA unavailable this morning ({type(exc).__name__}): use the ESPN scoreboard yourself."
        run.log(text.splitlines()[0], f"({len(text.splitlines()) - 1} games)")
        data["🏀 NBA"].append("<nba_data>\n" + text + "\n</nba_data>")
    if "🔜 Coming up" in names:
        try:
            import agenda_data
            text = agenda_data.block(agenda_data.collect())
        except Exception as exc:
            text = f"CALENDAR DATA unavailable this morning ({type(exc).__name__}): check Jolpica and ESPN yourself."
        run.log(text.splitlines()[0][:60], f"({len(text.splitlines()) - 1} entries)")
        data["🔜 Coming up"].append("<calendar_data>\n" + text + "\n</calendar_data>")
    return data, matches


def cmd_prepare(args):
    day = _today(args.date)
    today = day.isoformat()
    now = datetime.datetime.combine(day, datetime.datetime.now().time()) if args.date else datetime.datetime.now()
    run = run_daily.Run(today)
    run.log(f"=== agent prepare {today} force={args.force}")

    if not args.force and run_daily.load_state().get("last_published") == today:
        run.log("already published today; use --force to run again")
        print(json.dumps({"skip": True, "reason": "already published", "date": today}))
        return 0

    work = _work_dir(today)
    prompts_dir = os.path.join(work, "prompts")
    drafts_dir = os.path.join(work, "drafts")
    os.makedirs(prompts_dir, exist_ok=True)
    os.makedirs(drafts_dir, exist_ok=True)

    r = run_daily.sh([run_daily.PY, os.path.join(config.CODE, "briefing_context.py")], 120)
    context = r.stdout.strip()
    run.log("context:\n  " + context.replace("\n", "\n  "))

    prev_date, prev_md = run_daily.previous_edition(today)
    run.log("previous edition:", prev_date)

    import feeds
    blocks = run_daily.section_blocks()
    recent = run_daily.recent_stories(today)
    found, failed = run_daily.feed_lists(recent, run)

    base = {
        "DATE_LONG": run_daily.long_date(now),
        "TIME": f"{now:%H:%M}",
        "COMMON": run_daily.fill(
            run_daily.prompt_file("common.md"),
            CONTEXT=context,
            PREVIOUS_DATE=prev_date,
            PREVIOUS=prev_md.strip(),
            DATE_LONG=run_daily.long_date(now),
        ),
    }

    groups_info = []
    all_matches = []
    for key, names in run_daily.GROUPS:
        data, matches = _collect_group_data(names, now, run)
        if matches:
            all_matches = matches
        parts = [blocks[n] for n in names if n in blocks] + [d for n in names for d in data.get(n, [])]
        mine = [n for n in names if n in feeds.FEEDS]
        if mine and found:
            domains = {u.split("/")[2] for n in mine for u in feeds.FEEDS[n]}
            parts.append(
                "<feeds>\n"
                + feeds.block(
                    {n: found.get(n, []) for n in mine},
                    [f for f in failed if f.split(" ")[0] in domains],
                )
                + "\n</feeds>"
            )
        sections_text = "\n\n".join(parts)
        prompt = run_daily.fill(
            run_daily.prompt_file("researcher.md"),
            NAMES=", ".join(names),
            SECTIONS=sections_text,
            FEEDBACK="",
            **base,
        )
        prompt = run_daily.fill(prompt, RECENT=run_daily.recent_listing(recent, names))

        prompt_path = os.path.join(prompts_dir, f"{key}.md")
        draft_path = os.path.join(drafts_dir, f"{key}.md")
        _save_text(prompt_path, prompt)
        groups_info.append({
            "key": key,
            "sections": names,
            "minimums": {n: run_daily.MINIMUM[n] for n in names if n in run_daily.MINIMUM},
            "prompt_path": prompt_path,
            "draft_path": draft_path,
            "prompt_chars": len(prompt),
        })

    state = {
        "date": today,
        "date_long": run_daily.long_date(now),
        "time": f"{now:%H:%M}",
        "context": context,
        "prev_date": prev_date,
        "prev_md": prev_md,
        "recent": {u: list(v) for u, v in recent.items()},
        "matches": all_matches,
        "failed_feeds": failed,
        "feed_count": sum(map(len, found.values())),
        "groups": groups_info,
    }
    _save_json(os.path.join(work, "state.json"), state)
    print(json.dumps({
        "skip": False,
        "date": today,
        "date_long": state["date_long"],
        "work_dir": work,
        "previous_edition": prev_date,
        "feed_count": state["feed_count"],
        "failed_feeds": failed,
        "groups": groups_info,
    }, indent=2, ensure_ascii=False))
    return 0


def _clean_writer_text(text):
    return re.sub(r"^```[a-z]*\s*$", "", (text or "").strip(), flags=re.M).strip()


def cmd_check_drafts(args):
    today = _today(args.date).isoformat()
    work = _work_dir(today)
    state = _load_json(os.path.join(work, "state.json"))
    recent = {u: tuple(v) for u, v in state["recent"].items()}
    run = run_daily.Run(today)

    parts = {}
    all_repeats = []
    all_problems = []
    missing_files = []
    junk = re.compile(r"^\s*(sources?:|note:|i could not|i couldn't)", re.I)

    for g in state["groups"]:
        key, names, draft_path = g["key"], g["sections"], g["draft_path"]
        if not os.path.exists(draft_path):
            missing_files.append(key)
            all_problems.append(f"{key}: draft file missing ({draft_path})")
            continue
        raw = open(draft_path, encoding="utf-8").read()
        got = run_daily.split_sections(_clean_writer_text(raw))
        canon = {run_daily.norm(n): n for n in names}
        got = {canon[run_daily.norm(n)]: v for n, v in got.items() if run_daily.norm(n) in canon}
        got, repeats = run_daily.drop_repeats(got, recent)
        if repeats:
            all_repeats.extend(repeats)
            run.log(f"agent[{key}] repeats dropped:", "; ".join(repeats))
        problems = run_daily.shortfalls(names, got)
        if problems:
            all_problems.extend(f"[{key}] {p}" for p in problems)
        for n, lines in got.items():
            cleaned = [l for l in lines if not junk.match(l)]
            if n == "⚽ Football":
                cleaned = [
                    re.sub(
                        r";\s*(?:none|[-–])(?=\.?$|\.\s)",
                        "",
                        re.sub(r"\s[—–]\s*(?:[-–]|none)?\s*;\s*", " — ", l, flags=re.I),
                        flags=re.I,
                    )
                    for l in cleaned
                ]
            parts[n] = cleaned

    patched = 0
    left_scorers = []
    matches = state.get("matches") or []
    if matches and "⚽ Football" in parts:
        parts["⚽ Football"], patched = run_daily.patch_scorers(parts["⚽ Football"], matches)
        if patched:
            run.log(f"football: filled scorers from ESPN data on {patched} line(s)")
        left_scorers = run_daily.scorer_gaps(parts["⚽ Football"])
        if left_scorers:
            run.log("football: still missing scorers:", "; ".join(left_scorers))

    skip = {run_daily.norm(n) for n in run_daily.REPEATABLE | {"📌 Long read"}}
    index, rows = {}, []
    for name in run_daily.ORDER:
        if name not in parts or run_daily.norm(name) in skip:
            continue
        for i, line in enumerate(parts[name]):
            if line.lstrip().startswith("- ") and run_daily.LINK_RE.search(line.strip()):
                sid = f"S{len(index) + 1}"
                index[sid] = [name, i]
                text = re.sub(r"\s*·\s*matters:.*$|\s+https?://\S+\s*$", "", line.strip()[2:])
                rows.append(f"{sid} [{name}] {text[:220]}")

    merge_prompt_path = os.path.join(work, "prompts", "merge.md")
    _save_text(merge_prompt_path, run_daily.fill(run_daily.prompt_file("merge.md"), STORIES="\n".join(rows)))
    _save_json(os.path.join(work, "assembled.json"), {"parts": parts, "merge_index": index})

    counts = {n: sum(1 for l in parts.get(n, []) if l.lstrip().startswith("- ")) for n in run_daily.ORDER if n in parts}
    print(json.dumps({
        "date": today,
        "missing_files": missing_files,
        "section_counts": counts,
        "repeats_dropped": all_repeats,
        "football_scorers_patched": patched,
        "football_scorers_missing": left_scorers,
        "shortfalls": all_problems,
        "merge_story_count": len(rows),
        "merge_prompt_path": merge_prompt_path,
    }, indent=2, ensure_ascii=False))
    return 0


def cmd_prepare_editor(args):
    today = _today(args.date).isoformat()
    work = _work_dir(today)
    state = _load_json(os.path.join(work, "state.json"))
    assembled = _load_json(os.path.join(work, "assembled.json"))
    run = run_daily.Run(today)

    parts = assembled["parts"]
    index = assembled["merge_index"]
    drop_ids = [s.strip() for s in (args.drop or "").split(",") if s.strip()]
    gone = {}
    dropped_desc = []
    for sid in drop_ids:
        if sid not in index:
            continue
        name, i = index[sid]
        stories = sum(1 for l in parts[name] if l.lstrip().startswith("- ") and run_daily.LINK_RE.search(l.strip()))
        if stories - len(gone.get(name, set())) <= run_daily.MERGE_FLOOR:
            run.log(f"merge: kept {sid} in {name}, down to {run_daily.MERGE_FLOOR}")
            continue
        gone.setdefault(name, set()).add(i)
        desc = f"{sid} {name}: {parts[name][i].strip()[2:90]}"
        dropped_desc.append(desc)
        run.log("merge: dropped", desc)

    merged = {n: [l for i, l in enumerate(lines) if i not in gone.get(n, set())] for n, lines in parts.items()}
    body = "\n\n".join(f"**{n}**\n" + "\n".join(merged[n]) for n in run_daily.ORDER if n not in run_daily.TOP and merged.get(n))
    if not body.strip():
        print(json.dumps({"error": "empty body after merge"}))
        return 1

    blocks = run_daily.section_blocks()
    editor_prompt = run_daily.fill(
        run_daily.prompt_file("editor.md"),
        DATE_LONG=state["date_long"],
        CONTEXT=state["context"].strip(),
        PREVIOUS_DATE=state["prev_date"],
        PREVIOUS=state["prev_md"].strip(),
        BODY=body,
        TOP_SECTIONS="\n\n".join(blocks[n] for n in run_daily.TOP),
    )

    body_path = os.path.join(work, "body.md")
    editor_prompt_path = os.path.join(work, "prompts", "editor.md")
    top_draft_path = os.path.join(work, "drafts", "top.md")
    _save_text(body_path, body)
    _save_text(editor_prompt_path, editor_prompt)
    _save_json(os.path.join(work, "merged.json"), {"parts": merged, "dropped": dropped_desc})

    print(json.dumps({
        "date": today,
        "dropped": dropped_desc,
        "body_path": body_path,
        "body_chars": len(body),
        "sections": [n for n in run_daily.ORDER if n not in run_daily.TOP and merged.get(n)],
        "editor_prompt_path": editor_prompt_path,
        "top_draft_path": top_draft_path,
    }, indent=2, ensure_ascii=False))
    return 0


def cmd_finalize(args):
    day = _today(args.date)
    today = day.isoformat()
    now = datetime.datetime.combine(day, datetime.datetime.now().time()) if args.date else datetime.datetime.now()
    work = _work_dir(today)
    state = _load_json(os.path.join(work, "state.json"))
    merged = _load_json(os.path.join(work, "merged.json"))
    run = run_daily.Run(today)

    body = open(os.path.join(work, "body.md"), encoding="utf-8").read().strip()
    top_path = args.top_file or os.path.join(work, "drafts", "top.md")
    if os.path.exists(top_path):
        top = _clean_writer_text(open(top_path, encoding="utf-8").read())
    else:
        run.log("editor draft missing; using plain top block")
        top = run_daily.plain_top(now, state["context"], merged["parts"])

    md = run_daily.extract_markdown(top.strip() + "\n\n" + body)
    step = "finalize"
    try:
        try:
            import nba_data
            md, fixed = nba_data.fix_markdown(md, nba_data.collect(today))
            if fixed:
                run.log("nba: corrected from ESPN:", "; ".join(fixed))
        except Exception as exc:
            run.log("nba check skipped:", exc)
        try:
            import agenda_data
            md, added = agenda_data.fix_markdown(md, agenda_data.collect(today))
            if added:
                run.log("agenda: added from data:", "; ".join(added))
        except Exception as exc:
            run.log("agenda check skipped:", exc)

        problems = run_daily.check(md, now)
        if problems:
            heads = sum(1 for l in md.splitlines() if run_daily.HEADING_RE.match(l.strip()))
            if heads < 4 or not md.lower().startswith("good morning"):
                raise RuntimeError("writer output unusable: " + "; ".join(problems))
            run.log("publishing a thinner edition despite:", "; ".join(problems))

        md_path = os.path.join(config.MD_DIR, f"{today}.md")
        _save_text(md_path, md)
        run.log(f"wrote {md_path} ({len(md)} chars)")

        step = "render"
        out_html = os.path.join(config.HOME, "cache", "render-out.html")
        r = run_daily.sh([run_daily.PY, os.path.join(config.CODE, "render_briefing.py"), md_path, out_html], 600)
        run.log("render:", (r.stdout or "").strip().replace("\n", " | ")[-600:])
        if r.returncode != 0:
            raise RuntimeError("render failed: " + (r.stderr or r.stdout).strip()[-400:])

        step = "validate"
        r = run_daily.sh([run_daily.PY, os.path.join(config.CODE, "feed_validate.py")], 60)
        run.log("validate:", r.stdout.strip().replace("\n", " | "))
        if r.returncode != 0:
            raise RuntimeError("feed.json breaks the app contract: " + r.stdout.strip()[:400])

        feed_stats = []
        try:
            feed = _load_json(os.path.join(config.SITE_DIR, "feed.json"))
            for s in feed.get("sections", []):
                items = [i for i in s.get("items", []) if i.get("type") == "story"]
                if items:
                    feed_stats.append({
                        "section": s.get("name"),
                        "stories": len(items),
                        "bodies": sum(bool(i.get("body")) for i in items),
                        "images": sum(bool(i.get("image")) for i in items),
                    })
        except Exception:
            pass

        if args.dry_run:
            run.log("dry run: stopping before publish")
            print(json.dumps({
                "ok": True,
                "dry_run": True,
                "date": today,
                "md_path": md_path,
                "problems": problems,
                "story_stats": feed_stats,
            }, indent=2, ensure_ascii=False))
            return 0

        step = "publish"
        sha = publish.publish(publish.edition_files(today), f"briefing: {today}")
        live = publish.wait_live(today)
        run.log(f"published {sha}, live={live}")
        was_incomplete = run_daily.load_state().get("incomplete") == today
        run_daily.save_state(last_published=today, last_commit=sha, model=DEFAULT_MODEL, incomplete=None)

        step = "digest"
        tg_ok = tg.send_text(run_daily.digest(md))
        run.log("telegram digest sent:", tg_ok)
        if was_incomplete:
            run_daily.push("The full edition is in. Tap to read.")
            run.log("push sent: the full edition replaced this morning's incomplete one")
        run.log("=== done")
        print(json.dumps({
            "ok": True,
            "date": today,
            "sha": sha,
            "live": live,
            "telegram_sent": tg_ok,
            "problems": problems,
            "story_stats": feed_stats,
        }, indent=2, ensure_ascii=False))
        return 0
    except Exception as exc:
        import traceback
        run.log(f"FAILED at {step}: {exc}\n{traceback.format_exc()}")
        if not args.dry_run:
            tg.send_text(f"⚠️ Briefing failed at step '{step}': {str(exc)[:300]}\n\nLog: {run.path}")
        print(json.dumps({"ok": False, "step": step, "error": str(exc)}))
        return 1


def cmd_weekly_prepare(args):
    eds = run_weekly.editions()
    if not eds:
        print(json.dumps({"error": "no editions"}))
        return 1
    fmt = lambda d: datetime.date.fromisoformat(d).strftime("%a %d %b")
    prompt = run_weekly.PROMPT.format(
        n=len(eds),
        editions="\n\n".join(t for _, t in eds),
        first=fmt(eds[0][0]),
        last=fmt(eds[-1][0]),
    )
    os.makedirs(AGENT_DIR, exist_ok=True)
    today = datetime.date.today().isoformat()
    prompt_path = os.path.join(AGENT_DIR, f"weekly-{today}-prompt.md")
    out_path = os.path.join(AGENT_DIR, f"weekly-{today}.txt")
    _save_text(prompt_path, prompt)
    print(json.dumps({
        "date": today,
        "editions_count": len(eds),
        "first": eds[0][0],
        "last": eds[-1][0],
        "prompt_path": prompt_path,
        "output_path": out_path,
    }, indent=2))
    return 0


def cmd_weekly_send(args):
    text = open(args.path, encoding="utf-8").read().strip()
    if not text:
        print("weekly summary file is empty")
        return 1
    if args.print_only:
        print(text)
        return 0
    ok = tg.send_text(text[:3900])
    print(json.dumps({"sent": ok, "chars": len(text)}))
    return 0 if ok else 1


def main():
    p = argparse.ArgumentParser(description="Antigravity/T3 Code bridge for briefings pipeline")
    sub = p.add_subparsers(dest="cmd", required=True)

    sp = sub.add_parser("prepare")
    sp.add_argument("--force", action="store_true")
    sp.add_argument("--date")
    sp.set_defaults(func=cmd_prepare)

    sc = sub.add_parser("check-drafts")
    sc.add_argument("--date")
    sc.set_defaults(func=cmd_check_drafts)

    se = sub.add_parser("prepare-editor")
    se.add_argument("--drop", default="")
    se.add_argument("--date")
    se.set_defaults(func=cmd_prepare_editor)

    sf = sub.add_parser("finalize")
    sf.add_argument("--top-file")
    sf.add_argument("--dry-run", action="store_true")
    sf.add_argument("--date")
    sf.set_defaults(func=cmd_finalize)

    swp = sub.add_parser("weekly-prepare")
    swp.set_defaults(func=cmd_weekly_prepare)

    sws = sub.add_parser("weekly-send")
    sws.add_argument("path")
    sws.add_argument("--print", dest="print_only", action="store_true")
    sws.set_defaults(func=cmd_weekly_send)

    args = p.parse_args()
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
