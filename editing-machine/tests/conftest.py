import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import clipsync_config  # noqa: E402


@pytest.fixture(autouse=True)
def isolated_config(tmp_path, monkeypatch):
    """Never read or write the real ~/.config/clip-sync/config.toml."""
    monkeypatch.setattr(clipsync_config, "CONFIG_FILE", tmp_path / "config" / "config.toml")
