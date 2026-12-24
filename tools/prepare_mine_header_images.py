"""Create the three packaged slideshow images without changing the source directory.

Requires Pillow. Run from the repository root:
    python tools/prepare_mine_header_images.py
"""

from pathlib import Path

from PIL import Image, ImageOps

LOCAL_IMAGE_INDICES = (1, 95, 188)  # Matches HeaderImageSource.localNames.


def main():
    root = Path(__file__).resolve().parents[1]
    source = root / "image/ll"
    destination = root / "app/src/main/assets/mine_header"
    files = sorted(path for path in source.iterdir() if path.is_file())
    if len(files) != 188:
        raise ValueError(f"Expected 188 source images, found {len(files)}")
    destination.mkdir(parents=True, exist_ok=True)
    local_names = []
    for index in LOCAL_IMAGE_INDICES:
        path = files[index - 1]
        name = f"mine_header_{index:03}.webp"
        local_names.append(name)
        with Image.open(path) as image:
            image.seek(0)
            output = ImageOps.exif_transpose(image).convert("RGB")
            output.thumbnail((1920, 1920), Image.Resampling.LANCZOS)
            temporary = destination / f"{name}.tmp"
            try:
                output.save(temporary, "WEBP", quality=85, method=6)
                temporary.replace(destination / name)
            finally:
                temporary.unlink(missing_ok=True)
    # Remove older generated copies of remotely served images from the APK assets.
    for index in range(1, len(files) + 1):
        if index not in LOCAL_IMAGE_INDICES:
            (destination / f"mine_header_{index:03}.webp").unlink(missing_ok=True)
    size = sum((destination / name).stat().st_size for name in local_names)
    print(f"Prepared {len(local_names)} images; {size:,} bytes")


if __name__ == "__main__":
    main()
