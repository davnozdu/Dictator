#!/usr/bin/env python3
"""
The words a swipe can be read as: app/src/main/assets/ime/glide/<lang>.words

    words.py ru <dir> <out>     words.py cs <dir> <out>

<dir> holds <lang>.freq.gz (OPUS OpenSubtitles word counts), <lang>.dic and <lang>.aff (Hunspell, from
wooorm/dictionaries) and, for ru, swiped.txt: `uniq -c` of the words of the NeuroSwipe training swipes, which is
how often people swipe each word and the only one of these sources that knows how they write to each other.

A word is taken when Hunspell knows it, in the casing Hunspell gives it, or when it is common enough without:
что-то, ок, щас; dobrej, seš. File format: GlideWords.load.
"""
import collections, gzip, json, math, os, re, struct, sys

LETTERS = {"ru": "абвгдеёжзийклмнопрстуфхцчшщъыьэюя", "cs": "aábcčdďeéěfghiíjklmnňoópqrřsštťuúůvwxyýzž"}
TOP = 150_000
PARTICLES = {"то", "кое", "нибудь", "либо", "таки", "ка", "по", "из", "во", "в"}


def hunspell_forms(path: str) -> set:
    """Every form of every word: the affix rules of the dictionary applied to it."""
    rules, kinds = {}, {}
    for line in open(path + ".aff", encoding="utf8"):
        p = line.split()
        if len(p) < 4 or p[0] not in ("SFX", "PFX"):
            continue
        if len(p) == 4 and p[3].isdigit() and p[2] in "YN":
            kinds[p[1]] = (p[0], p[2] == "Y")
            rules[p[1]] = []
            continue
        add, strip = p[3].split("/")[0], p[2]
        condition = p[4] if len(p) > 4 else "."
        rules[p[1]].append((
            "" if strip == "0" else strip, "" if add == "0" else add,
            re.compile(f"(?:{condition})$" if p[0] == "SFX" else f"^(?:{condition})"),
        ))

    def apply(word, flag):
        for strip, add, condition in rules[flag]:
            if not condition.search(word):
                continue
            if kinds[flag][0] == "SFX" and word.endswith(strip):
                yield word[: len(word) - len(strip)] + add
            elif kinds[flag][0] == "PFX" and word.startswith(strip):
                yield add + word[len(strip):]

    forms = set()
    for line in open(path + ".dic", encoding="utf8").read().split("\n")[1:]:
        word, _, flags = line.split("\t")[0].strip().partition("/")
        if not word:
            continue
        forms.add(word)
        flags = [f for f in flags if f in kinds]
        suffixed = [(v, kinds[f][1]) for f in flags if kinds[f][0] == "SFX" for v in apply(word, f)]
        forms.update(v for v, _ in suffixed)
        for f in flags:
            if kinds[f][0] == "PFX":
                forms.update(apply(word, f))
                if kinds[f][1]:
                    for v, crosses in suffixed:
                        if crosses:
                            forms.update(apply(v, f))
    return forms


def main():
    lang, src, out = sys.argv[1:4]
    here = os.path.dirname(os.path.abspath(__file__))
    letters = set(LETTERS[lang])
    path = os.path.join(src, lang)
    forms = hunspell_forms(path)

    spoken = collections.Counter()
    for line in gzip.open(path + ".freq.gz", "rt", encoding="utf8"):
        p = line.split(None, 1)
        if len(p) == 2:
            spoken[p[1].strip().lower()] += int(p[0])
    swiped = collections.Counter()
    if lang == "ru":
        for line in open(os.path.join(src, "swiped.txt"), encoding="utf8"):
            p = line.split()
            if len(p) == 2:
                swiped[p[1].lower()] += int(p[0])
    english = {w.lower() for w in json.load(open(os.path.join(here, "../../app/src/main/assets/ime/dict/en.json")))}

    words = {}
    for w in set(spoken) | set(swiped):
        if not w or w[0] == "-" or w[-1] == "-" or not all(c in letters or c == "-" for c in w):
            continue
        heard, swipes = spoken[w], swiped[w]
        title = "-".join(p.capitalize() for p in w.split("-"))
        if w in forms:
            words[w] = w
        elif w.capitalize() in forms:
            words[w] = w.capitalize()
        elif title in forms:
            words[w] = title
        elif len(w) == 1:
            continue
        elif "-" in w:
            parts = w.split("-")
            if (heard >= 15 or swipes >= 8) and len(set(parts)) > 1 and all(p in forms or p in PARTICLES for p in parts):
                words[w] = w
        elif lang == "ru":
            # Drawn-out words (ааа, хахаха) only when they are really common.
            if (swipes >= 40 or (swipes >= 12 and heard >= 20)) and (swipes >= 150 or not re.search(r"(.)\1\1", w)):
                words[w] = w
        elif heard >= 2000 and w not in english:
            words[w] = w

    a, b = sum(swiped.values()), sum(spoken.values())
    score = lambda w: math.log((0.5 * swiped[w] / a + 0.5 * spoken[w] / b if a else spoken[w] / b) + 2e-9)
    ranked = sorted(((score(w), words[w]) for w in words), key=lambda x: (-x[0], x[1]))[:TOP]
    top = ranked[0][0]
    with open(out, "wb") as f:
        f.write(struct.pack("<i", len(ranked)))
        f.write(bytes(min(255, round((top - s) * 16)) for s, _ in ranked))
        f.write("".join(w + "\n" for _, w in ranked).encode())
    print(lang, len(words), "words, kept", len(ranked), os.path.getsize(out), "bytes; score of word 2000:", ranked[2000][0] - top, "last", ranked[-1])


if __name__ == "__main__":
    main()
