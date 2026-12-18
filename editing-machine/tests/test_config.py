import os

import pytest

import clipsync_backup
import clipsync_config as c
from clipsync_cli import main


def test_defaults(capsys):
    assert main(["config"]) == 0
    out = capsys.readouterr().out
    assert f"projects = {c.DEFAULTS['projects']} (default)" in out
    assert c.DEFAULTS["backup"].endswith("/Elements/Videos/YouTube")
    assert not c.CONFIG_FILE.exists()


def test_set_show_and_reset(tmp_path, capsys):
    drive = tmp_path / "drive" / "Videos" / "YouTube"
    assert main(["config", "backup", str(drive)]) == 0
    assert c.get("backup") == str(drive)
    capsys.readouterr()
    main(["config", "backup"])
    assert capsys.readouterr().out.strip() == str(drive)
    main(["config"])
    assert f"backup = {drive}\n" in capsys.readouterr().out
    main(["config", "--reset", "backup"])
    assert c.get("backup") == c.DEFAULTS["backup"]


def test_paths_are_stored_absolute_and_remotes_as_given(tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)
    main(["config", "projects", "clips"])
    assert c.get("projects") == str(tmp_path / "clips")
    main(["config", "backup", "gdrive:Clip Sync"])
    assert c.get("backup") == "gdrive:Clip Sync"
    main(["config", "projects", "~/x"])
    assert c.get("projects") == os.path.expanduser("~/x")


def test_unknown_key_is_rejected():
    with pytest.raises(SystemExit):
        main(["config", "colour", "blue"])


def test_backup_uses_the_settings(tmp_path, monkeypatch):
    seen = {}
    monkeypatch.setattr(clipsync_backup, "check_drive", lambda s, d: seen.update(source=s, dest=d))
    monkeypatch.setattr(clipsync_backup, "remote_files", lambda d: {})
    src = tmp_path / "proj"
    (src / "clock").mkdir(parents=True)
    (src / "clock" / "a.mp4").write_bytes(b"x")
    main(["config", "projects", str(src)])
    main(["config", "backup", str(tmp_path / "drive" / "Videos" / "YouTube")])
    assert main(["backup", "--dry-run"]) == 0
    assert seen == {"source": src, "dest": str(tmp_path / "drive" / "Videos" / "YouTube")}


def test_mark_uses_the_projects_setting(tmp_path, capsys):
    (tmp_path / "a.mp4").write_bytes(b"")
    (tmp_path / "a.markers.txt").write_text("# transcribed\n")
    main(["config", "projects", str(tmp_path)])
    capsys.readouterr()
    assert main(["mark"]) == 0
    assert "Nothing to do" in capsys.readouterr().out
