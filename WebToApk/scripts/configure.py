#!/usr/bin/env python3
"""
Mengisi template aplikasi dari input workflow:
  - app/src/main/assets/config.json      (URL + opsi WebView)
  - app/src/main/res/values/generated.xml (nama aplikasi + warna)
  - app/src/main/res/mipmap-*/ic_launcher*.png (ikon)
Lalu menulis app_id, slug, version ke $GITHUB_OUTPUT.

Input dibaca dari environment variable IN_* (lihat generate-apk.yml).
"""
import io
import json
import os
import re
import sys
import urllib.parse
import urllib.request
from html.parser import HTMLParser

from PIL import Image, ImageChops, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAIN = os.path.join(ROOT, "app", "src", "main")
UA = ("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36")
DENSITIES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
JAVA_KEYWORDS = {
    "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
    "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally", "float",
    "for", "goto", "if", "implements", "import", "instanceof", "int", "interface", "long", "native",
    "new", "package", "private", "protected", "public", "return", "short", "static", "strictfp",
    "super", "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void",
    "volatile", "while", "true", "false", "null",
}


def env(name, default=""):
    return (os.environ.get(name) or default).strip()


def env_bool(name, default):
    v = env(name, "true" if default else "false").lower()
    return v in ("1", "true", "yes", "on")


def fail(msg):
    print(f"::error::{msg}")
    sys.exit(1)


# ------------------------------------------------------------------ validasi

def normalize_url(url):
    if not url:
        fail("URL website wajib diisi")
    if not re.match(r"^https?://", url, re.I):
        url = "https://" + url
    p = urllib.parse.urlparse(url)
    if not p.netloc:
        fail(f"URL tidak valid: {url}")
    return url


def validate_package(pkg):
    pkg = pkg.strip().lower()
    parts = pkg.split(".")
    ok = len(parts) >= 2 and all(re.match(r"^[a-z][a-z0-9_]*$", p) and p not in JAVA_KEYWORDS for p in parts)
    if not ok:
        fail(f"Package ID tidak valid: '{pkg}'. Contoh yang benar: com.yudha.situsku "
             "(huruf kecil, minimal 2 bagian, tiap bagian diawali huruf)")
    return pkg


def normalize_color(c):
    c = c.strip()
    if not c.startswith("#"):
        c = "#" + c
    if re.match(r"^#[0-9a-fA-F]{3}$", c):
        c = "#" + "".join(ch * 2 for ch in c[1:])
    if not re.match(r"^#[0-9a-fA-F]{6}$", c):
        print(f"::warning::Warna '{c}' tidak valid, memakai #1E88E5")
        c = "#1E88E5"
    return c.upper()


def android_string(s):
    s = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    s = s.replace("\\", "\\\\").replace("'", "\\'").replace('"', '\\"')
    if s[:1] in ("@", "?"):
        s = "\\" + s
    return s


# ------------------------------------------------------------------ ikon

def fetch(url, timeout=15):
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read(), r.geturl()


class IconFinder(HTMLParser):
    def __init__(self):
        super().__init__()
        self.icons = []  # (score, href)

    def handle_starttag(self, tag, attrs):
        if tag != "link":
            return
        a = {k.lower(): (v or "") for k, v in attrs}
        rel = a.get("rel", "").lower()
        href = a.get("href", "")
        if not href or "icon" not in rel or href.lower().endswith(".svg"):
            return
        size = 0
        m = re.search(r"(\d+)x(\d+)", a.get("sizes", ""))
        if m:
            size = int(m.group(1))
        score = size + (500 if "apple-touch-icon" in rel else 0)
        self.icons.append((score, href))


def open_image(data):
    img = Image.open(io.BytesIO(data))
    if getattr(img, "format", "") == "ICO" and hasattr(img, "ico"):
        sizes = sorted(img.ico.sizes())
        if sizes:
            img.size = sizes[-1]
    img.load()
    return img.convert("RGBA")


def icon_from_site(url):
    candidates = []
    try:
        html, final_url = fetch(url)
        finder = IconFinder()
        finder.feed(html.decode("utf-8", errors="ignore"))
        for _, href in sorted(finder.icons, reverse=True):
            candidates.append(urllib.parse.urljoin(final_url, href))
        candidates.append(urllib.parse.urljoin(final_url, "/apple-touch-icon.png"))
        candidates.append(urllib.parse.urljoin(final_url, "/favicon.ico"))
    except Exception as e:
        print(f"Tidak bisa membuka situs untuk mencari ikon: {e}")
    host = urllib.parse.urlparse(url).netloc
    candidates.append(f"https://www.google.com/s2/favicons?domain={host}&sz=256")

    best = None
    for c in candidates:
        try:
            data, _ = fetch(c)
            img = open_image(data)
            print(f"Ikon kandidat {c} -> {img.size}")
            if best is None or img.size[0] > best.size[0]:
                best = img
            if best.size[0] >= 180:
                break
        except Exception:
            continue
    return best


def load_icon(spec, url):
    if spec:
        try:
            if re.match(r"^https?://", spec, re.I):
                data, _ = fetch(spec)
            else:
                with open(os.path.join(ROOT, spec), "rb") as f:
                    data = f.read()
            return open_image(data)
        except Exception as e:
            print(f"::warning::Ikon '{spec}' gagal dibaca ({e}), mencoba ikon dari situs")
    return icon_from_site(url)


def letter_icon(name, color):
    size = 512
    img = Image.new("RGBA", (size, size), color)
    d = ImageDraw.Draw(img)
    letter = (name.strip()[:1] or "W").upper()
    font = None
    for path in ("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
                 "/usr/share/fonts/truetype/liberation/LiberationSans-Bold.ttf"):
        if os.path.exists(path):
            font = ImageFont.truetype(path, 300)
            break
    if font is None:
        font = ImageFont.load_default()
    box = d.textbbox((0, 0), letter, font=font)
    w, h = box[2] - box[0], box[3] - box[1]
    d.text(((size - w) / 2 - box[0], (size - h) / 2 - box[1]), letter, fill="white", font=font)
    return img


def square(img):
    """Jadikan persegi; ikon kecil (favicon) ditaruh di tengah latar putih."""
    w, h = img.size
    side = max(w, h)
    small = side < 128
    canvas_side = 512
    canvas = Image.new("RGBA", (canvas_side, canvas_side), (255, 255, 255, 255) if small else (0, 0, 0, 0))
    target = int(canvas_side * (0.6 if small else 1.0))
    scale = target / side
    resample = Image.NEAREST if small and side <= 64 else Image.LANCZOS
    im = img.resize((max(1, int(w * scale)), max(1, int(h * scale))), resample)
    canvas.alpha_composite(im, ((canvas_side - im.size[0]) // 2, (canvas_side - im.size[1]) // 2))
    if not small and img.getextrema()[3][0] == 255 and w != h:
        # gambar non-persegi tanpa transparansi: isi sisa dengan putih
        bg = Image.new("RGBA", canvas.size, (255, 255, 255, 255))
        bg.alpha_composite(canvas)
        canvas = bg
    return canvas


def masked(img, shape):
    size = img.size[0]
    mask = Image.new("L", (size * 4, size * 4), 0)
    d = ImageDraw.Draw(mask)
    if shape == "circle":
        d.ellipse((0, 0, size * 4 - 1, size * 4 - 1), fill=255)
    else:
        d.rounded_rectangle((0, 0, size * 4 - 1, size * 4 - 1), radius=int(size * 4 * 0.22), fill=255)
    mask = mask.resize((size, size), Image.LANCZOS)
    out = img.copy()
    out.putalpha(ImageChops.multiply(img.getchannel("A"), mask))
    return out


def write_icons(img):
    base = square(img)
    for density, px in DENSITIES.items():
        folder = os.path.join(MAIN, "res", f"mipmap-{density}")
        os.makedirs(folder, exist_ok=True)
        resized = base.resize((px, px), Image.LANCZOS)
        masked(resized, "rounded").save(os.path.join(folder, "ic_launcher.png"))
        masked(resized, "circle").save(os.path.join(folder, "ic_launcher_round.png"))


# ------------------------------------------------------------------ main

def main():
    url = normalize_url(env("IN_URL", "https://example.com"))
    name = env("IN_APP_NAME", "Web App") or "Web App"
    pkg = validate_package(env("IN_PACKAGE_ID", "com.yudha.webapp"))
    color = normalize_color(env("IN_THEME_COLOR", "#1E88E5"))
    version = env("IN_VERSION_NAME", "1.0") or "1.0"
    if not re.match(r"^[0-9A-Za-z._-]{1,30}$", version):
        fail(f"Versi tidak valid: {version} (contoh: 1.0 atau 1.2.3)")

    config = {
        "url": url,
        "fullscreen": env_bool("IN_FULLSCREEN", False),
        "pull_to_refresh": env_bool("IN_PULL_TO_REFRESH", True),
        "desktop_mode": env_bool("IN_DESKTOP_MODE", False),
        "zoom": env_bool("IN_ZOOM", False),
        "keep_screen_on": env_bool("IN_KEEP_SCREEN_ON", False),
        "remote_config_url": env("IN_REMOTE_CONFIG_URL"),
        "custom_css": "",
        "custom_js": "",
    }
    os.makedirs(os.path.join(MAIN, "assets"), exist_ok=True)
    with open(os.path.join(MAIN, "assets", "config.json"), "w", encoding="utf-8") as f:
        json.dump(config, f, ensure_ascii=False, indent=2)

    with open(os.path.join(MAIN, "res", "values", "generated.xml"), "w", encoding="utf-8") as f:
        f.write('<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
                f'    <string name="app_name">{android_string(name)}</string>\n'
                f'    <color name="brand">{color}</color>\n'
                '    <color name="splash_bg">#FFFFFF</color>\n'
                '</resources>\n')

    img = load_icon(env("IN_ICON"), url) if env("IN_SKIP_NETWORK") != "1" else None
    if img is None:
        print("Ikon tidak ditemukan, membuat ikon huruf otomatis")
        img = letter_icon(name, color)
    write_icons(img)

    slug = re.sub(r"[^A-Za-z0-9]+", "-", name).strip("-") or "app"
    print(f"Aplikasi: {name} | {pkg} | v{version} | {url}")
    out = os.environ.get("GITHUB_OUTPUT")
    if out:
        with open(out, "a", encoding="utf-8") as f:
            f.write(f"app_id={pkg}\nslug={slug}\nversion={version}\nurl={url}\n")


if __name__ == "__main__":
    main()
