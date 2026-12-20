"""Packs each theme folder (themes/<id>/theme.json and its files) into dist/<id>.vtheme, with the fonts it names.

Usage: python3 -I themes/tools/pack.py themes dist
"""
import json
import os
import sys
import zipfile

src, out = sys.argv[1], sys.argv[2]
os.makedirs(out, exist_ok=True)
for name in sorted(os.listdir(src)):
    folder = os.path.join(src, name)
    meta = os.path.join(folder, "theme.json")
    if not os.path.isfile(meta):
        continue
    theme = json.load(open(meta, encoding="utf-8"))
    files = {"theme.json": meta}
    for f in os.listdir(folder):
        if f != "theme.json":
            files[f] = os.path.join(folder, f)
    for path in (theme.get("fonts") or {}).values():
        files[path] = os.path.join(src, path)
        family = os.path.basename(path).split("-")[0].split(".")[0].lower()
        for lic in os.listdir(os.path.join(src, "fonts", "licenses")):
            if family.startswith(lic.split("-")[0]) or lic.split("-")[0].startswith(family):
                files["fonts/licenses/" + lic] = os.path.join(src, "fonts", "licenses", lic)
    target = os.path.join(out, theme["id"] + ".vtheme")
    with zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED) as z:
        for arc, path in sorted(files.items()):
            z.write(path, arc)
    print(target, os.path.getsize(target))
