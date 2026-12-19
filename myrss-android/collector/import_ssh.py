"""Server-side SSH import. Run as myrss beside core.py and server.py; receive a tar stream."""
import argparse
import hashlib
import json
import os
import secrets
import sys
import tarfile
import time

from core import HASH, Problem, Store, article_hashes, media_type, normalize_article, require
from server import MAX_JSON, MAX_MEDIA, MEDIA_QUOTA

MAX_TRANSFER = 256 * 1024 * 1024


def save_media(store, owner, sha, source, size):
    require(0 < size <= MAX_MEDIA, "invalid_media_size")
    folder = store.media_dir / str(owner)
    folder.mkdir(exist_ok=True)
    temp = folder / (".ssh-" + secrets.token_hex(12))
    try:
        hasher, remaining, prefix = hashlib.sha256(), size, b""
        with temp.open("xb") as target:
            while remaining:
                chunk = source.read(min(65536, remaining))
                require(bool(chunk), "incomplete_media")
                if not prefix:
                    prefix = chunk[:32]
                target.write(chunk)
                hasher.update(chunk)
                remaining -= len(chunk)
            target.flush()
            os.fsync(target.fileno())
        require(hasher.hexdigest() == sha, "sha256_mismatch")
        mime = media_type(prefix)
        with store.connect(True) as db:
            old = db.execute("SELECT size FROM media WHERE owner=? AND hash=?", (owner, sha)).fetchone()
            used = db.execute("SELECT coalesce(sum(size),0) FROM media WHERE owner=?", (owner,)).fetchone()[0]
            require(used + (0 if old else size) <= MEDIA_QUOTA, "media_quota_exceeded", 507)
            os.replace(temp, folder / sha)
            fd = os.open(folder, os.O_RDONLY)
            try:
                os.fsync(fd)
            finally:
                os.close(fd)
            db.execute("INSERT INTO media VALUES (?,?,?,?,?) ON CONFLICT(owner,hash) DO NOTHING",
                       (owner, sha, mime, size, int(time.time())))
    finally:
        temp.unlink(missing_ok=True)


def receive(store, owner, stream):
    batch = None
    prepared = None
    allowed = set()
    seen = set()
    total = 0
    with tarfile.open(fileobj=stream, mode="r|") as archive:
        for member in archive:
            require(member.isfile() and member.name not in seen, "invalid_archive_entry")
            seen.add(member.name)
            require(member.size >= 0, "invalid_archive_size")
            total += member.size
            require(total <= MAX_TRANSFER, "transfer_too_large", 413)
            source = archive.extractfile(member)
            require(source is not None, "invalid_archive_entry")
            if batch is None:
                require(member.name == "batch.json" and member.size <= MAX_JSON, "batch_must_be_first")
                batch = json.loads(source.read(MAX_JSON + 1))
                prepared = store.prepare(owner, batch)
                allowed = set().union(*(article_hashes(normalize_article(item)) for item in batch["items"])) if batch["items"] else set()
                continue
            require(member.name.startswith("media/") and HASH.fullmatch(member.name[6:]), "invalid_archive_path")
            sha = member.name[6:]
            require(sha in allowed, "unreferenced_media")
            require(0 < member.size <= MAX_MEDIA, "invalid_media_size")
            if prepared["state"] != "committed":
                save_media(store, owner, sha, source, member.size)
    require(batch is not None, "empty_archive")
    return prepared if prepared["state"] == "committed" else store.commit(owner, batch["batch_id"])


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--username", required=True)
    parser.add_argument("--data", default="/var/lib/myrss")
    args = parser.parse_args()
    try:
        store = Store(args.data)
        with store.connect() as db:
            row = db.execute("SELECT id FROM users WHERE username=?", (args.username,)).fetchone()
        require(row is not None, "user_not_found", 404)
        receipt = receive(store, row[0], sys.stdin.buffer)
        print(json.dumps(receipt, ensure_ascii=False))
    except Problem as error:
        print(json.dumps({"error": error.code, "status": error.status, **error.details}), file=sys.stderr)
        raise SystemExit(1)
    except (ValueError, KeyError, TypeError, tarfile.TarError):
        print('{"error":"invalid_import_archive"}', file=sys.stderr)
        raise SystemExit(1)


if __name__ == "__main__":
    main()
