#!/usr/bin/env python3
"""Сборка файлов релиза GlassTavern: update.json, локализованные заметки (EN — приоритетный, RU — вторым)
и тело релиза с баннерами. Запускается из GitHub Actions; локально тоже работает.

Использование:
  python3 tools/release_body.py <version> <vc> <size> <sha256> <owner/repo> <tag> <out_dir>
"""
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FILES = ("README.en.md", "README.ru.md", "RELEASE-NOTES.en.md", "RELEASE-NOTES.ru.md")


def main() -> int:
    if len(sys.argv) != 8:
        print(__doc__)
        return 2
    ver, vc, size, sha, repo, tag = sys.argv[1:7]
    out = Path(sys.argv[7])
    out.mkdir(parents=True, exist_ok=True)
    base = f"https://github.com/{repo}/releases/download/{tag}"

    # 1) манифест OTA
    info = {
        "version": ver,
        "vc": int(vc),
        "size": int(size),
        "sha": sha,
        "notes": "Group chats, Frosted Glass, silent background work, performance, reliable client link. / "
                 "Групповые чаты, Frosted Glass, фон без уведомления, оптимизация, надёжная связь с клиентом.",
        "src": "http",
        "ref": f"{base}/GlassTavern-{ver}.apk",
        "ts": 0,
    }
    (out / "update.json").write_text(json.dumps(info, ensure_ascii=False, indent=2), encoding="utf-8")

    # 2) заметки и локализация
    subs = {
        "@VERSION@": ver,
        "@VC@": vc,
        "@SIZE@": str(size),
        "@SHA@": sha,
        "@REPO@": f"https://github.com/{repo}",
    }

    def render(text: str) -> str:
        for k, v in subs.items():
            text = text.replace(k, v)
        return text.strip() + "\n"

    en = render((ROOT / "release/RELEASE-NOTES.en.md").read_text(encoding="utf-8"))
    ru = render((ROOT / "release/RELEASE-NOTES.ru.md").read_text(encoding="utf-8"))
    (out / "RELEASE-NOTES.en.md").write_text(en, encoding="utf-8")
    (out / "RELEASE-NOTES.ru.md").write_text(ru, encoding="utf-8")
    (out / "README.en.md").write_text(render((ROOT / "README.md").read_text(encoding="utf-8")), encoding="utf-8")
    (out / "README.ru.md").write_text(render((ROOT / "README.ru.md").read_text(encoding="utf-8")), encoding="utf-8")
    (out / "LOCALIZATION.md").write_text((ROOT / "LOCALIZATION.md").read_text(encoding="utf-8"), encoding="utf-8")

    # 3) тело релиза: English first (primary), then Русский, with banners
    body = "\n".join([
        f"![GlassTavern {ver} — English]({base}/hero-en.png)",
        "",
        f"![GlassTavern {ver} — highlights (EN)]({base}/features-en.png)",
        "",
        en,
        "---",
        "",
        f"![GlassTavern {ver} — Русский]({base}/hero-ru.png)",
        "",
        f"![GlassTavern {ver} — что нового (RU)]({base}/features-ru.png)",
        "",
        ru,
        "---",
        "",
        "<sub>EN is the primary language · приоритетный язык — английский · assets: "
        + " · ".join(f"`{n}`" for n in (
            f"GlassTavern-{ver}.apk", "SHA256SUMS.txt", "update.json",
            "hero-en.png", "hero-ru.png", "features-en.png", "features-ru.png", *FILES, "LOCALIZATION.md",
        ))
        + "</sub>",
        "",
    ])
    (out / "body.md").write_text(body, encoding="utf-8")
    print(f"release files ready in {out}: {', '.join(sorted(p.name for p in out.iterdir()))}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
