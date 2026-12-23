"""Back up the projects folder to an external drive (or any rclone
destination). With --photos, also list the clips now safely backed up and open
Google Photos so their copies there can be deleted.

1. Compare the projects folder with the backup folder (path and size).
2. Copy what's new or changed and remove from the backup what was deleted here.
   On a drive, removed and replaced files are moved to a "<backup> (deleted)"
   folder next to the backup instead of being erased.
3. With --photos: list the photos and videos backed up at full size that no
   earlier --photos run listed, grouped by the day they were recorded, and open
   Google Photos once so they can be deleted there.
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

DEFAULT_MAX_DELETE = 10
PHOTOS_SIZE_LIMIT = 10 * 1024**3
STATE_FILE = Path(os.environ.get("XDG_STATE_HOME", Path.home() / ".local" / "state")) / "clip-sync" / "photos-listed.txt"
PHOTOS_VIDEOS_URL = "https://photos.google.com/search/videos"
PHOTOS_URL = "https://photos.google.com/"
VIDEO_EXTENSIONS = {".mp4", ".mov", ".m4v", ".mkv", ".avi", ".3gp", ".webm"}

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


def photos_candidates(safe: list[str], sizes: dict[str, int], listed: set[str]) -> tuple[list[str], list[str]]:
    """Split the media files that are safely backed up and not listed before into
    (may be in Google Photos, too big for Google Photos)."""
    media = [p for p in safe if Path(p).suffix.lower() in MEDIA_EXTENSIONS and p not in listed]
    return ([p for p in media if sizes[p] <= PHOTOS_SIZE_LIMIT],
            [p for p in media if sizes[p] > PHOTOS_SIZE_LIMIT])


def recorded_at(path: Path) -> datetime:
    """When the clip was recorded, in local time: the video's creation time when
    ffprobe can read it, else the file's modified time."""
    if path.suffix.lower() in VIDEO_EXTENSIONS and shutil.which("ffprobe"):
        result = subprocess.run(
            ["ffprobe", "-v", "error", "-show_entries", "format_tags=creation_time", "-of", "csv=p=0", str(path)],
            capture_output=True, text=True)
        stamp = result.stdout.strip()
        if result.returncode == 0 and stamp:
            try:
                return datetime.fromisoformat(stamp.replace("Z", "+00:00")).astimezone()
            except ValueError:
                pass
    return datetime.fromtimestamp(path.stat().st_mtime).astimezone()


def by_day(paths: list[str], when) -> list[tuple[str, list[str]]]:
    """[(day label, paths)] oldest day first, paths in recording order."""
    stamped = sorted((when(p), p) for p in paths)
    days: dict[str, list[str]] = {}
    for moment, p in stamped:
        days.setdefault(f"{moment:%a %b} {moment.day}, {moment.year}", []).append(p)
    return list(days.items())


def photos_report(queue: list[str], source: Path, open_url=None, when=None) -> None:
    open_url = open_url or webbrowser.open_new_tab
    when = when or (lambda p: recorded_at(source / p))
    videos_only = all(Path(p).suffix.lower() in VIDEO_EXTENSIONS for p in queue)
    print(f"\nBacked up and safe to delete from Google Photos ({len(queue)}):")
    for day, paths in by_day(queue, when):
        kinds = "video" if videos_only else "file"
        print(f"  {day}: {len(paths)} {kinds}{'' if len(paths) == 1 else 's'}")
        for p in paths:
            print(f"    {Path(p).name}")
    url = PHOTOS_VIDEOS_URL if videos_only else PHOTOS_URL
    print(f"\nOpening Google Photos{' (videos)' if videos_only else ''}: select those days there and delete them.")
    open_url(url)


def read_listed() -> set[str]:
    if not STATE_FILE.exists():
        return set()
    return {line.strip() for line in STATE_FILE.read_text().splitlines() if line.strip()}


def add_listed(paths: list[str]) -> None:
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
        # One file at a time, written front to back: parallel writes make a
        # hard drive seek and drop to a few MB/s. NTFS and FAT drives round
        # file times, and without --modify-window every backed-up file would
        # be read back and checksummed on every run.
        args += ["--backup-dir", str(deleted_folder(dest, datetime.now())),
                 "--transfers", "1", "--multi-thread-streams", "0", "--modify-window", "2s"]
    if sys.stdout.isatty():
        args.append("--progress")
    run_rclone(args)


HELP = "Mirror the projects folder to the backup drive (--photos: also show what you can delete from Google Photos)."
DESCRIPTION = HELP + f"""

Copies the projects folder (the projects setting) to the backup folder (the
backup setting; see clipsync config) and removes from the backup what was
deleted here. Removed and replaced files aren't erased: they move to
"<backup folder> (deleted)/<date and time>" next to the backup, to be emptied
by hand. Hidden files and .part uploads are left out.

It stops before changing anything when the drive isn't plugged in (a drive
that is plugged in but not mounted is mounted first), or when a run would
remove more than --allow-deletes files.

With --photos, after backing up it lists the photos and videos backed up at
full size, grouped by the day they were recorded, and opens one Google Photos
tab (the videos search) so you can select those days and delete them. Each
clip is listed by one --photos run; later ones list only what's new (add --all
to list everything again). Videos over 10 GB are left out, because Google
Photos doesn't back them up.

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
    parser.add_argument("--photos", action="store_true",
                        help="after backing up, show the clips you can delete from Google Photos and open it")
    parser.add_argument("--all", action="store_true", help="with --photos, also list clips an earlier --photos run listed")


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

    if not args.photos:
        return 1 if missing else 0
    queue, too_big = photos_candidates(safe, local, set() if args.all else read_listed())
    if queue:
        photos_report(queue, source)
    else:
        print("\nNo newly backed-up clips to delete from Google Photos (--all lists every one again).")
    add_listed(queue + too_big)
    return 1 if missing else 0
