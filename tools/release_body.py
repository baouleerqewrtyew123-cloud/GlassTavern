#!/usr/bin/env python3
"""Сборка файлов релиза GlassTavern: update.json и тело релиза с баннерами и EN/RU заметками.

ВНИМАНИЕ: в релиз кладём МИНИМУМ файлов — только APK и update.json (нужен приложению для OTA).
Баннеры — это SVG в репозитории (assets/hero-*.svg, assets/features-*.svg), в теле релиза они
подключены по прямым ссылкам на raw.githubusercontent.com, а не залиты ассетами.
Локализация (README.en/ru, LOCALIZATION.md, заметки) тоже живёт в репозитории, ссылки — в теле релиза.

Использование:
  python3 tools/release_body.py <version> <vc> <size> <sha256> <owner/repo> <tag> <out_dir>
"""
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def main() -> int:
    if len(sys.argv) != 8:
        print(__doc__)
        return 2
    ver, vc, size, sha, repo, tag = sys.argv[1:7]
    out = Path(sys.argv[7])
    out.mkdir(parents=True, exist_ok=True)
    base = f"https://github.com/{repo}/releases/download/{tag}"
    raw = f"https://raw.githubusercontent.com/{repo}/main"
    web = f"https://github.com/{repo}"

    # 1) манифест OTA (единственный дополнительный файл в релизе — нужен приложению)
    info = {
        "version": ver,
        "vc": int(vc),
        "size": int(size),
        "sha": sha,
        "notes": "Same-version handshake, sticky developer link, LAN/FTP fallback to bridge, pinned-key diagnostics, wake lock. / "
                 "Рукопожатие для одной версии, стабильная связь с разработчиком, откат LAN/FTP на мост, диагностика привязки ключа, wake lock.",
        "src": "http",
        "ref": f"{base}/GlassTavern-{ver}.apk",
        "ts": 0,
    }
    (out / "update.json").write_text(json.dumps(info, ensure_ascii=False, indent=2), encoding="utf-8")

    # 2) заметки EN (приоритет) и RU
    subs = {
        "@VERSION@": ver,
        "@VC@": vc,
        "@SIZE@": str(size),
        "@SHA@": sha,
        "@REPO@": web,
    }

    def render(text: str) -> str:
        for k, v in subs.items():
            text = text.replace(k, v)
        return text.strip() + "\n"

    en = render((ROOT / "release/RELEASE-NOTES.en.md").read_text(encoding="utf-8"))
    ru = render((ROOT / "release/RELEASE-NOTES.ru.md").read_text(encoding="utf-8"))

    # 3) тело релиза: баннеры по ссылкам из репозитория (не ассеты), English first, then Русский
    body = "\n".join([
        f"![GlassTavern {ver} — English]({raw}/assets/hero-en.svg)",
        "",
        f"![GlassTavern {ver} — highlights (EN)]({raw}/assets/features-en.svg)",
        "",
        en,
        "---",
        "",
        f"![GlassTavern {ver} — Русский]({raw}/assets/hero-ru.svg)",
        "",
        f"![GlassTavern {ver} — что нового (RU)]({raw}/assets/features-ru.svg)",
        "",
        ru,
        "---",
        "",
        "## Files in this release / Файлы релиза",
        "",
        f"- **`GlassTavern-{ver}.apk`** — the app (install this) · приложение (ставить это)",
        "- **`update.json`** — OTA manifest used by the in-app updater · манифест для обновления из приложения",
        "",
        f"SHA-256 of `GlassTavern-{ver}.apk`: `{sha}`",
        "",
        f"Docs · документация: [`README.en.md`]({web}/blob/main/README.md) · "
        f"[`README.ru.md`]({web}/blob/main/README.ru.md) · "
        f"[`LOCALIZATION.md`]({web}/blob/main/LOCALIZATION.md) · "
        f"[Release notes EN]({web}/blob/main/release/RELEASE-NOTES.en.md) · "
        f"[Release notes RU]({web}/blob/main/release/RELEASE-NOTES.ru.md)",
        "",
    ])
    (out / "body.md").write_text(body, encoding="utf-8")
    print(f"release files ready in {out}: {', '.join(sorted(p.name for p in out.iterdir()))}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
