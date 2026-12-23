#!/usr/bin/env python3
"""Turns a Hyundai owner's manual PDF into a .manual.zip that the app can import.

    python3 build_pack.py MANUAL.pdf OUT.manual.zip

The manual is Hyundai's copyright: make packs for your own car and don't publish them.
Needs pdfplumber, pypdf, Pillow and poppler's pdftoppm. Written against the 2026 IONIQ 5
(NE1a) manual's layout.

The zip holds manual.json: {title, pages, sections: [{chapter, title, page, printed, blocks}]},
blocks being {t: h|sub|p|li|warning|caution|notice|img, x: text, src: picture, items: [blocks]},
and the pictures (figures and tables are cut from the rendered page) under img/.
"""
import io, json, multiprocessing, os, re, subprocess, sys, tempfile, zipfile

import pdfplumber
import pypdf
from PIL import Image

DPI = 170
TOP, BOTTOM = 44, 560          # running header and page number are outside these
BOXES = ("WARNING", "CAUTION", "NOTICE", "DANGER")


def norm(s):
    return re.sub(r"[^a-z0-9]", "", s.lower())


def overlap(a, b, pad=0):
    return a[0] < b[2] + pad and b[0] < a[2] + pad and a[1] < b[3] + pad and b[1] < a[3] + pad


def merge(boxes, pad):
    boxes = [list(b) for b in boxes]
    done = False
    while not done:
        done = True
        for i in range(len(boxes)):
            for j in range(i + 1, len(boxes)):
                a, b = boxes[i], boxes[j]
                if overlap(a, b, pad):
                    boxes[i] = [min(a[0], b[0]), min(a[1], b[1]), max(a[2], b[2]), max(a[3], b[3])]
                    del boxes[j]
                    done = False
                    break
            if not done:
                break
    return boxes


def figures(page):
    """Areas of the page to show as pictures: photos, drawings and tables."""
    W, H = page.width, page.height
    clip = lambda b: [max(0, b[0]), max(TOP, b[1]), min(W, b[2]), min(BOTTOM, b[3])]
    found = [clip((i["x0"], i["top"], i["x1"], i["bottom"])) for i in page.images]
    for t in page.find_tables():
        x0, y0, x1, y1 = t.bbox
        if y1 - y0 > 24 and len(t.cells) >= 2:
            found.append(clip(t.bbox))
    # Ruled tables that find_tables sees only part of (merged cells): anything with uprights.
    ruled = [(o["x0"], o["top"], o["x1"], o["bottom"]) for o in page.lines + page.rects
             if o["top"] > TOP and o["bottom"] < BOTTOM and not (o["x1"] - o["x0"] > 300 and o["bottom"] - o["top"] < 30)]
    uprights = [b for b in ruled if b[2] - b[0] < 1.5 and b[3] - b[1] > 12]
    for c in merge(ruled, 2):
        if c[3] - c[1] > 40 and c[2] - c[0] > 100 and any(overlap(u, c) for u in uprights):
            rows = [l for l in page.lines if l["x1"] - l["x0"] > 40 and c[1] - 2 < l["top"] < c[3] + 2 and l["x0"] < c[2] and l["x1"] > c[0]]
            found.append(clip((min([c[0]] + [l["x0"] for l in rows]), c[1], max([c[2]] + [l["x1"] for l in rows]), c[3])))
    # Drawings made of vectors: big clusters of curves (the warning triangle is far smaller).
    curves = [(c["x0"], c["top"], c["x1"], c["bottom"]) for c in page.curves if c["top"] > TOP and c["bottom"] < BOTTOM]
    found += [clip(b) for b in merge(curves, 4) if b[2] - b[0] > 60 and b[3] - b[1] > 45]
    found = [b for b in found if b[2] - b[0] > 24 and b[3] - b[1] > 16]
    return merge(found, 2)


def read_page(args):
    path, number = args
    with pdfplumber.open(path, pages=[number]) as pdf:
        page = pdf.pages[0]
        figs = figures(page)
        rules = sorted(l["top"] for l in page.lines if l["x1"] - l["x0"] > 300 and abs(l["top"] - l["bottom"]) < 1)
        rules += sorted(r["top"] for r in page.rects if r["width"] > 300 and r["height"] < 2)
        lines = []
        inside = [[] for _ in figs]
        for l in page.extract_text_lines(return_chars=True, x_tolerance=1.5):
            c = l["chars"][0]
            if l["top"] < TOP or l["top"] > BOTTOM:
                continue
            mid = ((l["x0"] + l["x1"]) / 2, (l["top"] + l["bottom"]) / 2)
            hit = next((i for i, f in enumerate(figs) if f[0] - 1 <= mid[0] <= f[2] + 1 and f[1] - 1 <= mid[1] <= f[3] + 1), None)
            if hit is not None:
                inside[hit].append(l["text"])
                continue
            if c["size"] < 6.8:    # picture file names printed under figures
                continue
            color = c.get("non_stroking_color") or ()
            blue = len(color) == 4 and color[0] > 0.9 and 0.2 < color[1] < 0.5
            lines.append(dict(x=l["x0"], y=l["top"], size=c["size"], font=c["fontname"], blue=blue, text=l["text"].strip()))
    return number, figs, inside, lines, sorted(rules)


def blocks_for(lines, figs, inside, rules, render):
    """The page's content in reading order, as (y, block) pairs."""
    items = [(l["y"], "line", l) for l in lines] + [(f[1], "fig", i) for i, f in enumerate(figs)]
    items.sort(key=lambda t: t[0])
    out, box, last = [], None, None

    def add(y, block):
        if box is not None:
            box["items"].append(block)
        else:
            out.append((y, block))

    for y, kind, v in items:
        if box is not None and y > box["_end"]:
            box, last = None, None
        if kind == "fig":
            add(y, {"t": "img", "src": render(figs[v]), "x": " ".join(inside[v])})
            last = None
            continue
        text, size = v["text"], v["size"]
        word = text.split()[-1] if text else ""
        if size >= 10.5 and word in BOXES and len(text) <= 12:
            box = {"t": word.lower(), "items": [], "_end": next((r for r in rules if r > y + 22), 10_000)}
            out.append((y, box))
            last = None
            continue
        bold = "Bold" in v["font"] or v["font"].endswith(("600n", "700n"))
        if size >= 13:
            kind_ = "h"
        elif size >= 10 or (bold and size >= 8.8 and len(text) < 90):
            kind_ = "sub"
        elif re.match(r"^[•\-–]\s", text):
            kind_ = "li"
        else:
            kind_ = "p"
        gap = y - last[0] if last else 99
        if last and kind_ == "p" and last[1]["t"] in ("p", "li") and gap < size * 1.35:
            last[1]["x"] += " " + text
            last = (y, last[1])
        elif last and kind_ in ("h", "sub") and last[1]["t"] == kind_ and gap < size * 1.5:
            last[1]["x"] += " " + text
            last = (y, last[1])
        else:
            block = {"t": kind_, "x": re.sub(r"^[•–-]\s+", "", text) if kind_ == "li" else text}
            add(y, block)
            last = (y, block)
    for _, b in out:
        b.pop("_end", None)
    return out


def outline(path):
    r = pypdf.PdfReader(path)
    out, chapter = [], None
    for item in r.outline:
        if isinstance(item, list):
            for sub in item:
                if not isinstance(sub, list):
                    out.append((chapter, sub.title.strip(), r.get_destination_page_number(sub) + 1))
        else:
            chapter = item.title.strip()
            out.append((chapter, chapter, r.get_destination_page_number(item) + 1))
    return out, len(r.pages)


def main(src, dst):
    toc, total = outline(src)
    index_page = next((p for c, t, p in toc if t == "Index"), total + 1)
    toc = [e for e in toc if e[1] != "Index"]
    first = toc[0][2]
    numbers = range(first, index_page)
    with multiprocessing.Pool() as pool:
        pages = pool.map(read_page, [(src, n) for n in numbers], chunksize=8)

    tmp = tempfile.mkdtemp()
    pictures = {}
    streams = {}                   # page -> [(y, block)]
    printed = {}
    with pdfplumber.open(src) as pdf:
        for n in numbers:
            t = pdf.pages[n - 1].within_bbox((0, BOTTOM, pdf.pages[n - 1].width, pdf.pages[n - 1].height)).extract_text()
            if t and t.strip().isdigit():
                printed[n] = int(t.strip())
            pdf.pages[n - 1].close()
    for n, figs, inside, lines, rules in pages:
        rendered = []

        def render(f, n=n):
            if not rendered:
                base = os.path.join(tmp, "p")
                subprocess.run(["pdftoppm", "-r", str(DPI), "-f", str(n), "-l", str(n), "-singlefile", "-png", src, base], check=True)
                rendered.append(Image.open(base + ".png").convert("RGB"))
            s = DPI / 72
            crop = rendered[0].crop((int(f[0] * s) - 2, int(f[1] * s) - 2, int(f[2] * s) + 3, int(f[3] * s) + 3))
            name = f"img/{n:03d}_{int(f[1])}_{int(f[0])}.webp"
            buf = io.BytesIO()
            crop.save(buf, "WEBP", quality=72, method=4)
            pictures[name] = buf.getvalue()
            return name

        for l in lines:
            l["text"] = re.sub(r"\s*\.{4,}[.\s]*(\d+)", r" · p. \1", l["text"])
        streams[n] = blocks_for(lines, figs, inside, rules, render)

    # Where each section starts: its heading on its page, or the top of the page.
    starts = []
    for chapter, title, page in toc:
        y = next((y for y, b in streams.get(page, []) if b["t"] in ("h", "sub") and norm(b["x"]).startswith(norm(title)[:18])), 0)
        starts.append((page, y))
    sections = []
    for i, (chapter, title, page) in enumerate(toc):
        end = starts[i + 1] if i + 1 < len(toc) else (index_page, 0)
        blocks = []
        for n in range(page, min(end[0], index_page - 1) + 1):
            blocks += [b for y, b in streams.get(n, []) if starts[i] <= (n, y) < end]
        if blocks and blocks[0]["t"] in ("h", "sub") and norm(blocks[0]["x"]).startswith(norm(title)[:18]):
            blocks = blocks[1:]
        sections.append(dict(chapter=chapter, title=title, page=page, printed=printed.get(page), blocks=blocks))

    manual = dict(title="2026 IONIQ 5 Owner's Manual", pages=total, sections=sections)
    with zipfile.ZipFile(dst, "w") as z:
        z.writestr("manual.json", json.dumps(manual, ensure_ascii=False, separators=(",", ":")), zipfile.ZIP_DEFLATED)
        for name, data in pictures.items():
            z.writestr(name, data, zipfile.ZIP_STORED)
    print(len(sections), "sections,", len(pictures), "pictures,", os.path.getsize(dst), "bytes")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
