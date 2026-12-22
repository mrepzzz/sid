"""Turns an SVG into .icns (Mac) or .ico (Windows): icons.py in.svg out.icns|out.ico"""
import os, struct, subprocess, sys, tempfile
src, out = sys.argv[1:3]
def png(size, path):
    subprocess.run(["sips", "-s", "format", "png", "-z", str(size), str(size), src, "--out", path], check=True, stdout=subprocess.DEVNULL)
with tempfile.TemporaryDirectory() as d:
    if out.endswith(".icns"):
        s = os.path.join(d, "i.iconset"); os.mkdir(s)
        for n in (16, 32, 128, 256, 512):
            png(n, f"{s}/icon_{n}x{n}.png"); png(n * 2, f"{s}/icon_{n}x{n}@2x.png")
        subprocess.run(["iconutil", "-c", "icns", s, "-o", out], check=True)
    else:
        sizes, blobs = (16, 24, 32, 48, 64, 128, 256), []
        for n in sizes:
            p = f"{d}/{n}.png"; png(n, p); blobs.append(open(p, "rb").read())
        head, at = struct.pack("<HHH", 0, 1, len(sizes)), 6 + 16 * len(sizes)
        for n, b in zip(sizes, blobs):
            head += struct.pack("<BBBBHHII", n % 256, n % 256, 0, 0, 1, 32, len(b), at); at += len(b)
        open(out, "wb").write(head + b"".join(blobs))
