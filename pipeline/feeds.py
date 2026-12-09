"""The sections' RSS/Atom feeds, read by code before the writers start.

A traced run of the Polska/Warszawa/Money writer (2026-12-07) spent its first ten turns
fetching feeds one by one through WebFetch, which also hands back only a model's summary of
each feed. Here every feed is fetched in parallel in about a second, the last day and a half of
items is kept in full (headline, source, time, a line of description, link), links that already
ran this week are left out, and each writer gets its own sections' lists as <feeds>.

    python feeds.py ["🇵🇱 Polska" ...]     print the block for those sections (default: all)
"""
import datetime
import email.utils
import html
import re
import sys
import urllib.request
import xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor

UA = {"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131 Safari/537.36",
      "Accept": "application/rss+xml, application/atom+xml, application/xml;q=0.9, */*;q=0.8"}

# The feeds each section's WHERE TO LOOK names (prompts/sections.md); keep the two in step.
FEEDS = {
    "🌍 World": ["https://feeds.bbci.co.uk/news/world/rss.xml", "https://www.aljazeera.com/xml/rss/all.xml",
                "https://rss.dw.com/rdf/rss-en-world", "https://www.theguardian.com/world/rss",
                "https://www.euronews.com/rss?level=theme&name=news"],
    "🇵🇱 Polska": ["https://tvn24.pl/najnowsze.xml", "https://wiadomosci.onet.pl/.feed", "https://www.rmf24.pl/feed",
                  "https://www.polsatnews.pl/rss/wszystkie.xml", "https://news.google.com/rss?hl=pl&gl=PL&ceid=PL:pl"],
    "🧜‍♀️ Warszawa": ["https://tvn24.pl/tvnwarszawa/najnowsze.xml", "https://www.rmf24.pl/regiony/warszawa/feed",
                     "https://warszawa.wyborcza.pl/pub/rss/warszawa.xml",
                     "https://warszawa.naszemiasto.pl/rss/artykuly/1.xml", "https://www.ztm.waw.pl/feed/",
                     "https://news.google.com/rss/search?q=Warszawa&hl=pl&gl=PL&ceid=PL:pl"],
    "💰 Money": ["https://www.bankier.pl/rss/wiadomosci.xml", "https://feeds.content.dowjones.io/public/rss/mw_topstories",
                "https://www.ecb.europa.eu/rss/press.html", "https://www.federalreserve.gov/feeds/press_all.xml"],
    "💻 AI & Tech": ["https://feeds.arstechnica.com/arstechnica/index", "https://www.theregister.com/headlines.atom",
                    "https://nvidianews.nvidia.com/releases.xml", "https://openai.com/news/rss.xml",
                    "https://www.theverge.com/rss/index.xml", "https://techcrunch.com/feed/",
                    "https://www.bleepingcomputer.com/feed/", "https://www.404media.co/rss/"],
    "🔬 Science": ["https://www.nature.com/nature.rss", "https://www.science.org/rss/news_current.xml",
                  "https://www.newscientist.com/feed/home/", "https://www.quantamagazine.org/feed/",
                  "https://feeds.arstechnica.com/arstechnica/science", "https://www.theguardian.com/science/rss",
                  "https://www.statnews.com/feed/", "https://www.nasa.gov/feed/"],
    "🎮 Games & Dev": ["https://na.finalfantasyxiv.com/lodestone/news/topics.xml",
                      "https://na.finalfantasyxiv.com/lodestone/news/news.xml",
                      "https://github.com/goatcorp/Dalamud/commits/master.atom",
                      "https://github.com/aers/FFXIVClientStructs/commits/main.atom",
                      "https://www.blender.org/feed/", "https://github.com/goatcorp/Dalamud/releases.atom",
                      "https://devblogs.microsoft.com/dotnet/feed/", "https://unity.com/blog/rss"],
    # the blue tracker carries every hotfix update, dev note and CM answer, and a post for each news.blizzard.com article
    # (the EU tracker only repeats the US posts with the dates written the other way round)
    "🐉 World of Warcraft Forever": ["https://us.forums.blizzard.com/en/wow/groups/blizzard-tracker/posts.json",
                                    "https://www.mmo-champion.com/external.php?type=RSS2"],
    "🕹️ Gaming": ["https://www.pcgamer.com/rss/", "https://www.eurogamer.net/feed", "https://www.rockpapershotgun.com/feed",
                 "https://www.videogameschronicle.com/feed/", "https://www.gamesindustry.biz/feed",
                 "https://blog.playstation.com/feed/"],
    "🏛️ Brussels": ["https://digital-strategy.ec.europa.eu/en/rss.xml",
                   "https://ec.europa.eu/commission/presscorner/api/rss?language=en",
                   "https://artificialintelligenceact.eu/feed/", "https://www.edpb.europa.eu/feed/news_en",
                   "https://www.euractiv.com/feed/", "https://www.politico.eu/feed/"],
    "🎵 Music": ["https://pitchfork.com/rss/news/", "https://www.stereogum.com/feed/", "https://www.billboard.com/feed/",
                "https://www.nme.com/feed", "https://www.musicbusinessworldwide.com/feed/", "https://www.cgm.pl/feed/",
                "https://muzyka.interia.pl/feed"],
    "🎬 Culture": ["https://variety.com/feed/", "https://deadline.com/feed/", "https://www.hollywoodreporter.com/feed/",
                  "https://www.indiewire.com/feed/", "https://www.theguardian.com/film/rss", "https://collider.com/feed/"],
    "📌 Long read": ["https://www.theguardian.com/news/series/the-long-read/rss", "https://longreads.com/feed/",
                    "https://aeon.co/feed.rss", "https://www.propublica.org/feeds/propublica/main",
                    "https://nautil.us/feed/", "https://www.noemamag.com/feed/"],
    "🏎️ F1": ["https://www.formula1.com/en/latest/all.xml", "https://www.autosport.com/rss/f1/news/",
             "https://www.motorsport.com/rss/f1/news/", "https://the-race.com/feed/", "https://www.racefans.net/feed/",
             "https://www.fia.com/rss/press-release"],
}
# items of a feed that are never news, dropped before they take a slot
SKIP_TITLES = {
    "na.finalfantasyxiv.com/lodestone/news/news.xml": re.compile(
        r"maintenance|follow-up|technical difficulties|congested|preferred worlds|reservation|known issues", re.I),
    "github.com/goatcorp/Dalamud/commits": re.compile(r"^(?!Merge pull request)"),   # merges only
    "github.com/aers/FFXIVClientStructs/commits": re.compile(r"^(?!Merge pull request)"),
}
PER_FEED = 12       # newest items kept from one feed
SECTION_HOURS = {"📌 Long read": 7 * 24}   # a long read need not be from yesterday
PER_SECTION = 25    # and from all of a section's feeds together, taken round-robin across the feeds
UNDATED = 4         # items of a feed that gives no dates (science.org, formula1.com)
# Sites Claude's WebFetch refuses outright ("Claude Code is unable to fetch from …", seen 2026-12-07);
# the writer can still use their headlines, but has to confirm and cite another outlet.
NO_FETCH = re.compile(r"https?://(?:[\w-]+\.)*(?:onet\.pl|wyborcza\.pl|marketwatch\.com|theguardian\.com|"
                      r"pitchfork\.com|arstechnica\.com)/", re.I)


def _local(tag):
    return tag.rsplit("}", 1)[-1].lower()


def _child(node, *names):
    for c in node:
        if _local(c.tag) in names:
            return c
    return None


def _text(node):
    return re.sub(r"\s+", " ", html.unescape(re.sub(r"<[^>]+>", " ", "".join(node.itertext()) if node is not None else ""))).strip()


def _when(text):
    text = (text or "").strip()
    if not text:
        return None
    try:
        d = email.utils.parsedate_to_datetime(text)
    except Exception:
        try:
            d = datetime.datetime.fromisoformat(text.replace("Z", "+00:00"))
        except Exception:
            return None
    return d if d.tzinfo else d.replace(tzinfo=datetime.timezone.utc)


def parse_discourse(data, base):
    """A Discourse posts list (Blizzard's blue tracker) as feed items: the newest post of each topic,
    with a longer excerpt, since a hotfix post's first lines are the news."""
    import json
    out, topics = [], set()
    for p in json.loads(data).get("posts", []):
        title = html.unescape(p.get("topic_title") or "")
        if not title or p.get("topic_id") in topics:
            continue
        topics.add(p.get("topic_id"))
        desc = re.sub(r"\s+", " ", html.unescape(re.sub(r"<[^>]+>", " ", p.get("excerpt") or ""))).strip()
        out.append({"title": title, "link": base + (p.get("url") or ""), "when": _when(p.get("created_at")),
                    "desc": desc[:400], "source": f"{p.get('username', '')} (blue post)", "long": True})
    return out


def parse(data):
    """[{title, link, when, desc, source}] from RSS 2.0, RSS 1.0 (RDF) or Atom bytes."""
    root = ET.fromstring(data)
    items = [n for n in root.iter() if _local(n.tag) in ("item", "entry")]
    out = []
    for it in items:
        title = _text(_child(it, "title"))
        # Atom can carry several links: the page is rel="alternate" (or no rel); the Lodestone's first is its picture
        links = [c for c in it if _local(c.tag) == "link" and c.get("rel") in (None, "alternate")]
        link_node = links[0] if links else None
        link = ""
        if link_node is not None:
            link = (link_node.get("href") or link_node.text or "").strip()
        if not link:
            guid = _child(it, "guid")
            link = (guid.text or "").strip() if guid is not None and (guid.text or "").startswith("http") else ""
        when = None
        for name in ("pubdate", "published", "updated", "date", "issued"):
            n = _child(it, name)
            if n is not None and (when := _when(n.text)):
                break
        desc = _text(_child(it, "description", "summary", "content"))
        source = _child(it, "source")
        if title and link:
            out.append({"title": title, "link": link, "when": when, "desc": desc[:180],
                        "source": _text(source) if source is not None else ""})
    return out


def fetch(url):
    try:
        req = urllib.request.Request(url, headers=UA)
        with urllib.request.urlopen(req, timeout=15) as r:
            data = r.read()
        if url.endswith("/posts.json"):
            return url, parse_discourse(data, url.split("/groups/")[0]), None
        return url, parse(data), None
    except Exception as exc:
        return url, [], f"{type(exc).__name__}: {str(exc)[:80]}"


def window_hours(now):
    """48 h, or 72 h on a Monday so Friday evening and the weekend's slow feeds still count."""
    import agenda_data
    return 72 if agenda_data.warsaw(now).weekday() == 0 else 48


def collect(sections=None, hours=None, skip_links=(), now=None):
    """{section: [items]} for the given sections (default: every section with feeds), newest first."""
    sections = [s for s in (sections or FEEDS) if s in FEEDS]
    urls = sorted({u for s in sections for u in FEEDS[s]})
    now = now or datetime.datetime.now(datetime.timezone.utc)
    default = hours or window_hours(now)
    with ThreadPoolExecutor(16) as pool:
        got = {u: (items, err) for u, items, err in pool.map(fetch, urls)}
    skip = {l.split("#")[0].rstrip("/") for l in skip_links}
    out, failed = {}, []
    for s in sections:
        since = now - datetime.timedelta(hours=SECTION_HOURS.get(s, default))
        seen_links, seen_titles, queues = set(), set(), []
        for u in FEEDS[s]:
            items, err = got[u]
            if err:
                failed.append(f"{u.split('/')[2]} ({err})")
                continue
            skip_rx = next((rx for k, rx in SKIP_TITLES.items() if k in u), None)
            if skip_rx:
                items = [i for i in items if not skip_rx.search(i["title"])]
            dated = [i for i in items if i["when"] and since <= i["when"] <= now + datetime.timedelta(hours=1)]
            dated.sort(key=lambda i: i["when"], reverse=True)
            undated = [i for i in items if i["when"] is None][:UNDATED]
            queue = []
            for i in dated[:PER_FEED] + undated:
                key_link = i["link"].split("#")[0].rstrip("/")
                key_title = re.sub(r"\W+", " ", i["title"].lower()).strip()
                if key_link in skip or key_link in seen_links or key_title in seen_titles:
                    continue
                seen_links.add(key_link)
                seen_titles.add(key_title)
                queue.append(dict(i, feed=u.split("/")[2].removeprefix("www.").removeprefix("feeds.")))
            queues.append(queue)
        keep = []
        while len(keep) < PER_SECTION and any(queues):   # one from each feed in turn, so no feed crowds out the rest
            for q in queues:
                if q and len(keep) < PER_SECTION:
                    keep.append(q.pop(0))
        keep.sort(key=lambda i: i["when"] or since, reverse=True)
        out[s] = keep
    return out, sorted(set(failed))


def block(found, failed, now=None):
    """The <feeds> text for one writer."""
    import agenda_data
    now = now or datetime.datetime.now(datetime.timezone.utc)
    lines = [f"FEED HEADLINES, read by code at {agenda_data.warsaw(now):%H:%M} from the feeds your sections' WHERE TO LOOK "
             f"names (newest first, Warsaw time, the last {window_hours(now)} h, a week for Long read; links that ran this week are already removed). "
             "This is everything those feeds held when read, so fetching a feed again only returns the same items: "
             "never WebFetch a feed URL. Pick candidates here, open an item's link to confirm and cite it, and search "
             "only for what they don't cover. Google News items carry no link: find the publisher's own article. "
             "Items marked [no fetch] are on sites WebFetch refuses: don't try to open them; the headline and "
             "description here are what you have, so confirm through another outlet's report if you need more, "
             "and you may still cite the [no fetch] link itself."]
    for s, items in found.items():
        lines.append(f"\n## {s}")
        if not items:
            lines.append("(no fresh items)")
        for i in items:
            when = f"{agenda_data.warsaw(i['when'].astimezone(datetime.timezone.utc)):%a %H:%M}" if i["when"] else "undated"
            src = i["source"] or i["feed"]
            desc = "" if "news.google.com" in i["link"] else i["desc"]   # Google's is the title again
            cap = 400 if i.get("long") else 120
            desc = desc[:cap].rsplit(" ", 1)[0] + "…" if len(desc) > cap else desc
            desc = f" — {desc}" if desc and desc.lower()[:60] != i["title"].lower()[:60] else ""
            title = re.sub(r"\s+-\s+[^-]{2,40}$", "", i["title"]) if "news.google.com" in i["link"] else i["title"]
            link = "" if "news.google.com" in i["link"] else f" — {i['link']}"
            refused = " [no fetch]" if link and NO_FETCH.search(i["link"]) else ""
            lines.append(f"- [{when}] {src}: {title}{desc}{link}{refused}")
    if failed:
        lines.append("\nFeeds that did not answer this morning (fetch or search those sources yourself): " + "; ".join(failed))
    return "\n".join(lines)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    found, failed = collect(sys.argv[1:] or None)
    print(block(found, failed))
