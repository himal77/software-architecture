#!/usr/bin/env python3
"""Build a single-file, offline HTML book from the learning journal.

Usage:  python book/build_book.py        (needs: pip install markdown)
Output: book/index.html   (open it in any browser)

Re-run after adding new notes; new days are picked up automatically.
"""
import html
import json
import re
from pathlib import Path

import markdown

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "book" / "index.html"

# (chapter number, title, first day, last day) — from 90-day-curriculum.md
CHAPTERS = [
    (1, "The Architect's Mindset", 1, 3),
    (2, "Distributed Systems Theory", 4, 10),
    (3, "Networking & Protocols", 11, 15),
    (4, "API Design Patterns", 16, 20),
    (5, "Database Internals", 21, 28),
    (6, "Caching", 29, 33),
    (7, "Data Pipelines & Streaming", 34, 40),
    (8, "Scaling Strategies", 41, 45),
    (9, "Partitioning & Sharding", 46, 50),
    (10, "Advanced Patterns", 51, 55),
    (11, "Fault Tolerance", 56, 62),
    (12, "Observability", 63, 68),
    (13, "Infrastructure Patterns", 69, 73),
    (14, "Security Architecture", 74, 78),
    (15, "Classic System Designs", 79, 85),
    (16, "Architecture Defense", 86, 90),
]
# Chapters after this one were written ahead of the author's own study and carry a draft banner.
STUDIED_THROUGH = 5
DRAFT_BANNER = ("> **Draft.** This chapter's companion material was written from standard industry "
                "knowledge before the author studied the chapter. Review it against your own notes "
                "before relying on it.\n\n")

APPENDICES = [
    ("concepts", "Appendix A — Concept Reference"),
    ("designs", "Appendix B — System Designs"),
    ("case-studies", "Appendix C — Case Studies"),
]


def title_of(text, fallback):
    m = re.search(r"^#\s+(.+)$", text, re.M)
    return m.group(1).strip() if m else fallback


def day_of(path):
    m = re.match(r"day(\d+)", path.stem)
    return int(m.group(1)) if m else None


def concept_day(text):
    m = re.search(r"Day\s+(\d+)", text[:400])
    return int(m.group(1)) if m else 999


def collect():
    """Return list of parts: (part_title, [section dicts])."""
    parts = []
    notes = {}
    for p in sorted((ROOT / "notes").glob("day*.md")):
        d = day_of(p)
        if d is not None:
            notes[d] = p
    for num, name, lo, hi in CHAPTERS:
        days = [d for d in sorted(notes) if lo <= d <= hi]
        secs = [section(notes[d], f"notes/{notes[d].name}") for d in days]
        secs += chapter_extras(num, name)
        if not secs:
            continue
        parts.append((f"Chapter {num} — {name}", secs))
    for folder, label in APPENDICES:
        files = sorted((ROOT / folder).glob("*.md"))
        if not files:
            continue
        secs = [section(f, f"{folder}/{f.name}") for f in files]
        if folder == "concepts":
            secs.sort(key=lambda s: (concept_day(s["raw"]), s["title"].lower()))
        parts.append((label, secs))
    return parts


def virtual_section(rel, title, raw, extra_html=""):
    return {
        "rel": rel,
        "id": re.sub(r"[^a-z0-9]+", "-", rel.lower()).strip("-"),
        "title": title,
        "raw": raw,
        "extra_html": extra_html,
    }


def banner(num):
    return DRAFT_BANNER if num > STUDIED_THROUGH else ""


def chapter_extras(num, name):
    """Worked examples, quiz and runnable project for chapter `num` (all optional)."""
    tag = f"ch{num:02d}"
    cdirs = sorted((ROOT / "chapters").glob(f"{tag}-*"))
    pdirs = sorted((ROOT / "tradewind").glob(f"{tag}-*"))
    out = []
    if cdirs:
        ex = cdirs[0] / "examples.md"
        if ex.exists():
            out.append(virtual_section(f"chapters/{tag}/examples", f"Ch {num} · Worked Examples",
                                       banner(num) + ex.read_text(encoding="utf-8")))
        qz = cdirs[0] / "quiz.json"
        if qz.exists():
            data = json.loads(qz.read_text(encoding="utf-8"))
            sid = f"chapters-{tag}-quiz"
            out.append(virtual_section(f"chapters/{tag}/quiz", f"Ch {num} · Quiz",
                                       f"# {data.get('title', f'Chapter {num} Quiz')}\n\n" + banner(num),
                                       render_quiz(data, sid)))
    if pdirs:
        pdir = pdirs[0]
        readme = pdir / "README.md"
        raw = readme.read_text(encoding="utf-8") if readme.exists() else f"# Chapter {num} Project\n"
        raw = raw.replace("\n", "\n\n" + banner(num), 1) if num > STUDIED_THROUGH else raw
        out.append(virtual_section(f"tradewind/{tag}/project", f"Ch {num} · Project",
                                   raw, render_sources(pdir)))
    return out


def render_sources(pdir):
    files = sorted(list((pdir / "src").rglob("*.java")) + list((pdir / "src").rglob("*.sql"))
                   + list((pdir / "src").rglob("*.yml")) + list((pdir / "src").rglob("*.yaml"))
                   + list((pdir / "src").rglob("*.properties")) + list((pdir / "src").rglob("*.json")))
    if not files:
        return ""
    main = [f for f in files if "src/main" in f.as_posix()]
    test = [f for f in files if "src/test" in f.as_posix()]

    def block(fs, label):
        items = []
        for f in fs:
            rel = f.relative_to(pdir).as_posix()
            code = html.escape(f.read_text(encoding="utf-8"))
            items.append(f"<details class=src><summary>{html.escape(rel)}</summary>"
                         f"<pre><code>{code}</code></pre></details>")
        return f"<h2>{label}</h2>" + "".join(items) if items else ""

    return block(main, "Source code") + block(test, "Tests (run these to verify the concepts)")


def render_quiz(data, sid):
    qs = []
    for i, q in enumerate(data["questions"]):
        multi = len(q["answer"]) > 1
        opts = "".join(
            f'<label><input type="checkbox" data-i="{j}"> {html.escape(o)}</label>'
            for j, o in enumerate(q["options"])
        )
        hint = "Select all that apply" if multi else "Select one"
        qs.append(
            f'<div class="qq" data-answer="{",".join(map(str, q["answer"]))}">'
            f'<p class="qt"><b>{i + 1}.</b> {html.escape(q["q"])} <em>({hint})</em></p>'
            f'<div class="opts">{opts}</div>'
            f'<div class="why" hidden>{html.escape(q.get("explain", ""))}</div></div>'
        )
    return (f'<div class="quiz" id="{sid}-box">{"".join(qs)}'
            f'<p><button class="qcheck">Check answers</button> '
            f'<button class="qreset">Reset</button> <span class="qscore"></span></p></div>')


def section(path, rel):
    raw = path.read_text(encoding="utf-8")
    return {
        "rel": rel,
        "id": re.sub(r"[^a-z0-9]+", "-", rel[:-3].lower()).strip("-"),
        "title": title_of(raw, path.stem),
        "raw": raw,
    }


def render(parts):
    md = markdown.Markdown(
        extensions=["tables", "fenced_code", "sane_lists", "toc", "attr_list"],
        extension_configs={"toc": {"permalink": False}},
    )
    by_rel = {s["rel"]: s["id"] for _, secs in parts for s in secs}

    def fix_links(body, rel):
        base = Path(rel).parent

        def repl(m):
            href = m.group(1)
            if re.match(r"^(https?:|mailto:|#)", href):
                return m.group(0)
            target = (base / href.split("#")[0]).as_posix()
            target = str(Path(target)).replace("\\", "/")
            parts_ = []
            for seg in target.split("/"):
                if seg == "..":
                    if parts_:
                        parts_.pop()
                elif seg != ".":
                    parts_.append(seg)
            key = "/".join(parts_)
            if key in by_rel:
                return f'href="#{by_rel[key]}"'
            return 'href="#" title="not part of the book"'

        return re.sub(r'href="([^"]*)"', repl, body)

    for _, secs in parts:
        for s in secs:
            md.reset()
            body = md.convert(s["raw"])
            # section ids must not collide with heading ids: prefix headings
            body = re.sub(
                r'(<h[1-6] id=")([^"]+)"',
                lambda m: f'{m.group(1)}{s["id"]}--{m.group(2)}"',
                body,
            )
            s["html"] = fix_links(body, s["rel"]) + s.get("extra_html", "")


CSS = """
:root{--bg:#fbf9f4;--fg:#222;--muted:#777;--side:#f0ece2;--line:#ddd6c6;--accent:#8b2e1f;--code:#f1ede2;--codefg:#222}
[data-theme=dark]{--bg:#16181d;--fg:#d9d7d0;--muted:#8a8a8a;--side:#1d2027;--line:#2d313a;--accent:#e0a458;--code:#20242c;--codefg:#d9d7d0}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--fg);font:18px/1.7 Georgia,'Times New Roman',serif}
#side{position:fixed;top:0;bottom:0;left:0;width:320px;overflow-y:auto;background:var(--side);border-right:1px solid var(--line);padding:16px 14px;font:14px/1.45 system-ui,sans-serif}
#side h1{font:700 17px/1.3 Georgia,serif;margin:4px 0 10px}
#side input{width:100%;padding:7px 9px;margin-bottom:10px;border:1px solid var(--line);border-radius:6px;background:var(--bg);color:var(--fg)}
#side details{margin:6px 0}
#side summary{cursor:pointer;font-weight:700;padding:3px 0}
#side a{display:block;color:var(--fg);text-decoration:none;padding:3px 8px;border-radius:5px}
#side a:hover{background:var(--line)}
#side a.on{background:var(--accent);color:#fff}
#main{margin-left:320px;padding:48px 24px 90px}
article{max-width:780px;margin:0 auto}
article h1{font-size:2em;line-height:1.25;border-bottom:2px solid var(--accent);padding-bottom:.3em;margin-top:0}
article h2{margin-top:2em;font-size:1.5em;border-bottom:1px solid var(--line)}
article h3{margin-top:1.6em}
article a{color:var(--accent)}
article blockquote{margin:1em 0;padding:.2em 1em;border-left:4px solid var(--accent);color:var(--muted)}
pre{background:var(--code);color:var(--codefg);padding:14px 16px;border-radius:6px;overflow-x:auto;font:13.5px/1.5 Consolas,Menlo,monospace;border:1px solid var(--line)}
code{font-family:Consolas,Menlo,monospace;font-size:.88em;background:var(--code);padding:1px 5px;border-radius:4px}
pre code{background:none;padding:0;font-size:inherit}
table{border-collapse:collapse;margin:1.2em 0;font:15px/1.5 system-ui,sans-serif;display:block;overflow-x:auto}
th,td{border:1px solid var(--line);padding:6px 10px;text-align:left;vertical-align:top}
th{background:var(--side)}
hr{border:0;border-top:1px solid var(--line);margin:2em 0}
.part{font:600 13px system-ui,sans-serif;color:var(--accent);text-transform:uppercase;letter-spacing:.08em;margin-bottom:6px}
nav.pn{display:flex;justify-content:space-between;gap:12px;margin-top:3em;font:15px system-ui,sans-serif}
nav.pn a{color:var(--accent);text-decoration:none;max-width:48%}
#bar{position:fixed;top:10px;right:14px;display:flex;gap:6px;z-index:5}
#bar button{font:13px system-ui;padding:5px 10px;border:1px solid var(--line);border-radius:6px;background:var(--side);color:var(--fg);cursor:pointer}
section.s{display:none}section.s.on{display:block}
.quiz .qq{border:1px solid var(--line);border-radius:8px;padding:12px 16px;margin:14px 0;background:var(--side)}
.quiz .qt{margin:0 0 8px}.quiz .opts label{display:block;padding:4px 6px;border-radius:5px;cursor:pointer;font:16px/1.5 system-ui,sans-serif}
.quiz .opts input{margin-right:8px}
.quiz .opts label.ok{background:rgba(46,160,67,.25)}.quiz .opts label.bad{background:rgba(207,34,46,.25)}
.quiz .opts label.miss{outline:2px dashed #2ea043}
.quiz .why{margin-top:8px;font:15px/1.5 system-ui,sans-serif;color:var(--muted)}
.quiz .qq.right{border-color:#2ea043}.quiz .qq.wrong{border-color:#cf222e}
.quiz button{font:15px system-ui;padding:7px 14px;border:1px solid var(--accent);background:var(--accent);color:#fff;border-radius:6px;cursor:pointer}
.quiz button.qreset{background:none;color:var(--accent)}.qscore{font:700 17px system-ui;margin-left:10px}
details.src{margin:6px 0}details.src summary{cursor:pointer;font:600 14px Consolas,monospace;color:var(--accent)}
#menu{display:none}
@media(max-width:900px){#side{transform:translateX(-100%);transition:.2s;z-index:4;width:290px}#side.open{transform:none}#main{margin-left:0;padding:60px 16px}#menu{display:block}}
@media print{#side,#bar,nav.pn{display:none}#main{margin:0;padding:0}section.s{display:block;page-break-before:always}body{font-size:12pt;background:#fff;color:#000}}
"""

JS = """
const secs=[...document.querySelectorAll('section.s')];
const links=[...document.querySelectorAll('#side a[data-id]')];
function show(id){
  if(!id||!document.getElementById(id))id=secs[0].id;
  secs.forEach(s=>s.classList.toggle('on',s.id===id));
  links.forEach(a=>{const on=a.dataset.id===id;a.classList.toggle('on',on);
    if(on){a.closest('details').open=true;a.scrollIntoView({block:'nearest'})}});
  window.scrollTo(0,0);document.getElementById('side').classList.remove('open');
  localStorage.setItem('lastSection',id);
}
function route(){
  const h=decodeURIComponent(location.hash.slice(1));
  if(!h){show(localStorage.getItem('lastSection'));return}
  if(document.getElementById(h)&&document.getElementById(h).classList.contains('s')){show(h);return}
  const el=document.getElementById(h);
  if(el){const s=el.closest('section.s');show(s.id);el.scrollIntoView()}
}
addEventListener('hashchange',route);route();
document.getElementById('q').addEventListener('input',e=>{
  const q=e.target.value.toLowerCase().trim();
  links.forEach(a=>{
    const s=document.getElementById(a.dataset.id);
    const hit=!q||a.textContent.toLowerCase().includes(q)||s.textContent.toLowerCase().includes(q);
    a.style.display=hit?'block':'none';
  });
  document.querySelectorAll('#side details').forEach(d=>{if(q)d.open=true});
});
document.getElementById('theme').onclick=()=>{
  const d=document.documentElement;const n=d.dataset.theme==='dark'?'light':'dark';
  d.dataset.theme=n;localStorage.setItem('theme',n)};
document.documentElement.dataset.theme=localStorage.getItem('theme')||'light';
document.getElementById('menu').onclick=()=>document.getElementById('side').classList.toggle('open');
document.querySelectorAll('.quiz').forEach(box=>{
  const qs=[...box.querySelectorAll('.qq')];
  box.querySelector('.qcheck').onclick=()=>{
    let right=0;
    qs.forEach(q=>{
      const ans=q.dataset.answer.split(',').map(Number);
      const boxes=[...q.querySelectorAll('input')];
      let ok=true;
      boxes.forEach((b,j)=>{
        const label=b.parentElement;label.classList.remove('ok','bad','miss');
        const should=ans.includes(j);
        if(b.checked&&should)label.classList.add('ok');
        else if(b.checked&&!should){label.classList.add('bad');ok=false}
        else if(!b.checked&&should){label.classList.add('miss');ok=false}
      });
      q.classList.toggle('right',ok);q.classList.toggle('wrong',!ok);
      q.querySelector('.why').hidden=false;if(ok)right++;
    });
    box.querySelector('.qscore').textContent='Score: '+right+' / '+qs.length;
  };
  box.querySelector('.qreset').onclick=()=>{
    box.querySelectorAll('input').forEach(b=>b.checked=false);
    box.querySelectorAll('label').forEach(l=>l.classList.remove('ok','bad','miss'));
    qs.forEach(q=>{q.classList.remove('right','wrong');q.querySelector('.why').hidden=true});
    box.querySelector('.qscore').textContent='';
  };
});
document.addEventListener('keydown',e=>{
  if(e.target.tagName==='INPUT')return;
  const i=secs.findIndex(s=>s.classList.contains('on'));
  if(e.key==='ArrowRight'&&i<secs.length-1)location.hash=secs[i+1].id;
  if(e.key==='ArrowLeft'&&i>0)location.hash=secs[i-1].id;
});
"""


def build(parts):
    flat = [(pt, s) for pt, secs in parts for s in secs]
    toc = []
    for pt, secs in parts:
        items = "".join(
            f'<a data-id="{s["id"]}" href="#{s["id"]}">{html.escape(s["title"])}</a>'
            for s in secs
        )
        toc.append(f"<details><summary>{html.escape(pt)}</summary>{items}</details>")
    body = []
    for i, (pt, s) in enumerate(flat):
        prev = flat[i - 1][1] if i else None
        nxt = flat[i + 1][1] if i < len(flat) - 1 else None
        pn = "<nav class=pn><span>%s</span><span>%s</span></nav>" % (
            f'<a href="#{prev["id"]}">&larr; {html.escape(prev["title"])}</a>' if prev else "",
            f'<a href="#{nxt["id"]}">{html.escape(nxt["title"])} &rarr;</a>' if nxt else "",
        )
        body.append(
            f'<section class="s" id="{s["id"]}"><article>'
            f'<div class="part">{html.escape(pt)}</div>{s["html"]}{pn}</article></section>'
        )
    return f"""<!doctype html><html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>System Architecture — A 90-Day Journey</title><style>{CSS}</style></head><body>
<div id="bar"><button id="menu">Contents</button><button id="theme">Light / Dark</button></div>
<aside id="side"><h1>System Architecture<br><small>A 90-Day Journey</small></h1>
<input id="q" placeholder="Search the book…">{''.join(toc)}</aside>
<main id="main">{''.join(body)}</main><script>{JS}</script></body></html>"""


if __name__ == "__main__":
    parts = collect()
    render(parts)
    OUT.write_text(build(parts), encoding="utf-8")
    n = sum(len(s) for _, s in parts)
    print(f"Wrote {OUT} — {len(parts)} parts, {n} sections")
