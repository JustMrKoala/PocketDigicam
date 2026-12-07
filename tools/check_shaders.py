#!/usr/bin/env python3
"""Compile every GLSL shader in render/Shaders.kt with glslangValidator (GLSL ES 3.00).

Catches syntax and type errors offline, before the app runs on a device.
Requires glslangValidator on PATH (apt install glslang-tools).
"""
import pathlib
import re
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/com/pocketdigicam/render/Shaders.kt"


def main() -> int:
    text = SRC.read_text()
    raw = dict(re.findall(r'const val (\w+) = """(.*?)"""', text, re.S))
    targets = {
        "vertex.vert": ("vert", raw["VERTEX"]),
        "look.frag": ("frag", raw["LOOK"]),
        "blocks.frag": ("frag", raw["BLOCKS"]),
        "present.frag": ("frag", raw["PRESENT_2D"]),
        "resample_oes.frag": ("frag", raw["RESAMPLE_OES"]),
        "resample_2d.frag": ("frag", raw["RESAMPLE_2D"]),
    }
    ok = True
    with tempfile.TemporaryDirectory() as tmp:
        for name, (stage, source) in targets.items():
            path = pathlib.Path(tmp) / name
            path.write_text(source)
            result = subprocess.run(
                ["glslangValidator", "-S", stage, str(path)],
                capture_output=True, text=True,
            )
            ok &= result.returncode == 0
            print(("OK   " if result.returncode == 0 else "FAIL ") + name)
            if result.returncode != 0:
                print(result.stdout, result.stderr)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
