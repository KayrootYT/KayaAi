"""Download approved Hindi Piper voices without committing model weights."""
from __future__ import annotations

import sys
from pathlib import Path
from urllib.request import urlretrieve

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from app.engines import PIPER_VOICES, models_dir


def main() -> None:
    selected = set(sys.argv[1:]) or set(PIPER_VOICES)
    unknown = selected - PIPER_VOICES.keys()
    if unknown:
        raise SystemExit(f"Unknown voices: {', '.join(sorted(unknown))}")
    target = models_dir() / "tts-piper"
    target.mkdir(parents=True, exist_ok=True)
    for voice_id in sorted(selected):
        metadata = PIPER_VOICES[voice_id]
        folder = voice_id
        for filename in (metadata["filename"], metadata["filename"] + ".json"):
            destination = target / filename
            if destination.is_file() and destination.stat().st_size > 0:
                print(f"exists: {destination}")
                continue
            url = (
                "https://huggingface.co/rhasspy/piper-voices/resolve/main/"
                f"hi/hi_IN/{folder}/medium/{filename}"
            )
            print(f"download: {url}")
            urlretrieve(url, destination)
    print(f"Installed voices in {target}")


if __name__ == "__main__":
    main()
