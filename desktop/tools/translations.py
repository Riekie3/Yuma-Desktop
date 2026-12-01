"""
Rebuilds the desktop app's translated strings from YumaPlayer's Android translations.

    python -I desktop/tools/translations.py

For every language in app/src/main/res/values-*/strings.xml, writes
desktop/app/src/main/composeResources/values-*/strings.xml holding the names that the desktop's
English file (composeResources/values/strings.xml) has. Anything not translated stays English.
Run it again after adding English strings, or after merging upstream. Upstream files are only read.

A translation is skipped (English is shown) when its %1$s style places do not fit the English
text. Names whose English differs from upstream's are listed, as their translations may not fit.
"""
import glob
import os
import re
import sys
import xml.etree.ElementTree as ET

REPO = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
UPSTREAM = os.path.join(REPO, "app", "src", "main", "res")
RESOURCES = os.path.join(REPO, "desktop", "app", "src", "main", "composeResources")

# Android folder name -> Compose folder name. A region is kept only where two variants differ.
FOLDERS = {
    "values-de-rDE": "values-de",
    "values-in-rID": "values-id",
    "values-iw": "values-he",
    "values-pt-rBR": "values-pt",
    "values-zh-rCN": "values-zh",
}

PLACE = re.compile(r"%(?:(\d+)\$)?[sd]")


def android_text(element):
    """The text Android would show: escapes and surrounding quotes removed."""
    raw = "".join(element.itertext())
    stripped = raw.strip()
    if len(stripped) >= 2 and stripped.startswith('"') and stripped.endswith('"') and not stripped.endswith('\\"'):
        raw = stripped[1:-1]
    else:
        raw = re.sub(r"\s+", " ", stripped)
    out, i = [], 0
    while i < len(raw):
        c = raw[i]
        if c == "\\" and i + 1 < len(raw):
            following = raw[i + 1]
            if following in "'\"?@\\":
                out.append(following)
                i += 2
                continue
        if c == "%" and raw[i : i + 2] == "%%":
            out.append("%")
            i += 2
            continue
        out.append(c)
        i += 1
    text = "".join(out)
    # Compose only fills numbered places.
    if len(PLACE.findall(text)) == 1:
        text = re.sub(r"%([sd])", r"%1$\1", text)
    return text


def read(folder):
    """name -> text for all strings of one resource folder."""
    strings = {}
    for path in sorted(glob.glob(os.path.join(folder, "*.xml"))):
        try:
            root = ET.parse(path).getroot()
        except ET.ParseError as error:
            sys.exit("%s: %s" % (path, error))
        for element in root.findall("string"):
            strings[element.get("name")] = android_text(element)
    return strings


def read_plurals(folder):
    """name -> {quantity: text} for all plurals of one resource folder."""
    plurals = {}
    for path in sorted(glob.glob(os.path.join(folder, "*.xml"))):
        for element in ET.parse(path).getroot().findall("plurals"):
            plurals[element.get("name")] = {i.get("quantity"): android_text(i) for i in element.findall("item")}
    return plurals


def places(text):
    return sorted(m.group(0) for m in PLACE.finditer(text))


def xml_escape(text):
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")


def main():
    english_path = os.path.join(RESOURCES, "values", "strings.xml")
    english = {e.get("name"): "".join(e.itertext()) for e in ET.parse(english_path).getroot().findall("string")}
    upstream_english = read(os.path.join(UPSTREAM, "values"))
    upstream_english.update(
        {k: v for k, v in read(os.path.join(REPO, "designsystem", "src", "main", "res", "values")).items() if k not in upstream_english}
    )

    differing = sorted(
        name
        for name, text in english.items()
        if name in upstream_english and android_text(ET.fromstring("<s>%s</s>" % xml_escape(text))) != upstream_english[name]
    )
    own = sorted(n for n in english if n not in upstream_english and not n.startswith("desktop_"))

    english_plurals = read_plurals(os.path.dirname(english_path))
    upstream_plurals = read_plurals(os.path.join(UPSTREAM, "values"))
    differing += sorted(n for n, items in english_plurals.items() if n in upstream_plurals and items != upstream_plurals[n])

    for source in sorted(glob.glob(os.path.join(UPSTREAM, "values-*"))):
        if not os.path.isfile(os.path.join(source, "strings.xml")):
            continue
        name = os.path.basename(source)
        translated = read(source)
        lines, skipped = [], 0
        for key, original in english.items():
            if key.startswith("desktop_") or key not in translated:
                continue
            text = translated[key]
            if not text or places(text) != places(original):
                skipped += 1
                continue
            lines.append('    <string name="%s">%s</string>' % (key, xml_escape(text.replace("\n", "\\n"))))
        translated_plurals = read_plurals(source)
        for key, original in english_plurals.items():
            items = translated_plurals.get(key, {})
            wanted = places(original.get("other", ""))
            # "One song" may leave the number out; "other" must keep it.
            fitting = {q: t for q, t in items.items() if t and (places(t) == wanted or (q != "other" and not places(t)))}
            if "other" not in fitting:
                skipped += 1 if items else 0
                continue
            lines.append('    <plurals name="%s">' % key)
            lines += ['        <item quantity="%s">%s</item>' % (q, xml_escape(t)) for q, t in fitting.items()]
            lines.append("    </plurals>")
        target = os.path.join(RESOURCES, FOLDERS.get(name, name))
        if not lines:  # nothing the desktop uses: no folder, and not offered as a language
            print("%-16s nothing translated" % os.path.basename(target))
            continue
        os.makedirs(target, exist_ok=True)
        with open(os.path.join(target, "strings.xml"), "w", encoding="utf-8", newline="\n") as out:
            out.write('<?xml version="1.0" encoding="utf-8"?>\n')
            out.write("<!-- Made by desktop/tools/translations.py from app/src/main/res/%s. Do not edit by hand. -->\n" % name)
            out.write("<resources>\n%s\n</resources>\n" % "\n".join(lines))
        count = sum(1 for line in lines if line.startswith(("    <string ", "    <plurals ")))
        print("%-16s %3d translated%s" % (os.path.basename(target), count, ", %d skipped" % skipped if skipped else ""))

    shared = [n for n in english if not n.startswith("desktop_")]
    print("%d English strings, %d shared with Android" % (len(english), len(shared)))
    if differing:
        print("English differs from Android:", ", ".join(differing))
    if own:
        print("Not in Android (consider a desktop_ name):", ", ".join(own))


if __name__ == "__main__":
    main()
