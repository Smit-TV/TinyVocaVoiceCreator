"""Whether the recognizer heard the sentence that was to be read. Numbers may be heard as digits."""
import re
SPELT = str.maketrans({'ё': 'е', 'أ': 'ا', 'إ': 'ا', 'آ': 'ا', 'ى': 'ي', 'ة': 'ه', 'ß': 'ss', 'ς': 'σ', '-': ' '})  # written in one way or the other
def words(t): return re.sub(r'[^\w ]','',t.lower().translate(SPELT)).split()
def dist(a,b):
    d=list(range(len(b)+1))
    for i,x in enumerate(a,1):
        q,d[0]=d[0],i
        for j,y in enumerate(b,1): q,d[j]=d[j],min(d[j]+1,d[j-1]+1,q+(x!=y))
    return d[-1]
NUM = {'en': re.compile(r"(zero|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|(thir|four|fif|six|seven|eigh|nine)teen|(twen|thir|for|fif|six|seven|eigh|nine)ty|hundreds?|thousands?|millions?|billions?|dollars?|pounds?|cents?|percent|(twenti|thirti|forti|fifti|sixti|seventi|eighti|nineti)eth|first|second|third|(four|fif|six|seven|eigh|nin|ten|eleven|twelf|hundred|\\w+teen)th|and|a|half|quarter)$"),
       'ru': re.compile(r"(нол|нул|один|одн|дв[аеу]|три|тр[её]|четыр|четвер|пят|шест|сем[ьи]|седьм|восем|восьм|девят|десят|сорок|ст[оа]$|сот|\\w+сот|\\w+ста$|\\w+сти$|\\w+дцат|\\w+десят|девян|тысяч|миллион|миллиард|перв|втор|процент|доллар|рубл|фунт|евро|полтор|и$)")}
VAL = dict(zip('ноль один два три четыре пять шесть семь восемь девять десять одиннадцать двенадцать двадцать тридцать сорок пятьдесят сто тысяча'.split(), '0 1 2 3 4 5 6 7 8 9 10 11 12 20 30 40 50 100 1000'.split())) | dict(zip('zero|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|twenty|thirty|forty|fifty|one hundred|one thousand|to|for'.split('|'), '0 1 2 3 4 5 6 7 8 9 10 11 12 20 30 40 50 100 1000 2 4'.split()))
SAME = {'to': 'two too', 'for': 'four', 'no': 'know', 'be': 'bee', 'by': 'bye buy', 'right': 'write', 'you': 'u', 'are': 'r', 'запятая': ',', 'точка': '.', 'comma': ',', 'period': '.', 'i': 'eye aye', 'or': 'oar'}
# The recognizer itself hears these less well, or may write the same word with other signs
LOOSE = {'zh': .3, 'ja': .35, 'sw': .35, 'he': .3, 'ar': .25, 'da': .25, 'fi': .25, 'el': .25, 'hi': .3, 'vi': .25, 'ko': .25, 'tr': .2, 'id': .2, 'nl': .2, 'pl': .2, 'th': .3}
def differs(t, h, l):
    if l not in NUM:
        A, B = ''.join(words(t)), ''.join(words(h))
        if re.search(r'\d', B) and not re.search(r'\d', A): return 'a number'  # it is not known here how the language says it
        return 'other words' if dist(A, B) > max(1, LOOSE.get(l, .15) * len(A)) else None
    w, x = words(t), words(h); A, B = ''.join(w), ''.join(x); k = ' '.join(w)
    if len(w) <= 3:
        if A == B or k in VAL and re.sub(r'\D', '', h) == VAL[k] and not re.search(r'[^\W\d]', h) or k in SAME and (B in SAME[k].split() or h.strip() in SAME[k].split()): return None
        return None if len(A) >= 6 and dist(A, B) / len(A) <= .15 else 'other words'
    if re.search(r'\d', h) and not re.search(r'\d', t):
        A = ''.join(q for q in w if not NUM[l].match(q)); B = ''.join(q for q in x if not re.search(r'\d', q) and not NUM[l].match(q)); return 'other words' if dist(A, B) > max(2, .15 * len(A)) else None
    return 'other words' if dist(A, B) > .12 * len(A) else None
