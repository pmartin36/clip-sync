"""clipsync settings, stored in ~/.config/clip-sync/config.toml."""

from __future__ import annotations

import argparse
import getpass
import json
import os
import sys
import tomllib
from pathlib import Path

CONFIG_FILE = Path(os.environ.get("XDG_CONFIG_HOME", Path.home() / ".config")) / "clip-sync" / "config.toml"

DEFAULTS = {
    "projects": str(Path.home() / "Videos" / "YouTube"),
    "backup": f"/media/{getpass.getuser()}/Elements/Videos/YouTube",
}
DESCRIPTIONS = {
    "projects": "the projects folder: what clipsync backup copies and clipsync mark scans",
    "backup": "where clipsync backup copies it: a folder on a drive, or an rclone remote such as gdrive:Clip Sync",
}


def load() -> dict[str, str]:
    if not CONFIG_FILE.exists():
        return {}
    try:
        data = tomllib.loads(CONFIG_FILE.read_text())
    except tomllib.TOMLDecodeError as error:
        sys.exit(f"{CONFIG_FILE} isn't valid TOML: {error}")
    return {k: v for k, v in data.items() if k in DEFAULTS and isinstance(v, str)}


def get(key: str) -> str:
    return load().get(key, DEFAULTS[key])


def save(values: dict[str, str]) -> None:
    CONFIG_FILE.parent.mkdir(parents=True, exist_ok=True)
    # JSON string escapes are valid TOML basic strings.
    text = "".join(f"{k} = {json.dumps(values[k])}\n" for k in DEFAULTS if k in values)
    tmp = CONFIG_FILE.with_name(CONFIG_FILE.name + ".tmp")
    tmp.write_text(text)
    os.replace(tmp, CONFIG_FILE)


def normalize(key: str, value: str) -> str:
    """Folders are stored as absolute paths; rclone remotes as given."""
    if key == "backup" and ":" in value and not value.startswith(("/", "~", ".")):
        return value
    return str(Path(value).expanduser().resolve())


HELP = "Show or change clipsync settings."
DESCRIPTION = HELP + f"""

  clipsync config                 show every setting
  clipsync config KEY             show one setting
  clipsync config KEY VALUE       change it
  clipsync config --reset KEY     go back to the default

Settings:
""" + "\n".join(f"  {k:<9} {DESCRIPTIONS[k]}\n            default: {DEFAULTS[k]}" for k in DEFAULTS) + f"""

They're stored in {CONFIG_FILE}."""


def add_arguments(parser: argparse.ArgumentParser) -> None:
    parser.add_argument("key", nargs="?", choices=list(DEFAULTS), metavar="KEY", help=f"one of: {', '.join(DEFAULTS)}")
    parser.add_argument("value", nargs="?", metavar="VALUE", help="new value")
    parser.add_argument("--reset", action="store_true", help="go back to the default for KEY")


def run(args: argparse.Namespace, parser: argparse.ArgumentParser) -> int:
    values = load()
    if args.reset:
        if not args.key or args.value:
            parser.error("--reset takes a KEY and no value")
        values.pop(args.key, None)
        save(values)
        print(f"{args.key} = {DEFAULTS[args.key]} (default)")
        return 0
    if args.key is None:
        for key in DEFAULTS:
            print(f"{key} = {values.get(key, DEFAULTS[key])}{'' if key in values else ' (default)'}")
        return 0
    if args.value is None:
        print(values.get(args.key, DEFAULTS[args.key]))
        return 0
    values[args.key] = normalize(args.key, args.value)
    save(values)
    print(f"{args.key} = {values[args.key]}")
    if args.key == "projects" and not Path(values[args.key]).is_dir():
        print(f"Note: {values[args.key]} doesn't exist yet.")
    return 0
