#!/usr/bin/env python3
"""Rechnet für die Paketauswahl im Setup aus, wie viel jedes Paket mit seinen noch fehlenden Abhängigkeiten
installiert belegt, und schreibt app/src/main/assets/packages.json.

    scripts/package-sizes.py <db-ordner> <image-local-db>

<db-ordner>: entpackte core.db und extra.db von Arch Linux ARM (aarch64) als Unterordner core/ und extra/.
<image-local-db>: var/lib/pacman/local aus dem entpackten Image; was dort schon steht, zählt nicht mit.
Die Gruppen und Pakete stehen unten in GROUPS. Größen sind "ca.": der Stand der Datenbank beim Bauen.
"""
import json
import os
import re
import sys

GROUPS = [
    ("schrift", "fonts", "linux window apps need a text font, emoji show as boxes without the emoji font", [
        ("ttf-dejavu", "DejaVu, the usual base font"),
        ("ttf-ubuntu-font-family", "Ubuntu font"),
        ("noto-fonts-emoji", "color emoji, goes with a text font"),
        ("ttf-nerd-fonts-symbols-mono", "Nerd Font icons, the built-in terminal already has them"),
    ]),
    ("terminal", "terminal windows", "terminals in their own window (next to the built-in one), they need a font", [
        ("foot", "small and fast"),
        ("kitty", "GPU terminal, drawn in software here"),
        ("alacritty", "GPU terminal, drawn in software here"),
        ("xfce4-terminal", "GTK, with tabs and a menu"),
        ("konsole", "KDE, with tabs and split view, big because of Qt/KDE"),
    ]),
    ("werkzeuge", "tools", "popular command line programs", [
        ("btop", "system monitor, colorful"),
        ("htop", "system monitor, classic"),
        ("fastfetch", "system info with a logo"),
        ("tmux", "several shells in one terminal"),
        ("ripgrep", "rg: search in files, fast"),
        ("fd", "find files"),
        ("bat", "cat with colors"),
        ("eza", "ls with colors and icons"),
        ("wget", "download files"),
        ("unzip", "unpack zip files"),
        ("man-db", "manual pages (man)"),
    ]),
    ("entwickeln", "development", "build and edit, yay/paru need base-devel too", [
        ("base-devel", "compiler and makepkg"),
        ("git", "version control"),
        ("nano", "simple editor"),
        ("vim", "Vim"),
        ("neovim", "Neovim"),
    ]),
    ("aur", "aur helpers", "prebuilt from the AUR, needs base-devel and git", [
        ("yay", "AUR helper yay (yay-bin)"),
        ("paru", "AUR helper paru (paru-bin)"),
    ]),
    ("desktop", "desktop apps", "window apps through the compositor", [
        ("mousepad", "text editor"),
        ("thunar", "file manager"),
        ("dolphin", "file manager from KDE, big because of Qt/KDE"),
        ("firefox", "browser"),
    ]),
]
# Kommen aus dem AUR (kitty-aur), stehen nicht in der Datenbank: Größe der -bin-Pakete, gerundet
AUR = {"yay": 9, "paru": 8}
AUR_NEEDS = ["base-devel", "git"]


def read_db(root):
    pkgs, provides = {}, {}
    for d in os.listdir(root):
        # Arch Linux ARM hat noch das alte Format: Abhängigkeiten in einer eigenen Datei "depends"
        text = "\n\n".join(open(os.path.join(root, d, f), encoding="utf-8").read().strip()
                           for f in ("desc", "depends") if os.path.isfile(os.path.join(root, d, f)))
        f = {}
        for block in text.strip().split("\n\n"):
            lines = block.strip().split("\n")
            f[lines[0].strip("%")] = lines[1:]
        name = f["NAME"][0]
        pkgs[name] = {"size": int(f.get("ISIZE", ["0"])[0]), "deps": [strip(x) for x in f.get("DEPENDS", [])]}
        for p in f.get("PROVIDES", []):
            provides.setdefault(strip(p), []).append(name)
    return pkgs, provides


def strip(dep):
    return re.split(r"[<>=:]", dep, maxsplit=1)[0].strip()


def main():
    dbdir, local = sys.argv[1], sys.argv[2]
    pkgs, provides = {}, {}
    for repo in ("core", "extra"):
        p, pr = read_db(os.path.join(dbdir, repo))
        pkgs.update(p)
        for k, v in pr.items():
            provides.setdefault(k, []).extend(v)
    have = set()
    for d in os.listdir(local):
        m = re.match(r"(.+)-[^-]+-[^-]+$", d)
        if m:
            have.add(m.group(1))
    # was ein installiertes Paket bereitstellt, ist auch da
    have |= {k for k, v in provides.items() if any(x in have for x in v)}

    def resolve(name, seen):
        # Mehrere Anbieter (opengl-driver: mesa, nvidia-utils …): einer, der schon dabei ist, sonst der kleinste.
        # Sonst landet nvidia-utils mit 1 GB in jeder Fenster-App.
        if name in pkgs:
            return name
        options = provides.get(name, [])
        for o in options:
            if o in seen or o in have:
                return o
        return min(options, key=lambda o: pkgs[o]["size"]) if options else None

    def closure(names):
        seen, stack = set(), list(names)
        while stack:
            n = resolve(stack.pop(), seen)
            if not n or n in seen or n in have:
                continue
            seen.add(n)
            stack.extend(pkgs[n]["deps"])
        return seen

    out = []
    missing = []
    for gid, title, note, items in GROUPS:
        group = {"id": gid, "title": title, "note": note, "packages": []}
        for name, desc in items:
            if name in AUR:
                mb = AUR[name] + round(sum(pkgs[n]["size"] for n in closure(AUR_NEEDS)) / 1e6)
                group["packages"].append({"name": name, "description": desc, "mb": mb, "aur": True})
                continue
            if name not in pkgs and not (name == "base-devel"):
                missing.append(name)
                continue
            c = closure([name])
            mb = round(sum(pkgs[n]["size"] for n in c) / 1e6)
            group["packages"].append({"name": name, "description": desc, "mb": max(mb, 1)})
        out.append(group)
    if missing:
        sys.exit("fehlt in der Datenbank: " + ", ".join(missing))
    target = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "app/src/main/assets/packages.json")
    with open(target, "w", encoding="utf-8") as f:
        json.dump({"groups": out}, f, ensure_ascii=False, indent=1)
        f.write("\n")
    for g in out:
        print(g["title"] + ": " + ", ".join(f"{p['name']} {p['mb']} MB" for p in g["packages"]))


if __name__ == "__main__":
    main()
