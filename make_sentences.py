"""The sentences to read, app/src/main/assets/sentences/<language>.txt, one on a line: Common Voice sentences (CC0) and
single words a screen reader says often. A recording is named after its line, so only ever add lines at the end.
Usage: make_sentences.py FOLDER  (with en-man.json and ru-man.json: lists of sentences)"""
import json, random, re, sys
from pathlib import Path

COUNT = 2000
BAD = {"en": r"kill|murder|sex|rape|naked|nazi|hitler|suicid|whore|slave|nigg|negro|bitch|fuck|damn|blood|corpse|god|jew|muslim|dead|death|die[sd]?\b",
       "ru": r"убив|убит|убий|секс|насил|гол(ый|ая|ые)\b|нацис|гитлер|самоубий|шлюх|раб(ы|ов|ам)?\b|негр|сук[аи]\b|чёрт|черт\b|кров|труп|бог|жид|еврей|мусульм|мертв|мёртв|смерт|умер|войн|террор|оруж"}
ALPHABET = {"en": r"[A-Za-z ,'?!.-]+", "ru": r"[А-Яа-яЁё ,?!.-]+"}
LETTERS = {"en": "ABCDEFGHIJKLMNOPQRSTUVWXYZ", "ru": "АБВГДЕЖЗИКЛМНОПРСТУФХЦЧШЩЭЮЯ"}
for tag, lang in (("en-US", "en"), ("ru-RU", "ru")):
    random.seed(5)
    lines = list(dict.fromkeys(json.loads((Path(sys.argv[1]) / f"{lang}-man.json").read_text())))
    good = [s for s in lines if re.fullmatch(ALPHABET[lang], s) and not re.search(BAD[lang], s, re.I) and not re.search(r"\b[A-ZА-Я]{2,}\b", s)]
    words = [s for s in good if len(s.split()) <= 2 and len(s) <= 24]
    long = [s for s in good if 5 <= len(s.split()) <= 12 and 25 <= len(s) <= 80 and s[-1] in ".?!"]
    ask = [s for s in long if s[-1] == "?"]; tell = [s for s in long if s[-1] != "?"]
    words = [w if w[-1] in ".?!" else w + "." for w in words]; letters = [c + "." for c in LETTERS[lang]]
    words = [w for w in dict.fromkeys(words) if w not in letters][:COUNT // 10 - len(letters)] + letters
    random.shuffle(words)
    out = []
    for i in range(COUNT):  # of ten: a word or letter, a question, eight statements
        out.append(words.pop() if i % 10 == 4 and words else ask.pop(0) if i % 10 == 8 and ask else tell.pop(0))
    assert len(set(out)) == COUNT
    (Path(__file__).parent / f"app/src/main/assets/sentences/{tag}.txt").write_text("\n".join(out) + "\n")
    print(tag, [f"{n}: {sum(len(s) / 14 + .4 for s in out[:n]) / 60:.0f} min" for n in (250, 1000, 2000)], out[:14])
