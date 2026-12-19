"""Publish a prepared batch with an explicitly configured upload token and save its commit receipt."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("batch", type=Path)
    parser.add_argument("--media-dir", type=Path, required=True)
    parser.add_argument("--base", required=True)
    parser.add_argument("--ca", type=Path, help="Trusted server certificate/CA, when needed")
    parser.add_argument("--credentials", type=Path)
    parser.add_argument("--receipt", type=Path)
    args = parser.parse_args()
    home = Path(__file__).resolve().parent
    command = [sys.executable, str(home / "upload_batch.py"), str(args.batch), "--media-dir", str(args.media_dir),
               "--base", args.base]
    if args.ca:
        command += ["--ca", str(args.ca)]
    if args.credentials:
        command += ["--credentials", str(args.credentials)]
    environment = os.environ.copy()
    environment["PYTHONIOENCODING"] = "utf-8"
    result = subprocess.run(command, env=environment, capture_output=True, text=True, encoding="utf-8", timeout=900)
    if result.returncode:
        raise SystemExit("Upload not confirmed. Keep the original batch and retry. " + result.stderr[-3000:])
    receipt = json.loads(result.stdout)
    if receipt.get("state") != "committed":
        raise SystemExit("Server did not confirm commit; no success receipt written")
    target = args.receipt or args.batch.with_suffix(".receipt.json")
    target.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=target.parent, delete=False) as file:
        json.dump(receipt, file, ensure_ascii=False)
        temp = Path(file.name)
    os.replace(temp, target)
    print(json.dumps({"batch_id": receipt["batch_id"], "state": "committed", "created": receipt.get("created", 0),
                      "updated": receipt.get("updated", 0), "duplicates": receipt.get("duplicates", 0), "receipt": str(target)}, ensure_ascii=False))


if __name__ == "__main__":
    main()
