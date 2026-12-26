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
    ("schrift", "schriften", "ohne schrift startet keine linux-fenster-app", [
        ("ttf-dejavu", "DejaVu, die übliche Grundschrift"),
        ("ttf-ubuntu-font-family", "Ubuntu-Schrift"),
        ("noto-fonts-emoji", "Emoji in Farbe"),
    ]),
    ("terminal", "terminal-fenster", "terminals als eigene fenster (neben dem eingebauten); brauchen eine schrift", [
        ("foot", "schlank und schnell"),
        ("kitty", "GPU-Terminal, hier per Software gezeichnet"),
        ("alacritty", "GPU-Terminal, hier per Software gezeichnet"),
        ("xfce4-terminal", "GTK, mit Tabs und Menü"),
        ("konsole", "KDE, mit Tabs und geteilter Ansicht; groß wegen Qt/KDE"),
    ]),
    ("werkzeuge", "werkzeuge", "beliebte kommandozeilen-programme", [
        ("btop", "Systemmonitor, bunt"),
        ("htop", "Systemmonitor, klassisch"),
        ("fastfetch", "Systeminfo mit Logo"),
        ("tmux", "mehrere Shells in einem Terminal"),
        ("ripgrep", "rg: schnell in Dateien suchen"),
        ("fd", "Dateien finden"),
        ("bat", "cat mit Farben"),
        ("eza", "ls mit Farben und Icons"),
        ("wget", "Dateien laden"),
        ("unzip", "zip entpacken"),
        ("man-db", "Handbuchseiten (man)"),
    ]),
    ("entwickeln", "entwickeln", "bauen und bearbeiten; base-devel braucht auch yay/paru", [
        ("base-devel", "Compiler und makepkg"),
        ("git", "Versionsverwaltung"),
        ("nano", "einfacher Editor"),
        ("vim", "Vim"),
        ("neovim", "Neovim"),
    ]),
    ("aur", "aur-helfer", "fertig gebaut aus dem AUR, braucht base-devel und git", [
        ("yay", "AUR-Helfer yay (yay-bin)"),
        ("paru", "AUR-Helfer paru (paru-bin)"),
    ]),
    ("desktop", "desktop-apps", "fenster-apps über den compositor", [
        ("mousepad", "Texteditor"),
        ("thunar", "Dateimanager"),
        ("dolphin", "Dateimanager von KDE; groß wegen Qt/KDE"),
        ("firefox", "Browser"),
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
