"""Small previews of the emulator's offline fixture screens for review."""
from base64 import b64encode
from io import BytesIO
from pathlib import Path
from PIL import Image

for path in sorted(Path("build/screens").glob("*.png")):
    with Image.open(path) as screen:
        screen.thumbnail((360, 760))
        output = BytesIO()
        screen.convert("RGB").save(output, format="JPEG", quality=86)
        print("SCREEN", path.stem, b64encode(output.getvalue()).decode("ascii"))
