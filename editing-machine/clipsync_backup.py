"""Back up the projects folder to Google Drive, then help clear the copies
Google Photos made of clips that are now safely on Drive.

1. Compare the local folder with the Drive folder (path and size).
2. Upload what's new or changed and delete from Drive what was deleted here.
   Drive keeps deleted files in its trash for 30 days.
3. For each photo or video that is now on Drive at full size, open its Google
   Photos search in the browser, a batch at a time, so it can be deleted there.
   Clips already handled are remembered and not opened again.
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
import webbrowser
from dataclasses import dataclass
from pathlib import Path
from urllib.parse import quote

DEFAULT_SOURCE = Path.home() / "Videos" / "YouTube"
DEFAULT_DEST = "gdrive:Clip Sync"
DEFAULT_MAX_DELETE = 10
DEFAULT_BATCH = 10
PHOTOS_SIZE_LIMIT = 10 * 1024**3
STATE_FILE = Path(os.environ.get("XDG_STATE_HOME", Path.home() / ".local" / "state")) / "clip-sync" / "photos-cleared.txt"

MEDIA_EXTENSIONS = {
    ".mp4", ".mov", ".m4v", ".mkv", ".avi", ".3gp", ".webm",
    ".jpg", ".jpeg", ".png", ".heic", ".heif", ".webp", ".dng", ".gif",
}
# Hidden files, partial uploads and temp files never go to Drive.
RCLONE_FILTERS = ["--exclude", ".*", "--exclude", ".*/**", "--exclude", "*.part"]


@dataclass(frozen=True)
class Plan:
    upload: list[str]
    delete: list[str]
    upload_bytes: int


def is_excluded(relative: str) -> bool:
    parts = relative.split("/")
    return any(p.startswith(".") for p in parts) or relative.endswith(".part")


def local_files(root: Path) -> dict[str, int]:
    files = {}
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = [d for d in dirnames if not d.startswith(".")]
        for name in filenames:
            path = Path(dirpath) / name
            relative = path.relative_to(root).as_posix()
            if not is_excluded(relative) and path.is_file():
                files[relative] = path.stat().st_size
    return files


def remote_files(dest: str) -> dict[str, int]:
    result = run_rclone(["lsjson", "-R", "--files-only", dest], capture=True, check=False)
    if result.returncode != 0:
        if "directory not found" in result.stderr:
            return {}
        if "didn't find section in config file" in result.stderr:
            remote = dest.split(":", 1)[0]
            sys.exit(f"Google Drive isn't connected yet. See \"Connect Google Drive\" in clipsync --help.")
        if "invalid_grant" in result.stderr or "empty token found" in result.stderr:
            remote = dest.split(":", 1)[0]
            sys.exit(f"rclone isn't signed in to Google Drive (Google signs it out every 7 days while the "
                     f"Google app is in Testing). Sign in again with:\n  rclone config reconnect {remote}:")
        sys.exit(f"Couldn't list {dest}:\n{result.stderr.strip()}")
    return {entry["Path"]: entry["Size"] for entry in json.loads(result.stdout or "[]")
            if not is_excluded(entry["Path"])}


def make_plan(local: dict[str, int], remote: dict[str, int]) -> Plan:
    upload = sorted(p for p, size in local.items() if remote.get(p) != size)
    delete = sorted(p for p in remote if p not in local)
    return Plan(upload, delete, sum(local[p] for p in upload))


def on_drive(local: dict[str, int], remote: dict[str, int]) -> list[str]:
    """Local files that Drive has at exactly the same size."""
    return sorted(p for p, size in local.items() if remote.get(p) == size)


def photos_candidates(safe: list[str], sizes: dict[str, int], cleared: set[str]) -> tuple[list[str], list[str]]:
    """Split the media files that are safely on Drive and not yet cleared into
    (open in Google Photos, too big for Google Photos)."""
    media = [p for p in safe if Path(p).suffix.lower() in MEDIA_EXTENSIONS and p not in cleared]
    return ([p for p in media if sizes[p] <= PHOTOS_SIZE_LIMIT],
            [p for p in media if sizes[p] > PHOTOS_SIZE_LIMIT])


def photos_search_url(relative: str) -> str:
    return "https://photos.google.com/search/" + quote(Path(relative).stem)


def read_cleared() -> set[str]:
    if not STATE_FILE.exists():
        return set()
    return {line.strip() for line in STATE_FILE.read_text().splitlines() if line.strip()}


def add_cleared(paths: list[str]) -> None:
    STATE_FILE.parent.mkdir(parents=True, exist_ok=True)
    with STATE_FILE.open("a") as f:
        f.writelines(p + "\n" for p in paths)


def human(n: float) -> str:
    for unit in ("B", "KB", "MB", "GB"):
        if n < 1024 or unit == "GB":
            return f"{n:.0f} {unit}" if unit in ("B", "KB") else f"{n:.1f} {unit}"
        n /= 1024
    return f"{n} B"


def run_rclone(args: list[str], capture: bool = False, check: bool = True) -> subprocess.CompletedProcess:
    rclone = shutil.which("rclone")
    if not rclone:
        sys.exit("rclone isn't installed. See clipsync --help.")
    result = subprocess.run([rclone, *args], text=True, capture_output=capture)
    if check and result.returncode != 0:
        sys.exit(f"rclone {args[0]} failed (exit {result.returncode}).")
    return result


def sync(source: Path, dest: str, allowed_deletes: int) -> None:
    args = ["sync", str(source), dest, *RCLONE_FILTERS, "--max-delete", str(allowed_deletes)]
    if sys.stdout.isatty():
        args.append("--progress")
    run_rclone(args)


def clear_photos(queue: list[str], batch: int, open_url=webbrowser.open_new_tab, ask=input) -> int:
    """Open Photos searches a batch at a time. Returns how many were marked cleared."""
    cleared = 0
    for start in range(0, len(queue), batch):
        group = queue[start:start + batch]
        print(f"\nOpening {len(group)} Google Photos search(es) ({start + 1}-{start + len(group)} of {len(queue)}):")
        for path in group:
            print(f"  {path}")
            open_url(photos_search_url(path))
        answer = ask("Delete them in Google Photos, then press Enter to mark them done "
                     "(s = skip these for now, q = stop): ").strip().lower()
        if answer == "q":
            break
        if answer == "s":
            continue
        add_cleared(group)
        cleared += len(group)
    return cleared


HELP = "Mirror the projects folder to Google Drive, then open Google Photos searches so you can delete the copies there."
DESCRIPTION = HELP + """

Uploads new and changed files and deletes from Drive what was deleted here
(Drive keeps deleted files in its trash for 30 days). Hidden files and .part
uploads are left out. If a run would delete more than --allow-deletes files,
it stops before changing anything. Then, for each photo or video now on Drive
at full size, it opens its Google Photos search in the browser a batch at a
time: delete it there and press Enter to mark the batch done (s skips the
batch, q stops). Batches marked done aren't opened again. Videos over 10 GB
are only listed, because Google Photos doesn't back them up.

Connect Google Drive (once):
  1. In the Google Cloud console, create a project and enable the Google
     Drive API.
  2. In Google Auth Platform, set it up with audience External, add your own
     Google address under Audience > Test users, and under Clients create a
     Desktop app client.
  3. Run, with that client's ID and secret:
       rclone config create gdrive drive scope=drive.file client_id=ID client_secret=SECRET
While the app is in Testing, Google signs rclone out after 7 days; clipsync
backup then says so, and this signs in again:
  rclone config reconnect gdrive:"""


def add_arguments(parser: argparse.ArgumentParser) -> None:
    parser.add_argument("--source", type=Path, default=DEFAULT_SOURCE, help=f"folder to back up (default: {DEFAULT_SOURCE})")
    parser.add_argument("--dest", default=DEFAULT_DEST, help=f"rclone destination (default: {DEFAULT_DEST})")
    parser.add_argument("--dry-run", action="store_true", help="show what would change and stop")
    parser.add_argument("--allow-deletes", type=int, default=DEFAULT_MAX_DELETE, metavar="N",
                        help=f"most files a run may delete from Drive (default: {DEFAULT_MAX_DELETE})")
    parser.add_argument("--no-photos", action="store_true", help="back up only; don't open Google Photos")
    parser.add_argument("--batch", type=int, default=DEFAULT_BATCH, metavar="N",
                        help=f"Photos searches opened at once (default: {DEFAULT_BATCH})")


def run(args: argparse.Namespace, parser: argparse.ArgumentParser) -> int:
    source = args.source.expanduser()
    if not source.is_dir():
        sys.exit(f"{source} isn't a folder.")
    local = local_files(source)
    if not local:
        sys.exit(f"{source} is empty, so nothing was backed up or deleted.")

    remote = remote_files(args.dest)
    plan = make_plan(local, remote)
    print(f"{source} -> {args.dest}")
    print(f"  {len(plan.upload)} to upload ({human(plan.upload_bytes)}), {len(plan.delete)} to delete from Drive")
    for path in plan.delete:
        print(f"  delete: {path}")

    if args.dry_run:
        for path in plan.upload:
            print(f"  upload: {path}")
        return 0
    if len(plan.delete) > args.allow_deletes:
        print(f"\nStopped: this would delete {len(plan.delete)} files from Drive, more than the limit of "
              f"{args.allow_deletes}. If that's right, run again with --allow-deletes {len(plan.delete)}.")
        return 1

    if plan.upload or plan.delete:
        sync(source, args.dest, args.allow_deletes)
        remote = remote_files(args.dest)
    safe = on_drive(local, remote)
    missing = sorted(set(local) - set(safe))
    print(f"\n{len(safe)} of {len(local)} files are on Drive.")
    for path in missing:
        print(f"  not on Drive yet: {path}")

    if args.no_photos:
        return 1 if missing else 0
    queue, too_big = photos_candidates(safe, local, read_cleared())
    if too_big:
        print("\nOver 10 GB, so Google Photos didn't back these up (nothing to delete there):")
        for path in too_big:
            print(f"  {path}")
        add_cleared(too_big)
    if not queue:
        print("\nNo Google Photos copies left to clear.")
    elif not sys.stdin.isatty():
        print(f"\n{len(queue)} clip(s) can be cleared from Google Photos. Run clipsync backup in a terminal to open them.")
    else:
        clear_photos(queue, args.batch)
    return 1 if missing else 0
