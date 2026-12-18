"""Back up the projects folder to an external drive (or any rclone
destination), then help clear the copies Google Photos made of clips that are
now safely backed up.

1. Compare the projects folder with the backup folder (path and size).
2. Copy what's new or changed and remove from the backup what was deleted here.
   On a drive, removed and replaced files are moved to a "<backup> (deleted)"
   folder next to the backup instead of being erased.
3. For each photo or video that is now backed up at full size, open its Google
   Photos search in the browser, a batch at a time, so it can be deleted there.
   Clips already handled are remembered and not opened again.
"""

from __future__ import annotations

import argparse
import getpass
import json
import os
import shutil
import subprocess
import sys
import webbrowser

import clipsync_config
from datetime import datetime
from dataclasses import dataclass
from pathlib import Path
from urllib.parse import quote

DEFAULT_MAX_DELETE = 10
DEFAULT_BATCH = 10
PHOTOS_SIZE_LIMIT = 10 * 1024**3
STATE_FILE = Path(os.environ.get("XDG_STATE_HOME", Path.home() / ".local" / "state")) / "clip-sync" / "photos-cleared.txt"

MEDIA_EXTENSIONS = {
    ".mp4", ".mov", ".m4v", ".mkv", ".avi", ".3gp", ".webm",
    ".jpg", ".jpeg", ".png", ".heic", ".heif", ".webp", ".dng", ".gif",
}
# Hidden files, partial uploads and temp files are never backed up.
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
            sys.exit("Google Drive isn't connected yet. See clipsync --help.")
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
    """Local files that the backup has at exactly the same size."""
    return sorted(p for p, size in local.items() if remote.get(p) == size)


def photos_candidates(safe: list[str], sizes: dict[str, int], cleared: set[str]) -> tuple[list[str], list[str]]:
    """Split the media files that are safely backed up and not yet cleared into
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


def is_local(dest: str) -> bool:
    """True for a folder path, false for an rclone remote such as gdrive:Clip Sync."""
    return dest.startswith(("/", "~", ".")) or ":" not in dest


def deleted_folder(dest: str, now: datetime) -> Path:
    """Where a run moves the files it removes or replaces on a drive."""
    backup = Path(dest).expanduser()
    return backup.parent / f"{backup.name} (deleted)" / now.strftime("%Y-%m-%d %H%M%S")


def nearest_existing(path: Path) -> Path:
    while not path.exists():
        path = path.parent
    return path


def mount_if_plugged_in(dest: Path) -> None:
    """Mount /media/<user>/<label> when a drive with that label is plugged in but not mounted."""
    parts = dest.parts
    if len(parts) < 4 or parts[:3] != ("/", "media", getpass.getuser()):
        return
    mountpoint = Path(*parts[:4])
    device = Path("/dev/disk/by-label") / parts[3]
    if not os.path.ismount(mountpoint) and device.exists() and shutil.which("udisksctl"):
        subprocess.run(["udisksctl", "mount", "-b", str(device)], capture_output=True, text=True)


def same_disk(a: Path, b: Path) -> bool:
    return a.stat().st_dev == b.stat().st_dev


def check_drive(source: Path, dest: str) -> None:
    """Stop unless a folder destination is on a different disk from the projects
    folder, so an unplugged drive never turns into a copy on the internal disk."""
    path = Path(dest).expanduser()
    mount_if_plugged_in(path)
    existing = nearest_existing(path)
    if same_disk(existing, source):
        sys.exit(f"The backup drive isn't plugged in or mounted ({path} would be on the same disk as "
                 f"{source}), so nothing was copied.")
    if existing != path and not os.access(existing, os.W_OK):
        sys.exit(f"Can't create folders in {existing}. If it's on a Windows (NTFS) drive, its read-only flag is "
                 f"probably set; clear it with:\n  chmod u+w \"{existing}\"")


def sync(source: Path, dest: str, allowed_deletes: int) -> None:
    args = ["sync", str(source), dest, *RCLONE_FILTERS, "--max-delete", str(allowed_deletes)]
    if is_local(dest):
        args += ["--backup-dir", str(deleted_folder(dest, datetime.now()))]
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


HELP = "Mirror the projects folder to the backup drive, then open Google Photos searches so you can delete the copies there."
DESCRIPTION = HELP + f"""

Copies the projects folder (the projects setting) to the backup folder (the
backup setting; see clipsync config) and removes from the backup what was
deleted here. Removed and replaced files aren't erased: they move to
"<backup folder> (deleted)/<date and time>" next to the backup, to be emptied
by hand. Hidden files and .part uploads are left out.

It stops before changing anything when the drive isn't plugged in (a drive
that is plugged in but not mounted is mounted first), or when a run would
remove more than --allow-deletes files.

Then, for each photo or video now backed up at full size, it opens its Google
Photos search in the browser a batch at a time: delete it there and press
Enter to mark the batch done (s skips the batch, q stops). Batches marked done
aren't opened again. Videos over 10 GB are only listed, because Google Photos
doesn't back them up.

--dest also takes an rclone remote, such as gdrive:Clip Sync for Google
Drive (removed files then go to Drive's trash). To connect Google Drive:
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
    parser.add_argument("--source", type=Path, help="folder to back up, for this run only (default: the projects setting)")
    parser.add_argument("--dest", help="backup folder or rclone remote, for this run only (default: the backup setting)")
    parser.add_argument("--dry-run", action="store_true", help="show what would change and stop")
    parser.add_argument("--allow-deletes", type=int, default=DEFAULT_MAX_DELETE, metavar="N",
                        help=f"most files a run may remove from the backup (default: {DEFAULT_MAX_DELETE})")
    parser.add_argument("--no-photos", action="store_true", help="back up only; don't open Google Photos")
    parser.add_argument("--batch", type=int, default=DEFAULT_BATCH, metavar="N",
                        help=f"Photos searches opened at once (default: {DEFAULT_BATCH})")


def run(args: argparse.Namespace, parser: argparse.ArgumentParser) -> int:
    source = (args.source or Path(clipsync_config.get("projects"))).expanduser()
    if not source.is_dir():
        sys.exit(f"{source} isn't a folder.")
    local = local_files(source)
    if not local:
        sys.exit(f"{source} is empty, so nothing was backed up or deleted.")

    dest = args.dest or clipsync_config.get("backup")
    if is_local(dest):
        check_drive(source, dest)
        dest = str(Path(dest).expanduser())
    remote = remote_files(dest)
    plan = make_plan(local, remote)
    print(f"{source} -> {dest}")
    print(f"  {len(plan.upload)} to copy ({human(plan.upload_bytes)}), {len(plan.delete)} to remove from the backup")
    for path in plan.delete:
        print(f"  remove: {path}")

    if args.dry_run:
        for path in plan.upload:
            print(f"  copy: {path}")
        return 0
    if len(plan.delete) > args.allow_deletes:
        print(f"\nStopped: this would remove {len(plan.delete)} files from the backup, more than the limit of "
              f"{args.allow_deletes}. If that's right, run again with --allow-deletes {len(plan.delete)}.")
        return 1

    if plan.upload or plan.delete:
        sync(source, dest, args.allow_deletes)
        remote = remote_files(dest)
    safe = on_drive(local, remote)
    missing = sorted(set(local) - set(safe))
    print(f"\n{len(safe)} of {len(local)} files are backed up.")
    for path in missing:
        print(f"  not backed up yet: {path}")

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
