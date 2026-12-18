# clipsync (editing machine)

`clipsync` runs on the editing machine, not the phone, from any folder. Its commands:

- `clipsync mark` turns phrases you say while recording ("clip sync, the drone shot worked") into a `VIDEO_NAME.markers.txt` next to each video, using Whisper.
- `clipsync backup` mirrors the projects folder (`~/Videos/YouTube`) to the backup folder (`Videos/YouTube` on the external drive labelled `Elements`), With `--photos` it also lists the backed-up clips by the day they were recorded and opens one Google Photos tab so you can delete the copies the phone backed up there.
- `clipsync config` shows or changes those two folders, e.g. `clipsync config backup "/media/paul/OtherDrive/Videos/YouTube"`. Settings are stored in `~/.config/clip-sync/config.toml`.

`clipsync --help` shows every command and option.

## Install

Needs Python 3.11 or newer, pipx, and rclone (the binary from rclone.org in `~/.local/bin` works).

```
pipx install --editable ./editing-machine
```

This puts `clipsync` in `~/.local/bin`. Because the install is editable, pulling the repository updates it.

The first `clipsync mark` downloads the Whisper model (about 3 GB). It uses an NVIDIA GPU when there is one; the CUDA libraries come with the install.

`clipsync backup` writes to the backup folder, by default `/media/<user>/Elements/Videos/YouTube`. Files it removes or replaces move to `YouTube (deleted)` next to it instead of being erased. It stops without copying anything when the drive isn't plugged in, and mounts it first when it's plugged in but not mounted.

The backup setting (or `--dest` for one run) also takes an rclone remote such as `gdrive:Clip Sync`. Connecting Google Drive takes your own Google sign-in client, because rclone's shared one is often rate limited:

1. In the Google Cloud console, create a project and enable the Google Drive API.
2. In Google Auth Platform, set it up with audience External, add your own Google address under Audience > Test users, and under Clients create a Desktop app client.
3. Run `rclone config create gdrive drive scope=drive.file client_id=ID client_secret=SECRET`.

While that Google app is in Testing, Google signs rclone out after 7 days; `rclone config reconnect gdrive:` signs in again.

## Tests

```
python3 -m venv editing-machine/.venv
editing-machine/.venv/bin/pip install -e ./editing-machine pytest
editing-machine/.venv/bin/python -m pytest editing-machine/tests
```

The backup tests use rclone against local folders when rclone is installed.
