"""Prepare an immutable upload batch from verified collection JSON and browser-saved media."""
import argparse
import hashlib
import json
from pathlib import Path
import re


def prepare(raw, source_root, media_dir):
    batch = json.loads(json.dumps(raw, ensure_ascii=False))
    if not re.fullmatch(r"[\w.:-]{1,180}", batch.get("batch_id", "")):
        raise ValueError("Provide a stable batch_id")
    if not isinstance(batch.get("items"), list) or len(batch["items"]) > 100:
        raise ValueError("A batch must contain at most 100 articles")
    source_root = source_root.resolve()
    media_dir.mkdir(parents=True, exist_ok=True)

    def media(image, failures):
        image = dict(image)
        local = image.pop("local_path", "")
        if not local:
            if image.get("sha256"):
                path = media_dir / image["sha256"]
            else:
                failures.append({"reason": "图片未保存到本地", "original_url": image.get("original_url", "")})
                return None
        else:
            path = (source_root / local).resolve()
            if not path.is_relative_to(source_root):
                raise ValueError("Media must stay within source-root")
        if not path.is_file():
            failures.append({"reason": "本地图片文件不存在", "original_url": image.get("original_url", "")})
            return None
        if not 0 < path.stat().st_size <= 16 * 1024 * 1024:
            failures.append({"reason": "本地图片为空或超过16MiB", "original_url": image.get("original_url", "")})
            return None
        content = path.read_bytes()
        sha = hashlib.sha256(content).hexdigest()
        if image.get("sha256") and sha != image["sha256"]:
            raise ValueError("Existing media SHA-256 mismatch")
        target = media_dir / sha
        if target.exists() and hashlib.sha256(target.read_bytes()).hexdigest() != sha:
            raise ValueError("Content-addressed media file is corrupted")
        if not target.exists():
            with target.open("xb") as file:
                file.write(content)
        return {"sha256": sha, "alt": image.get("alt", "")}

    for item in batch["items"]:
        failures = item.setdefault("source_media_failures", [])
        item["images"] = [result for image in item.get("images", []) if (result := media(image, failures))]
        author = item.setdefault("author", {})
        if avatar := author.pop("avatar_local_path", ""):
            result = media({"local_path": avatar}, failures)
            author["avatar_sha256"] = result["sha256"] if result else ""
        if author_id := author.pop("id", ""):
            item.setdefault("context", {})["author_id"] = str(author_id)
        # Plain text plus the declared attachments avoids persisting source image URLs.
        # A collector may also supply its own safe media:<sha256> HTML explicitly.
        if not item.get("body_html"):
            import html
            item["body_html"] = "<p>" + html.escape(item.get("body_text", "")).replace("\n", "<br>") + "</p>"
    return batch


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--source-root", type=Path)
    parser.add_argument("--media-dir", type=Path, required=True)
    args = parser.parse_args()
    batch = prepare(json.loads(args.input.read_text(encoding="utf-8-sig")), args.source_root or args.input.parent, args.media_dir)
    encoded = json.dumps(batch, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode()
    if args.output.exists():
        if args.output.read_bytes() != encoded:
            raise ValueError("Refusing to replace a prepared batch. Use a new batch_id and output file")
    else:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        with args.output.open("xb") as target:
            target.write(encoded)
    print(json.dumps({"batch_id": batch["batch_id"], "articles": len(batch["items"]), "prepared": str(args.output)}, ensure_ascii=False))


if __name__ == "__main__":
    main()
