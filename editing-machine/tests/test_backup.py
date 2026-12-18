import shutil
import subprocess
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import clipsync_backup as b  # noqa: E402
from clipsync_cli import main as cli  # noqa: E402

GB = 1024**3


def test_plan():
    local = {"p/a.mp4": 10, "p/b.mp4": 20, "p/c.txt": 1}
    remote = {"p/a.mp4": 10, "p/b.mp4": 5, "p/old.mp4": 7}
    plan = b.make_plan(local, remote)
    assert plan.upload == ["p/b.mp4", "p/c.txt"]
    assert plan.delete == ["p/old.mp4"]
    assert plan.upload_bytes == 21
    assert b.on_drive(local, remote) == ["p/a.mp4"]


def test_local_files_skip_hidden_and_partial(tmp_path):
    for name in ["p/a.mp4", "p/a.mp4.part", "p/.a.markers.txt.tmp", ".hidden/x.mp4", "p/a.markers.txt"]:
        f = tmp_path / name
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_bytes(b"x")
    assert sorted(b.local_files(tmp_path)) == ["p/a.markers.txt", "p/a.mp4"]


def test_photos_candidates():
    sizes = {"p/a.mp4": GB, "p/big.mp4": 12 * GB, "p/a.markers.txt": 1, "p/done.mp4": GB, "p/pic.JPG": 5}
    queue, too_big = b.photos_candidates(sorted(sizes), sizes, {"p/done.mp4"})
    assert queue == ["p/a.mp4", "p/pic.JPG"]
    assert too_big == ["p/big.mp4"]


def test_by_day_groups_in_recording_order():
    from datetime import datetime
    times = {
        "clock/c.mp4": datetime(2026, 12, 17, 15, 0),
        "clock/a.mp4": datetime(2026, 11, 23, 21, 32),
        "clock/b.mp4": datetime(2026, 12, 17, 9, 0),
    }
    assert b.by_day(list(times), times.get) == [
        ("Mon Nov 23, 2026", ["clock/a.mp4"]),
        ("Thu Dec 17, 2026", ["clock/b.mp4", "clock/c.mp4"]),
    ]


def test_recorded_at_reads_the_video_creation_time(tmp_path):
    import subprocess
    from datetime import timezone
    if not shutil.which("ffmpeg"):
        pytest.skip("ffmpeg not installed")
    clip = tmp_path / "PXL_20261124_023205896.mp4"
    subprocess.run(["ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", "color=s=32x32:d=1", "-metadata",
                    "creation_time=2026-11-24T02:32:42Z", str(clip)], check=True)
    assert b.recorded_at(clip).astimezone(timezone.utc).isoformat() == "2026-11-24T02:32:42+00:00"


def test_photos_report_opens_one_tab(capsys):
    from datetime import datetime
    opened = []
    queue = [f"clock/{i}.mp4" for i in range(25)]
    b.photos_report(queue, Path("/x"), open_url=opened.append, when=lambda p: datetime(2026, 12, 17))
    assert opened == [b.PHOTOS_VIDEOS_URL]
    assert "Thu Dec 17, 2026: 25 videos" in capsys.readouterr().out


def test_photos_report_with_photos_opens_photos_home():
    from datetime import datetime
    opened = []
    b.photos_report(["p/a.mp4", "p/b.jpg"], Path("/x"), open_url=opened.append, when=lambda p: datetime(2026, 1, 1))
    assert opened == [b.PHOTOS_URL]


needs_rclone = pytest.mark.skipif(not shutil.which("rclone"), reason="rclone not installed")


def write(root, name, data=b"x"):
    f = root / name
    f.parent.mkdir(parents=True, exist_ok=True)
    f.write_bytes(data)


@pytest.fixture
def separate_disk(monkeypatch):
    """Treat tmp_path folders as if the backup were on its own drive."""
    monkeypatch.setattr(b, "same_disk", lambda a, c: False)


def files_under(root):
    return sorted(p.relative_to(root).as_posix() for p in root.rglob("*") if p.is_file())


@needs_rclone
def test_mirror_with_rclone(tmp_path, separate_disk):
    src, dest = tmp_path / "src", tmp_path / "Clip Sync"
    write(src, "clock/a.mp4", b"aaaa")
    write(src, "clock/a.markers.txt")
    write(src, "clock/b.mp4.part")
    write(dest, "clock/gone.mp4")
    assert cli(["backup", "--source", str(src), "--dest", str(dest)]) == 0
    assert files_under(dest) == ["clock/a.markers.txt", "clock/a.mp4"]
    deleted = list((tmp_path / "Clip Sync (deleted)").iterdir())
    assert len(deleted) == 1
    assert files_under(deleted[0]) == ["clock/gone.mp4"]


@needs_rclone
def test_replaced_file_keeps_old_version(tmp_path, separate_disk):
    src, dest = tmp_path / "src", tmp_path / "Clip Sync"
    write(src, "clock/a.markers.txt", b"new notes")
    write(dest, "clock/a.markers.txt", b"old")
    assert cli(["backup", "--source", str(src), "--dest", str(dest)]) == 0
    assert (dest / "clock/a.markers.txt").read_bytes() == b"new notes"
    [old] = list((tmp_path / "Clip Sync (deleted)").rglob("a.markers.txt"))
    assert old.read_bytes() == b"old"


def test_unplugged_drive_copies_nothing(tmp_path):
    src = tmp_path / "src"
    write(src, "clock/a.mp4")
    dest = tmp_path / "media" / "Elements" / "Clip Sync"
    with pytest.raises(SystemExit) as stop:
        cli(["backup", "--source", str(src), "--dest", str(dest)])
    assert "isn't plugged in" in str(stop.value)
    assert not (tmp_path / "media").exists()


def test_read_only_folder_on_the_drive_is_explained(tmp_path, separate_disk):
    src = tmp_path / "src"
    write(src, "clock/a.mp4")
    videos = tmp_path / "drive" / "Videos"
    videos.mkdir(parents=True)
    videos.chmod(0o555)
    try:
        with pytest.raises(SystemExit) as stop:
            cli(["backup", "--source", str(src), "--dest", str(videos / "YouTube")])
        assert "chmod u+w" in str(stop.value)
    finally:
        videos.chmod(0o755)


def test_destination_kinds():
    assert b.is_local("/media/u/Elements/Clip Sync")
    assert b.is_local("~/backup")
    assert not b.is_local("gdrive:Clip Sync")


@needs_rclone
def test_photos_flag_lists_each_clip_once(tmp_path, separate_disk, monkeypatch, capsys):
    from datetime import datetime
    monkeypatch.setattr(b, "STATE_FILE", tmp_path / "state" / "listed.txt")
    monkeypatch.setattr(b, "recorded_at", lambda p: datetime(2026, 12, 17))
    opened = []
    monkeypatch.setattr(b.webbrowser, "open_new_tab", opened.append)
    src, dest = tmp_path / "src", tmp_path / "backup"
    write(src, "clock/a.mp4")
    write(src, "clock/a.markers.txt")
    assert cli(["backup", "--source", str(src), "--dest", str(dest)]) == 0
    assert "safe to delete" not in capsys.readouterr().out and opened == []
    args = ["backup", "--source", str(src), "--dest", str(dest), "--photos"]
    assert cli(args) == 0
    assert "    a.mp4" in capsys.readouterr().out and len(opened) == 1
    write(src, "clock/b.mp4")
    assert cli(args) == 0
    out = capsys.readouterr().out
    assert "    b.mp4" in out and "    a.mp4" not in out and len(opened) == 2
    assert cli(args) == 0
    assert "safe to delete" not in capsys.readouterr().out and len(opened) == 2
    assert cli(args + ["--all"]) == 0
    out = capsys.readouterr().out
    assert "    a.mp4" in out and "    b.mp4" in out


@needs_rclone
def test_delete_limit_stops_before_changing_anything(tmp_path, separate_disk):
    src, dest = tmp_path / "src", tmp_path / "drive"
    write(src, "clock/a.mp4")
    for i in range(3):
        write(dest, f"clock/old{i}.mp4")
    assert cli(["backup", "--source", str(src), "--dest", str(dest), "--allow-deletes", "2"]) == 1
    assert len(list(dest.rglob("*.mp4"))) == 3
    assert not (dest / "clock/a.mp4").exists()


def test_empty_source_refuses(tmp_path):
    (tmp_path / "src").mkdir()
    with pytest.raises(SystemExit):
        cli(["backup", "--source", str(tmp_path / "src"), "--dest", str(tmp_path / "drive")])
