"""Find new issues in the author's Atom feed without loading article pages."""

import argparse
from datetime import datetime, timedelta
import json
import re
from urllib.parse import urlsplit
from urllib.request import Request, urlopen
from xml.etree import ElementTree


ATOM_URL = "https://www.ruanyifeng.com/blog/atom.xml"
ATOM = "{http://www.w3.org/2005/Atom}"
ISSUE_PATH = re.compile(r"/blog/\d{4}/\d{2}/weekly-issue-\d+\.html")
MAX_FEED_BYTES = 4 * 1024 * 1024


def timestamp(value):
    date = datetime.fromisoformat(value)
    if date.utcoffset() is None:
        raise ValueError("Expected a timestamp with a UTC offset")
    return date


def scan(data, end):
    root = ElementTree.fromstring(data)
    if root.tag != ATOM + "feed":
        raise ValueError("Expected an Atom feed")
    entries = root.findall(ATOM + "entry")
    start = end - timedelta(hours=12)
    if not entries:
        raise ValueError("Feed returned no entries")
    author = root.findtext(ATOM + "author/" + ATOM + "name")
    dates = []
    issues = {}
    for entry in entries:
        published = timestamp(entry.findtext(ATOM + "published", ""))
        dates.append(published)
        for link in entry.findall(ATOM + "link"):
            if link.get("rel", "alternate") != "alternate":
                continue
            url = urlsplit(link.get("href", ""))
            if url.hostname not in {"www.ruanyifeng.com", "ruanyifeng.com"} or not ISSUE_PATH.fullmatch(url.path):
                continue
            canonical = "https://www.ruanyifeng.com" + url.path
            issues[canonical] = {
                "title": entry.findtext(ATOM + "title"),
                "author": entry.findtext(ATOM + "author/" + ATOM + "name") or author,
                "original_url": canonical,
                "published_at": published.astimezone(end.tzinfo).isoformat(),
            }
    if min(dates) > start:
        raise ValueError("Feed history does not reach the start of the window")
    ordered = sorted(issues.values(), key=lambda issue: issue["published_at"], reverse=True)
    return {
        "status": "ok",
        "latest_issue": ordered[0] if ordered else None,
        "items": [issue for issue in ordered if start < timestamp(issue["published_at"]) <= end],
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--window-end", required=True, type=timestamp)
    args = parser.parse_args()
    try:
        request = Request(ATOM_URL, headers={"Accept": "application/atom+xml, application/xml", "User-Agent": "MyRSS-Weekly/1.0"})
        with urlopen(request, timeout=12) as response:
            data = response.read(MAX_FEED_BYTES + 1)
        if len(data) > MAX_FEED_BYTES:
            raise ValueError("Atom feed exceeds 4 MiB")
        result = scan(data, args.window_end)
    except (OSError, ValueError, ElementTree.ParseError) as exc:
        print(json.dumps({"status": "fallback", "reason": str(exc)}))
        return 1
    print(json.dumps(result))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
