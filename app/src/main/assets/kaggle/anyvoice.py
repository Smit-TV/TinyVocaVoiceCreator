"""Tiny Voca for any language: the general training code (github.com/n4ze3m/tiny-voca), with the sounds of the language in place of the English ones.
The sentences come already read, as numbers of sounds, from the text reader of Tiny Voca Fast; so what is learned here fits what the app says later.
Import this before anything of tiny_voca. PACK: the file of the language."""
import hashlib, json, lzma, os, sys, types
import torch

# Without its __init__, which would load everything with the English sounds
package = sys.modules['tiny_voca'] = types.ModuleType('tiny_voca')
package.__path__ = [os.path.join(folder, 'tiny_voca') for folder in sys.path if os.path.isfile(os.path.join(folder, 'tiny_voca', 'text.py'))][:1]
from tiny_voca import text as T

PACK = json.load(lzma.open(os.environ['PACK'], 'rt', encoding='utf-8'))
SYMBOLS, LEVELS = tuple(PACK['symbols']), PACK['levels']
READ = {hashlib.sha256(line.strip().encode()).hexdigest(): (ids, stress) for line, ids, stress in PACK['lines']}

T.SYMBOLS, T.SYMBOL_TO_ID = SYMBOLS, {s: i for i, s in enumerate(SYMBOLS)}
T.PHONES = tuple(SYMBOLS[i] for i in PACK['phones'])
T.VOWELS = tuple(SYMBOLS[i] for i in PACK['vowels'])
T.PHONE_SET, T.VOWEL_SET, T.VOICELESS = frozenset(T.PHONES), frozenset(T.VOWELS), frozenset(SYMBOLS[i] for i in PACK['voiceless'])
T.PHONE_IDS = frozenset(PACK['phones']) | {4}
T.PUNCTUATION = tuple(s for i, s in enumerate(SYMBOLS) if i > 4 and s not in T.PHONE_SET)
T.frontend_fingerprint = lambda: PACK['fingerprint']
T.frontend_identity = lambda: {'phonemizer': PACK['reader'], 'symbols': list(SYMBOLS)}
T.frontend_runtime = lambda: {'reader': PACK['reader']}


def phonemize(text):
    ids, stress = READ[hashlib.sha256(text.strip().encode()).hexdigest()]
    return T.Phonemized(tuple(SYMBOLS[i] for i in ids), tuple(ids), tuple(stress), ())


T.phonemize = phonemize
from tiny_voca import config as C

C.Config.__dataclass_fields__['vocab_size'].default = len(SYMBOLS)
C.Config.__init__.__defaults__ = tuple(len(SYMBOLS) if n == 'vocab_size' else ('F',) if n == 'speakers' else d for n, d in
                                       zip(C.Config.__dataclass_fields__, C.Config.__init__.__defaults__))
from tiny_voca import align as A, model as M  # after the settings above: they are read when it is loaded


class Marks(torch.nn.Embedding):
    """Stress or tone marks; one that the model has not learned counts as none (English words between Korean ones)."""
    def forward(self, marks):
        return super().forward(marks if LEVELS == 3 else marks % LEVELS)


build = M.TinyVoca.__init__


def init(self, config=None):
    build(self, config or C.Config())
    if LEVELS != 3:
        self.stress = Marks(LEVELS, self.config.channels)


M.TinyVoca.__init__ = init


class Recognizer(A.PhoneRecognizer):
    """The aligner knows eSpeak's sounds. A sound of this language that it does not know is any of the nearest ones it does; relatives count half."""
    def __init__(self, *args, **kwargs):
        sounds, A.PHONE_SET = A.PHONE_SET, frozenset()  # the check for unknown sounds is done here
        super().__init__(*args, **kwargs)
        A.PHONE_SET = sounds
        self.near = [[self.vocabulary[x] for x in PACK['near'].get(s, [s])] for s in T.PHONES] + [[self.vocabulary['<unk>']]]
        self.kin = [[self.vocabulary[x] for x in PACK['kin'].get(s, [])] for s in T.PHONES] + [[]]
        self.place = {s: 1 + i for i, s in enumerate(T.PHONES + (T.UNK,))}
        self.known, self.blank = self.blank, 0

    def label(self, symbol):
        return self.place[symbol]

    def log_probs(self, wave, rate):
        import numpy as np
        got = super().log_probs(wave, rate)
        return np.stack([got[:, self.known]] + [np.logaddexp.reduce(np.concatenate((got[:, n], got[:, k] - np.log(2)), axis=1), axis=1) for n, k in zip(self.near, self.kin)], axis=1)


A.PhoneRecognizer = Recognizer


def start_state(path, voice):
    """The published model as the beginning of a new training with one voice."""
    old = torch.load(path, map_location='cpu', weights_only=True)
    start, had = PACK['start'], old.get('model') or old['tiny_model']
    torch.manual_seed(1)
    config = C.Config(speakers=(voice if voice in 'FM' else 'F',))
    model = M.TinyVoca(config)
    now = model.state_dict()
    row = start['voices'][voice]
    for name in now:
        value = had[name]
        if name in ('voices.weight', 'frame_voices.weight'):
            value = value[row:row + 1].clone()
            for extra in ('styles', 'emotions'):  # the neutral way of speaking
                if extra + '.weight' in had:
                    value += had[('frame_' if name[0] == 'f' else '') + extra + '.weight'][:1]
        elif name == 'tokens.weight' and 'same' in start:  # a model of another language: each sound begins as the nearest one there
            mean = value[5:].mean(0)
            value = torch.stack([value[k].mean(0) if k else mean for k in start['same']])
            value[0] = 0
        elif name == 'stress.weight' and len(value) != LEVELS:
            value = torch.cat((value, value[:1].expand(LEVELS, -1)))[:LEVELS] if 'same' not in start else value[:1].expand(LEVELS, -1).clone()
        if value.shape != now[name].shape:
            raise RuntimeError(f'the start model does not fit: {name} {tuple(value.shape)}')
        now[name] = value.float()
    model.load_state_dict(now)
    return model, {'format_version': C.CHECKPOINT_FORMAT, 'config': config.to_dict(), 'step': 0, 'frontend': PACK['fingerprint'], 'annotation': 'start',
                   'system': {'model.' + k: v for k, v in now.items()}, 'recipe': {'gan_start': 10 ** 9}, 'datasets': {'start': 'start'}}


def features(folder, jobs):
    """Recordings as the trainer needs them: at its rate, each with its spectrum and pitch."""
    from math import gcd
    import soundfile as sf
    from scipy.signal import resample_poly
    from tiny_voca import prepare
    import pitch
    pitch.instead()
    torch.set_num_threads(1)
    for source, name in json.load(open(jobs)):
        sound, rate = sf.read(source, dtype='float64')
        if rate != 24000:
            sound = resample_poly(sound, 24000 // gcd(rate, 24000), rate // gcd(rate, 24000))
        peak = abs(sound).max()
        sf.write(f'{folder}wav/{name}.wav', sound * .98 / peak if peak > .98 else sound, 24000, subtype='PCM_16')
        sound, _ = sf.read(f'{folder}wav/{name}.wav', dtype='float32')
        torch.save(prepare.extract(sound, C.Config()), f'{folder}ready/{hashlib.sha256(sound.tobytes()).hexdigest()}.pt')
