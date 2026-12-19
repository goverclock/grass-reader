"""Send a prepared batch through an explicitly authorized, host-key-verified SSH connection."""
import argparse
import hashlib
import ipaddress
import json
import os
from pathlib import Path
import re
import shlex
import subprocess
import tarfile
import tempfile

MAX_TRANSFER = 256 * 1024 * 1024


def pack(batch_path, media_dir, output):
    content = batch_path.read_bytes()
    if len(content) > 2 * 1024 * 1024:
        raise ValueError("Batch JSON exceeds 2 MiB")
    batch = json.loads(content)
    hashes = set()
    for item in batch["items"]:
        hashes.update(image["sha256"] for image in item.get("images", []))
        avatar = item.get("author", {}).get("avatar_sha256", "")
        if avatar:
            hashes.add(avatar)
    total = len(content)
    with tarfile.open(output, "w", format=tarfile.USTAR_FORMAT) as archive:
        import io
        header = tarfile.TarInfo("batch.json")
        header.size = len(content)
        header.mode = 0o600
        archive.addfile(header, io.BytesIO(content))
        for sha in sorted(hashes):
            if not re.fullmatch(r"[a-f0-9]{64}", sha):
                raise ValueError("Invalid media hash")
            source = media_dir / sha
            size = source.stat().st_size
            total += size
            if not 0 < size <= 16 * 1024 * 1024 or total > MAX_TRANSFER:
                raise ValueError("Media limits exceeded; split into smaller batches")
            with source.open("rb") as file:
                if hashlib.file_digest(file, "sha256").hexdigest() != sha:
                    raise ValueError("Media SHA-256 mismatch")
                file.seek(0)
                header = tarfile.TarInfo("media/" + sha)
                header.size = size
                header.mode = 0o600
                archive.addfile(header, file)
    return batch["batch_id"]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("batch", type=Path)
    parser.add_argument("--media-dir", type=Path, required=True)
    parser.add_argument("--host", required=True)
    parser.add_argument("--known-hosts", type=Path, required=True)
    parser.add_argument("--identity", type=Path, help="SSH key dedicated to this publisher")
    parser.add_argument("--bind-address", help="Optional verified local interface IP for SSH when a VPN/TUN interferes with LAN routing")
    parser.add_argument("--username", default="goverclock")
    parser.add_argument("--receipt", type=Path)
    args = parser.parse_args()
    if not re.fullmatch(r"[a-zA-Z0-9_.-]+@[a-zA-Z0-9_.:-]+", args.host):
        parser.error("Invalid SSH destination")
    if not args.known_hosts.is_file():
        parser.error("A verified known-hosts file is required")
    if args.bind_address:
        try:
            args.bind_address = str(ipaddress.ip_address(args.bind_address))
        except ValueError:
            parser.error("--bind-address must be a local IP address")
    remote = "sudo -n -u myrss /usr/bin/python3 /opt/myrss/app/import_ssh.py --username " + shlex.quote(args.username)
    command = ["ssh", "-T", "-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=yes", "-o", "ConnectTimeout=10",
               "-o", "ServerAliveInterval=15", "-o", "ServerAliveCountMax=3",
               "-o", "UserKnownHostsFile=" + str(args.known_hosts.resolve())]
    if args.bind_address:
        command += ["-b", args.bind_address]
    if args.identity:
        if not args.identity.is_file():
            parser.error("The specified SSH identity file does not exist")
        command += ["-o", "IdentitiesOnly=yes", "-i", str(args.identity.resolve())]
    command += [args.host, remote]
    with tempfile.TemporaryDirectory(prefix="myrss-ssh-") as directory:
        archive = Path(directory) / "batch.tar"
        batch_id = pack(args.batch, args.media_dir, archive)
        with archive.open("rb") as source:
            result = subprocess.run(command, stdin=source, capture_output=True, timeout=900)
    if result.returncode:
        raise SystemExit("SSH upload not confirmed. Retry the unchanged batch. " + result.stderr.decode("utf-8", errors="replace")[-2000:])
    receipt = json.loads(result.stdout)
    if receipt.get("state") != "committed" or receipt.get("batch_id") != batch_id:
        raise SystemExit("Server did not acknowledge this batch")
    target = args.receipt or args.batch.with_suffix(".receipt.json")
    target.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=target.parent, delete=False) as file:
        json.dump(receipt, file, ensure_ascii=False)
        temp = Path(file.name)
    os.replace(temp, target)
    print(json.dumps({"batch_id": batch_id, "state": "committed", "created": receipt.get("created", 0),
                      "updated": receipt.get("updated", 0), "duplicates": receipt.get("duplicates", 0), "receipt": str(target)}, ensure_ascii=False))


if __name__ == "__main__":
    main()
