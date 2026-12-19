"""Collector handoff CLI: resume an immutable batch, then upload content-addressed images."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import ssl
import sys
from urllib.error import HTTPError
from urllib.request import Request, build_opener, HTTPSHandler, HTTPRedirectHandler
from urllib.parse import urlsplit


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *_):
        return None


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("batch", type=Path)
    p.add_argument("--media-dir", type=Path, help="Files named by lowercase SHA-256 (no extension)")
    p.add_argument("--base", required=True)
    p.add_argument("--ca", type=Path, help="Trusted server certificate/CA; never disables verification")
    p.add_argument("--credentials", type=Path, help="Private JSON with upload_token, or use MYRSS_UPLOAD_TOKEN")
    args = p.parse_args()
    if urlsplit(args.base).scheme != "https":
        p.error("HTTPS is required")
    credentials = json.loads(args.credentials.read_text()) if args.credentials else {}
    token = os.environ.get("MYRSS_UPLOAD_TOKEN") or credentials.get("upload_token")
    if not token:
        p.error("Set MYRSS_UPLOAD_TOKEN or provide --credentials (never a command-line token)")
    context = ssl.create_default_context(cafile=str(args.ca) if args.ca else None)
    opener = build_opener(HTTPSHandler(context=context), NoRedirect())
    def call(path, method, data, mime="application/json"):
        request = Request(args.base.rstrip("/") + path, data=data, method=method,
                          headers={"Authorization": "Bearer " + token, "Content-Type": mime})
        try:
            with opener.open(request, timeout=45) as response:
                return json.load(response)
        except HTTPError as error:
            # No request headers/tokens/URL printed.
            print("Server rejected request:", error.code, error.read(8192).decode(errors="replace"), file=sys.stderr)
            raise SystemExit(1)
    payload = args.batch.read_bytes()
    batch = json.loads(payload)
    prepared = call("/api/import", "POST", payload)
    if prepared["state"] == "committed":
        print(json.dumps(prepared, ensure_ascii=False)); return
    for sha in prepared["missing_media"]:
        if not args.media_dir:
            p.error("Media missing: provide --media-dir and retry the same batch")
        path = args.media_dir / sha
        if not path.is_file() or path.stat().st_size > 16*1024*1024:
            p.error("Missing or oversized image: " + sha)
        content = path.read_bytes()
        if hashlib.sha256(content).hexdigest() != sha:
            p.error("Image SHA-256 mismatch: " + sha)
        call("/api/media/" + sha, "PUT", content, "application/octet-stream")
    result = call("/api/import/" + batch["batch_id"] + "/commit", "POST", b"{}")
    # Only a committed response is an acknowledgement of successful publication.
    print(json.dumps(result, ensure_ascii=False))


if __name__ == "__main__":
    main()
