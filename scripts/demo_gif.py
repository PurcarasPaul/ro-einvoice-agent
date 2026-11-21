#!/usr/bin/env python3
"""Renders docs/demo.gif from the REAL output of the commands below (nothing is typed by hand).

Usage: python scripts/demo_gif.py   (needs Pillow and the built jar; makes 2 requests to ANAF)
"""
import os
import subprocess
import sys

from PIL import Image, ImageDraw, ImageFont

COMMANDS = [
    ("./einvoice validate samples/broken-invoice.xml --official", None),
    ("./einvoice lookup RO4267117", 9),
    ("./einvoice eval --mode baseline", -4),
]
if os.path.isdir("eval/cassettes/demo"):
    COMMANDS.insert(0, ("./einvoice extract samples/invoice-scan.txt --fixtures eval/golden/companies.json --replay --quiet", None))

COLS, ROWS, SIZE = 104, 26, 15
FONT_PATHS = ["C:/Windows/Fonts/CascadiaMono.ttf", "C:/Windows/Fonts/consola.ttf",
              "/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf"]
font = next(ImageFont.truetype(p, SIZE) for p in FONT_PATHS if os.path.exists(p))
cw = int(font.getlength("M"))
ch = SIZE + 5
W, H = COLS * cw + 24, ROWS * ch + 44
BG, FG, DIM, OK, BAD, PROMPT = (24, 26, 33), (220, 223, 228), (130, 137, 150), (110, 200, 120), (235, 110, 100), (120, 170, 255)


def run(cmd):
    java = cmd.replace("./einvoice", "java -jar target/ro-einvoice-agent.jar")
    out = subprocess.run(java, shell=True, capture_output=True, text=True, encoding="utf-8").stdout
    return [l.rstrip()[:COLS] for l in out.splitlines()]


def color(line):
    if line.startswith("$ "):
        return PROMPT
    if "INVALID" in line or line.strip().startswith("[BR") or "error" in line:
        return BAD
    if line.startswith("VALID") or " VALID " in line or "found" in line:
        return OK
    if line.strip().startswith("case-") or line.strip().startswith("model call"):
        return DIM
    return FG


def frame(lines):
    img = Image.new("RGB", (W, H), BG)
    d = ImageDraw.Draw(img)
    for i, c in enumerate([(235, 100, 90), (240, 190, 80), (110, 200, 120)]):
        d.ellipse((12 + i * 20, 10, 24 + i * 20, 22), fill=c)
    d.text((W // 2 - 120, 8), "ro-einvoice-agent - demo (real output)", font=font, fill=DIM)
    for i, line in enumerate(lines[-ROWS:]):
        d.text((12, 34 + i * ch), line, font=font, fill=color(line))
    return img


frames, durations, screen = [], [], []
for cmd, keep in COMMANDS:
    out = run(cmd)
    if keep is not None:
        out = out[:keep] if keep > 0 else ["  ..."] + out[keep:]
    typed = "$ "
    screen.append(typed)
    for k in range(0, len(cmd) + 1, 4):
        screen[-1] = "$ " + cmd[:k]
        frames.append(frame(screen))
        durations.append(40)
    screen[-1] = "$ " + cmd
    for k in range(0, len(out), 3):
        screen.extend(out[k:k + 3])
        frames.append(frame(screen))
        durations.append(120)
    frames.append(frame(screen))
    durations.append(2600)
    screen.append("")

out = "docs/demo.gif"
frames[0].save(out, save_all=True, append_images=frames[1:], duration=durations, loop=0, optimize=True)
print(out, len(frames), "frames", os.path.getsize(out) // 1024, "KB", file=sys.stderr)
