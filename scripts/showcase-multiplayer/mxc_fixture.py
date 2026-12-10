#!/usr/bin/env python3
"""Create the CC0 raw model used to reproduce the MXC action and media checks."""

import argparse
import json
from pathlib import Path
import struct
import subprocess
import zlib

from scenario import make_model


def rgba_png(size, color):
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress((b"\x00" + color * size) * size))
            + chunk(b"IEND", b""))


def write_json(path, data):
    path.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")


def make_sources(output, ztx):
    make_model(output, with_action=True, size=64, sound=b"")
    model = output / "config/openysm_showcase_client/models/custom/showcase-fixture"
    manifest = model / "ysm.json"
    data = json.loads(manifest.read_text(encoding="utf-8"))
    data.update(owner="fixture", name="interop", version="1.0.0")
    data["metadata"] = {"name": "MXC interoperability test", "license": {"type": "CC0-1.0"},
                        "authors": [{"name": "Fixture author"}, {"name": "Fixture author", "role": "Asset test",
                                                                 "avatar": "sample-avatar.png"}]}
    settings = data["properties"]
    settings.update(default_texture="§aSurface", thumbnail="sample-avatar.png", gui_foreground="sample-avatar.png",
                    disable_preview_rotation=True, merge_multiline_expr=True)
    settings["extra_animation_buttons"][0]["config_forms"].extend([
        {"type": "checkbox", "title": "Toggle", "value": "v.roaming.fixture_toggle"},
        {"type": "range", "title": "Range", "value": "v.roaming.fixture_range", "step": 0.25, "min": 0, "max": 1},
    ])
    for target in ("vehicles", "projectiles"):
        data["files"][target] = [dict(entry, match=[key]) for key, entry in data["files"][target].items()]
    texture = "§aSurface.ztx" if ztx else "§aSurface.png"
    data["files"]["player"]["texture"] = [{"uv": texture, "normal": "normal.png", "specular": "specular.png"}]
    write_json(manifest, data)

    (model / "lang").mkdir()
    write_json(model / "lang/zh_cn.json", {"metadata.name": "自制兼容夹具", "extra_animation": "翻译"})
    for name, size, color in (("sample-avatar", 200, b"\x51\x82\xbc\xff"),
                              ("normal", 64, b"\x80\x80\xff\xff"), ("specular", 64, b"\xf0\x30\xa0\xff")):
        (model / f"{name}.png").write_bytes(rgba_png(size, color))
    if ztx:
        pixels = b"\x5b\x63\xc1\xff" * (64 * 64)
        frame = subprocess.run(["zstd", "-16", "-qc"], input=pixels, stdout=subprocess.PIPE, check=True).stdout
        (model / texture).write_bytes(b"ztx1" + struct.pack("<II", 64, 64) + frame)

    for name in ("main", "arm", "attached"):
        path = model / f"{name}.json"
        geometry = json.loads(path.read_text(encoding="utf-8"))
        geometry["minecraft:geometry"][0]["description"]["identifier"] = "geometry.fixture." + name
        write_json(path, geometry)
    path = model / "extra.animation.json"
    clips = json.loads(path.read_text(encoding="utf-8"))
    timeline = clips["animations"]["parity_loop"]["timeline"]
    timeline["0.2"][0] += " return; v.fixture_timeline = -99;"
    timeline["0.25"] = ["v.fixture_next_unit = 43;"]
    write_json(path, clips)
    subprocess.run(["ffmpeg", "-loglevel", "error", "-nostdin", "-y", "-f", "lavfi", "-i",
                    "sine=frequency=550:duration=0.2:sample_rate=48000", "-ac", "1", "-c:a", "libopus",
                    str(model / "sounds/fixture_pop.ogg")], check=True)
    return model


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="New test directory")
    parser.add_argument("--ztx", action="store_true", help="Generate a ztx1 base texture using the zstd CLI")
    args = parser.parse_args()
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=False)
    print(make_sources(output, args.ztx))


if __name__ == "__main__":
    main()
