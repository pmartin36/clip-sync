# clipsync (editing machine)

`clipsync` runs on the editing machine, not the phone. It has two commands:

- `clipsync mark` turns phrases you say while recording ("clip sync, the drone shot worked") into a `VIDEO_NAME.markers.txt` next to each video, using Whisper.
- `clipsync backup` mirrors `~/Videos/YouTube` to a `Clip Sync` folder on Google Drive, then opens Google Photos searches so you can delete the copies the phone backed up there.

`clipsync --help` shows every command and option.

## Install

Needs Python 3.10 or newer, pipx, and rclone. From the repository root:

```
pipx install --editable ./editing-machine
```

This puts `clipsync` in `~/.local/bin`. Because the install is editable, pulling the repository updates it.

The first `clipsync mark` downloads the Whisper model (about 3 GB). It uses an NVIDIA GPU when there is one; the CUDA libraries come with the install.

For `clipsync backup`, install rclone (the binary from rclone.org in `~/.local/bin` works) and connect it to Google Drive once. rclone's built-in Google sign-in is shared by all rclone users and often hits Google's rate limit, so use your own:

1. In the Google Cloud console, create a project and enable the Google Drive API.
2. In Google Auth Platform, set it up with audience External, add your own Google address under Audience > Test users, and under Clients create a Desktop app client.
3. Run, with that client's ID and secret:

   ```
   rclone config create gdrive drive scope=drive.file client_id=ID client_secret=SECRET
   ```

   This opens the browser to sign in. The `drive.file` scope lets rclone see only the files it uploaded, not the rest of your Drive.

While the Google app is in Testing, Google signs rclone out after 7 days. `clipsync backup` says so when it happens, and `rclone config reconnect gdrive:` signs in again.

## Tests

```
python3 -m venv editing-machine/.venv
editing-machine/.venv/bin/pip install -e ./editing-machine pytest
editing-machine/.venv/bin/python -m pytest editing-machine/tests
```

The backup tests use rclone against local folders when rclone is installed.
